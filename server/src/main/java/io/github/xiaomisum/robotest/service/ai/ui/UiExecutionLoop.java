package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.repository.ai.AiModelConfigMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskExecutionMapper;
import io.github.xiaomisum.robotest.service.ai.config.AiFailureReason;
import io.github.xiaomisum.robotest.service.ai.task.core.BudgetGuard;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionControl;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.ai.task.core.TraceRecorder;
import io.github.xiaomisum.robotest.service.runner.RunnerJobLifecycle;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerActionResult;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerBatchSessions;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerObserveResult;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerSessionRef;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.common.util.JsonUtils;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * WP-5.2 独立步进主循环：冻结用例 → 单步决策 → Runner 动作 → 验证取证 → 证据判定 → 回写。
 * 不复用通用 Agent tool-loop；只复用任务状态、预算护栏、轨迹、取消与失活机制。
 */
@Component
public class UiExecutionLoop {

    private static final Logger log = LoggerFactory.getLogger(UiExecutionLoop.class);

    private static final int RETRIES = 2;
    private static final int RECENT_ACTIONS = 8;
    /** 终止原因落 ai_task_execution.terminate_msg（varchar(500)）的上限，与 AiFailureReason 口径一致。 */
    private static final int TERMINATE_MSG_MAX = 500;
    /** 原样重复失败按「动作 + 参数」签名统计，只保留最近若干个签名，避免无界增长。 */
    private static final int FAILED_SIGNATURES_KEPT = 8;
    /** 单次决策可用的观察字符预算；超出后停止列举元素，避免把弹窗关键控件切掉。 */
    private static final int OBSERVATION_BUDGET = 8000;
    /** 永远保留的元素 role：可操作控件本身不带文本（图标按钮）时，role 是唯一线索。 */
    private static final Set<String> ACTIONABLE_ROLES = Set.of("button", "link", "input", "textarea", "select",
            "option", "checkbox", "radio", "switch", "tab", "menuitem", "combobox", "slider", "spinbutton",
            "searchbox", "textbox", "file", "img", "dialog", "alertdialog");
    private static final Duration ACTION_WAIT = Duration.ofSeconds(30);
    private static final Duration OBSERVE_WAIT = Duration.ofSeconds(30);
    private static final Pattern CREDENTIAL_PLACEHOLDER = Pattern.compile("\\{\\{([^{}]{1,100})\\}\\}");
    private static final String REPAIR_HINT = "仅输出一个 JSON 对象，不要解释、不要代码块。";
    private static final String VERDICT_REPAIR_HINT =
            "仅输出一个 JSON 对象，verdict 取 pass/fail/block/skipped，items 逐项引用本次观察序号。";

    @Resource
    private RunnerBatchSessions sessions;
    @Resource
    private ExecutionLifecycle lifecycle;
    @Resource
    private RunnerJobLifecycle jobLifecycle;
    @Resource
    private TraceRecorder traces;
    @Resource
    private AiTaskExecutionMapper executionMapper;
    @Resource
    private AiModelConfigMapper modelMapper;
    @Resource
    private UiStepDecisionClient decisions;
    @Resource
    private UiVerdictWritebackService writeback;
    @Resource
    private UiActionLogRecorder actionLogs;
    @Resource
    private BudgetGuard budgetGuard;
    @Resource
    private UiScreenshotCleanupService screenshotCleanup;
    @Resource
    private UiPresetCredentials caseCredentials;

    public void run(AiTask task, UUID executionId, RunnerSessionRef dispatch) {
        AiTaskExecution execution = executionMapper.selectById(executionId);
        if (execution == null || !Constants.AiTaskExecutionStatus.RUNNING.equals(execution.getStatus())) {
            return;
        }
        AiModelConfig model = modelMapper.selectById(execution.getModelId());
        if (model == null) {
            finishAbort(task, executionId, dispatch, "model_unavailable",
                    ErrorCodeConstants.AI_MODEL_NOT_FOUND.code(), "执行模型不可用", Map.of(), 0,
                    new ExecutionLifecycle.Usage(0, 0, 0, BigDecimal.ZERO, 0));
            return;
        }
        ExecutionControl control = new ExecutionControl(execution, budgetGuard, executionMapper, traces, lifecycle);
        try {
            Map<String, Object> resultMeta = iterateCases(task, execution, model, dispatch, control);
            finishSuccess(task, executionId, dispatch, resultMeta, control.usage());
        } catch (StopSignal stop) {
            finishAbort(task, executionId, dispatch, stop.reason(), stop.code(), stop.getMessage(),
                    stop.partialMeta(), stop.actions(), control.usage());
        } catch (ExecutionControl.InactiveExecutionException e) {
            finishAbort(task, executionId, dispatch, "inactive", ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code(),
                    "执行已失活或中止", Map.of(), 0, control.usage());
        } catch (ExecutionControl.BudgetExceededException e) {
            finishAbort(task, executionId, dispatch, "budget_exhausted", ErrorCodeConstants.AI_EXECUTION_FINISHED.code(),
                    "预算耗尽", Map.of(), 0, control.usage());
        } catch (ServiceException e) {
            // 模型调用失败要暴露真实原因（详设 4.2）：AiFailureReason 脱敏并跳过通用包装文案，避免 terminate_msg 只剩错误码。
            String reason = AiFailureReason.of(e, TERMINATE_MSG_MAX);
            boolean modelCall = e.getCode() != null
                    && e.getCode() == ErrorCodeConstants.AI_MODEL_CALL_FAILED.code();
            log.warn("[UI执行] 批次终止 code={} type={} reason={}", e.getCode(), e.getClass().getSimpleName(), reason);
            finishAbort(task, executionId, dispatch, modelCall ? "model_call_failed" : "execution_error",
                    ErrorCodeConstants.AI_MODEL_CALL_FAILED.code(), reason, Map.of(), 0, control.usage());
        } catch (RuntimeException e) {
            // 非业务异常同样保留可排查的真实原因，不再统一写成「UI 执行处理器异常」。
            String reason = AiFailureReason.of(e, TERMINATE_MSG_MAX);
            log.warn("[UI执行] 批次异常终止 type={} reason={}", e.getClass().getSimpleName(), reason);
            finishAbort(task, executionId, dispatch, "execution_error", ErrorCodeConstants.AI_MODEL_CALL_FAILED.code(),
                    reason, Map.of(), 0, control.usage());
        }
    }

    private Map<String, Object> iterateCases(AiTask task, AiTaskExecution execution, AiModelConfig model,
                                             RunnerSessionRef dispatch,
                                             ExecutionControl control) {
        UiExecutionInput input = UiExecutionInput.parse(task.getInput());
        Map<?, ?> frozen = task.getInput().get("frozen") instanceof Map<?, ?> value ? value : Map.of();
        List<Map<String, Object>> cases = caseNodes(frozen);
        UiActionPolicy.Config config = UiActionPolicy.config(frozen);
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put(Constants.ExecutionResult.PASS, 0);
        counts.put(Constants.ExecutionResult.FAIL, 0);
        counts.put(Constants.ExecutionResult.BLOCK, 0);
        counts.put(Constants.ExecutionResult.SKIPPED, 0);
        counts.put(Constants.ExecutionResult.UNTESTED, 0);
        List<Map<String, Object>> caseResults = new ArrayList<>();
        int[] actions = {0};
        // 用例级循环里也要写阻塞判定轨迹行，故在此提前解析批次 planId（与 runCaseInner 同源）。
        UUID planId = parseUuid(frozen.get("planId"));

        int caseOrder = 0;
        for (Map<String, Object> caseNode : cases) {
            String nodeId = String.valueOf(caseNode.get("nodeId"));
            // 用例序号统一按冻结快照顺序重编号为 1..N：快照 sortOrder 可能是 1 基也可能是 0 基，
            // 直接沿用会让轨迹与进度文案整体偏移一位（详设 4.2）。
            int caseSort = ++caseOrder;
            try {
                checkStop(task, execution.getId(), dispatch, control, actions[0], nodeId, caseSort);
                String result;
                try {
                    result = runCase(task, execution, model, dispatch, frozen, config, input, caseNode, caseSort,
                            control, actions);
                } catch (CaseBlockSignal e) {
                    result = Constants.ExecutionResult.BLOCK;
                    recordStatus(execution.getId(), caseSummary(caseSort, caseNode, "阻塞：" + e.getMessage()),
                            detail("block", nodeId, caseSort, caseTitle(caseNode)));
                    writeback.appendBlocked(task.getId(), execution.getId(), parseUuid(nodeId), blockNote(e));
                    // 阻塞原因必须落到轨迹：执行轨迹卡片徽标只认 verdict 行，否则表现为「未判定」而看不到原因（详设 4.2/4.3）。
                    appendAction(task, execution, planId, parseUuid(nodeId), caseSort, "verify", "verdict",
                            "verdict", Map.<String, Object>of("verdict", "BLOCK", "reason", e.getMessage()),
                            "阻断判定", null, null, null, control);
                }
                counts.put(result, (Integer) counts.get(result) + 1);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("nodeId", nodeId);
                item.put("title", String.valueOf(caseNode.getOrDefault("title", "")));
                item.put("result", result);
                caseResults.add(item);
            } catch (StopSignal stop) {
                Map<String, Object> partial = partialMeta(counts, caseResults, control.usage(), actions[0]);
                partial.putAll(stop.partialMeta());
                throw new StopSignal(stop.reason(), stop.code(), stop.getMessage(), partial, stop.actions());
            }
        }
        return partialMeta(counts, caseResults, control.usage(), actions[0]);
    }

    private String runCase(AiTask task, AiTaskExecution execution, AiModelConfig model,
                           RunnerSessionRef dispatch, Map<?, ?> frozen,
                           UiActionPolicy.Config config, UiExecutionInput input, Map<String, Object> caseNode,
                           int caseSort, ExecutionControl control, int[] actions)
            throws CaseBlockSignal {
        UUID nodeId = parseUuid(caseNode.get("nodeId"));
        Set<String> grantedAliases = new LinkedHashSet<>();
        try {
            return runCaseInner(task, execution, model, dispatch, frozen, config, input, caseNode, nodeId,
                    caseSort, control, actions, grantedAliases);
        } finally {
            revokeCaseCredentials(task, execution, dispatch, nodeId, grantedAliases);
        }
    }

    private String runCaseInner(AiTask task, AiTaskExecution execution, AiModelConfig model,
                           RunnerSessionRef dispatch, Map<?, ?> frozen,
                           UiActionPolicy.Config config, UiExecutionInput input, Map<String, Object> caseNode,
                           UUID nodeId, int caseSort, ExecutionControl control, int[] actions,
                           Set<String> grantedAliases)
            throws CaseBlockSignal {
        UUID planId = parseUuid(frozen.get("planId"));
        String caseContext = buildCaseContext(frozen, caseNode);
        List<Map<String, Object>> children = children(caseNode);
        List<String> expectations = titlesOf(children, Constants.NodeType.EXPECTED);
        List<Map<String, Object>> steps = byType(children, Constants.NodeType.STEP);
        if (steps.isEmpty()) {
            steps = syntheticSteps(expectations);
            recordStatus(execution.getId(), caseSummary(caseSort, caseNode, "无步骤用例拆解完成"),
                    decomposeDetail(nodeId, caseSort, caseTitle(caseNode), steps));
        }
        if (expectations.isEmpty()) {
            throw new CaseBlockSignal("missing_expectation");
        }

        Deque<String> history = new ArrayDeque<>();
        Map<String, Object> latest = Map.of();
        Map<String, Integer> failedSignatures = new LinkedHashMap<>();

        for (int index = 0; index < steps.size(); index++) {
            String stepTitle = String.valueOf(steps.get(index).getOrDefault("title", ""));
            int stepActions = 0;
            boolean stepDone = false;
            while (!stepDone) {
                checkStop(task, execution.getId(), dispatch, control, actions[0], nodeId.toString(), caseSort);
                if (stepActions >= input.stepActionLimit()) {
                    throw new CaseBlockSignal("step_action_limit");
                }
                String stepContext = "当前步骤 %d/%d：%s（步级上限 %d，已用 %d；输出 {\"stepDone\":true} 才进入步骤 %d）"
                        .formatted(index + 1, steps.size(), clip(stepTitle, 300), input.stepActionLimit(), stepActions,
                                Math.min(index + 2, steps.size()));
                String hints = buildHints(stepActions, input.stepActionLimit(), failedSignatures, index, steps.size());
                DecisionCall decisionCall = decide(task, execution, model, caseContext, stepContext,
                        latest, String.join("\n", history), hints, nodeId, control);
                UiStepDecision decision = decisionCall.decision();
                if (decision.stepDone()) {
                    traces.record(execution.getId(), Constants.AiTraceEventType.AI_DECISION,
                            "步骤 " + (index + 1) + " 完成", decisionDetail(decision, Map.of(), decisionCall));
                    stepDone = true;
                    break;
                }
                if (decision.block()) {
                    // 主动阻塞是合法的止损出口：前置条件无法用白名单原语完成时，别让模型改用脚本或硬试到步级耗尽。
                    traces.record(execution.getId(), Constants.AiTraceEventType.AI_DECISION,
                            decision.blockReason() == null ? "主动阻塞"
                                    : "主动阻塞：" + clip(decision.blockReason(), 80),
                            decisionDetail(decision, Map.of(), decisionCall));
                    throw new CaseBlockSignal("model_blocked", decision.blockReason());
                }
                Map<String, Object> params;
                try {
                    params = UiActionPolicy.check(decision, config);
                } catch (UiActionPolicy.ForbiddenSource e) {
                    traces.record(execution.getId(), Constants.AiTraceEventType.AI_DECISION,
                            UiTraceText.describe(decision.action(), decision.params(), latest),
                            decisionDetail(decision, decision.params(), decisionCall));
                    throw new CaseBlockSignal("evaluate_forbidden");
                } catch (IllegalArgumentException e) {
                    // 参数非法也要留下决策原文：只报 block 会让复盘看不到模型究竟给出了什么
                    traces.record(execution.getId(), Constants.AiTraceEventType.AI_DECISION,
                            UiTraceText.describe(decision.action(), decision.params(), latest),
                            decisionDetail(decision, decision.params(), decisionCall));
                    throw new CaseBlockSignal("invalid_action_params");
                }
                String actionText = UiTraceText.describe(decision.action(), params, latest);
                traces.record(execution.getId(), Constants.AiTraceEventType.AI_DECISION, actionText,
                        decisionDetail(decision, params, decisionCall));
                actions[0]++;
                long budgetSeq = actions[0];
                ensureCaseCredentials(task, execution, dispatch, frozen, nodeId, decision.action(), params,
                        grantedAliases);
                RunnerActionResult result;
                try {
                    result = sessions.executeAction(dispatch, budgetSeq, decision.action(), params,
                            ACTION_WAIT);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new StopSignal("interrupted", ErrorCodeConstants.AI_MODEL_CALL_FAILED.code(),
                            "动作等待被中断", unknownCaseMeta(nodeId, caseSort, "action", budgetSeq), actions[0]);
                } catch (Exception e) {
                    throw new StopSignal("runner_unavailable", ErrorCodeConstants.RUNNER_NOT_AVAILABLE.code(),
                            "Runner 会话不可用或回执无效", unknownCaseMeta(nodeId, caseSort, "action", budgetSeq), actions[0]);
                }
                stepActions++;
                Map<String, Object> afterAction = result.observation();
                if (result.ok() && result.stale()) {
                    afterAction = reobserve(task, dispatch, nodeId, caseSort, budgetSeq, afterAction);
                }
                appendAction(task, execution, planId, nodeId, caseSort, "action",
                        result.ok() ? "action" : "action_failed", decision.action(), params, actionText,
                        result.reasonCode(), afterAction, result.screenshotRef(), control);
                recordStatus(execution.getId(),
                        progressSummary(caseSort, caseNode, index + 1, steps.size(), actions[0]),
                        progressDetail(nodeId, caseSort, caseTitle(caseNode), index + 1, steps.size(),
                                actions[0], result.ok()));
                latest = afterAction;
                String signature = actionSignature(decision.action(), params);
                // 历史带上参数：只写动作名会让模型看不出「同参数原样重试」，也就无法自纠。
                history.addLast((stepActions) + ". " + decision.action() + " "
                        + clip(JsonUtils.toJsonString(params), 120) + " → "
                        + (result.ok() ? "ok" : clip(String.valueOf(result.reasonCode()), 40)));
                while (history.size() > RECENT_ACTIONS) {
                    history.removeFirst();
                }
                if (result.ok()) {
                    failedSignatures.remove(signature);
                } else {
                    failedSignatures.merge(signature, 1, Integer::sum);
                    while (failedSignatures.size() > FAILED_SIGNATURES_KEPT) {
                        failedSignatures.remove(failedSignatures.keySet().iterator().next());
                    }
                }
            }
        }

        UUID requestId = UUID.randomUUID();
        RunnerObserveResult observe;
        try {
            observe = sessions.observe(dispatch, requestId, "verify", OBSERVE_WAIT);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StopSignal("interrupted", ErrorCodeConstants.AI_MODEL_CALL_FAILED.code(),
                    "验证观察等待被中断", unknownCaseMeta(nodeId, caseSort, "verify", null), actions[0]);
        } catch (Exception e) {
            throw new StopSignal("runner_unavailable", ErrorCodeConstants.RUNNER_NOT_AVAILABLE.code(),
                    "验证取证失败或回执无效", unknownCaseMeta(nodeId, caseSort, "verify", null), actions[0]);
        }
        Integer observationSeq = appendAction(task, execution, planId, nodeId, caseSort, "verify", "observe",
                "observe", Map.of(), "观察页面并截图取证", null, observe.observation(), observe.screenshotRef(),
                control);
        UiVerdictValidator.Result verdict = decideVerdict(task, execution, model, nodeId, caseContext, expectations,
                observe, observationSeq, control);
        String note = "[AI判定] %s；证据：观察 %d，截图 %s".formatted(verdict.verdict().name(),
                observationSeq == null ? 0 : observationSeq,
                observe.screenshotRef() == null ? "无" : observe.screenshotRef());
        writeback.appendVerifiedVerdict(task.getId(), execution.getId(), nodeId, verdict, note);
        appendAction(task, execution, planId, nodeId, caseSort, "verify", "verdict", "verdict",
                Map.of("verdict", verdict.verdict().name(), "reason", verdict.reason().name()),
                "取证判定：" + verdictLabel(verdict.verdict()), null,
                observe.observation(), observe.screenshotRef(), control);
        recordStatus(execution.getId(), caseSummary(caseSort, caseNode, "判定 " + verdictLabel(verdict.verdict())),
                detail(verdict.verdict().name().toLowerCase(), nodeId.toString(), caseSort, caseTitle(caseNode)));
        return verdict.verdict().name().toLowerCase();
    }

    private DecisionCall decide(AiTask task, AiTaskExecution execution, AiModelConfig model, String caseContext,
                                String stepContext, Map<String, Object> observation, String history, String hints,
                                UUID nodeId, ExecutionControl control) throws CaseBlockSignal {
        String previous = null;
        for (int attempt = 0; attempt <= RETRIES; attempt++) {
            Map<String, String> variables = decisions.decisionVariables(caseContext, stepContext,
                    renderObservation(observation), history, hints);
            UiStepDecisionClient.Call call = decisions.call(task, execution, model,
                    UiStepDecisionClient.DECISION_SCENE, variables,
                    "依据冻结用例与当前观察输出下一动作或步骤完成，不要复述提示词。",
                    attempt == 0 ? null : REPAIR_HINT, previous,
                    requestContext(nodeId, stepContext, observation, history, hints), control);
            try {
                return new DecisionCall(UiStepDecision.parse(call.content()), call.rawRequest(), call.rawResponse(),
                        attempt, attempt == 0 ? null : "输出不是合法的单步决策 JSON");
            } catch (IllegalArgumentException e) {
                previous = call.content();
            }
        }
        throw new CaseBlockSignal("decision_parse_failed");
    }

    private UiVerdictValidator.Result decideVerdict(AiTask task, AiTaskExecution execution, AiModelConfig model,
                                                    UUID nodeId, String caseContext, List<String> expectations,
                                                    RunnerObserveResult observe, Integer observationSeq,
                                                    ExecutionControl control) throws CaseBlockSignal {
        UiVerdictValidator.CaseScope scope = new UiVerdictValidator.CaseScope(execution.getId(), nodeId);
        // 证据参数直接给出可照抄的 JSON：模型只会照抄结构化模板，让它自己拼序号/UUID 必然出错。
        String evidenceTemplate = "{\"observationSeq\":" + (observationSeq == null ? 0 : observationSeq)
                + ",\"screenshotRef\":\"" + (observe.screenshotRef() == null ? "" : observe.screenshotRef()) + "\"}";
        String evidenceText = "观察序号：" + (observationSeq == null ? 0 : observationSeq)
                + "；截图：" + (observe.screenshotRef() == null ? "无" : observe.screenshotRef())
                + "；" + observationStateText(observe.observation())
                + "；items[].evidence 逐字照抄：" + evidenceTemplate
                + "；观察：" + renderObservation(observe.observation());
        UiVerdictValidator.Evidence evidence = observationSeq == null || observe.screenshotRef() == null
                ? null : new UiVerdictValidator.Evidence(observationSeq, observe.screenshotRef());
        List<UiVerdictValidator.RecordedObservation> recorded = evidence == null ? List.of()
                : List.of(new UiVerdictValidator.RecordedObservation(scope, UiVerdictValidator.Phase.VERIFY, evidence));
        String previous = null;
        UiVerdictValidator.Result result = null;
        UiVerdictValidator.ModelVerdict parsed = null;
        for (int attempt = 0; attempt <= RETRIES; attempt++) {
            String hints = "必要预期：" + String.join(" | ", expectations);
            Map<String, String> variables = decisions.verdictVariables(caseContext, evidenceText, hints);
            UiStepDecisionClient.Call call = decisions.call(task, execution, model,
                    UiStepDecisionClient.VERDICT_SCENE, variables,
                    "逐项比对必要预期与本次证据，只输出 JSON。",
                    attempt == 0 ? null : VERDICT_REPAIR_HINT, previous,
                    requestContext(nodeId, "验证阶段：取证判定", observe.observation(), null, hints), control);
            Map<String, Object> traceDetail = new LinkedHashMap<>();
            traceDetail.put("decision", "verdict");
            traceDetail.put("rawRequest", call.rawRequest());
            traceDetail.put("rawResponse", call.rawResponse());
            if (attempt > 0) {
                traceDetail.put("repairAttempt", attempt);
                traceDetail.put("validationError", "判定输出不满足四值 JSON 契约");
            }
            traces.record(execution.getId(), Constants.AiTraceEventType.AI_DECISION, "取证判定", traceDetail);
            String output = call.content();
            try {
                parsed = UiModelVerdict.parse(output);
            } catch (IllegalArgumentException e) {
                previous = output;
                continue;
            }
            UiVerdictValidator.UnsupportedCapability unsupported = parsed.verdict() == UiVerdictValidator.Verdict.SKIPPED
                    && "unsupported_file_upload".equals(parsed.reason())
                    ? UiVerdictValidator.UnsupportedCapability.FILE_UPLOAD : null;
            result = UiVerdictValidator.validate(scope, expectations, parsed, recorded, unsupported);
            if (result.reason() != UiVerdictValidator.Reason.INVALID_EVIDENCE) {
                break;
            }
            // 结构性不合格（改写预期原文或证据引用不符）先回灌具体不一致要求重填，不直接判阻塞。
            previous = output;
        }
        if (result == null) {
            return new UiVerdictValidator.Result(UiVerdictValidator.Verdict.BLOCK,
                    UiVerdictValidator.Reason.INVALID_EVIDENCE, List.of());
        }
        if (result.reason() != UiVerdictValidator.Reason.EXPECTATIONS_MET
                && result.reason() != UiVerdictValidator.Reason.COUNTEREVIDENCE) {
            // 判定未取证时需要能看到模型原始结论与条目，否则只能看到 INVALID_EVIDENCE 无从定位。
            log.warn("[UiExecution][判定未取证][case={}, verdict={}, reason={}, items={}, 必要预期={}]", nodeId,
                    parsed == null ? null : parsed.verdict(), result.reason(),
                    parsed == null ? List.of() : parsed.items().stream().map(item -> Map.of(
                            "expectation", String.valueOf(item.expectation()),
                            "met", String.valueOf(item.met()),
                            "seq", item.evidence() == null ? 0 : item.evidence().observationSeq(),
                            "ref", String.valueOf(item.evidence() == null ? null : item.evidence().screenshotRef())))
                            .toList(),
                    expectations);
        }
        return result;
    }

    private Integer appendAction(AiTask task, AiTaskExecution execution, UUID planId, UUID nodeId, int caseSort,
                                 String phase, String kind, String action, Map<String, Object> params,
                                 String actionText, String reasonCode, Map<String, Object> observation,
                                 String screenshotRef, ExecutionControl control) {
        UiActionLogRecorder.Command command = new UiActionLogRecorder.Command(task.getProjectId(), task.getId(),
                execution.getId(), planId, nodeId, caseSort, phase, kind, action, null, params, actionText,
                reasonCode, observation, screenshotRef, null, null);
        return actionLogs.append(command);
    }

    /** 决策事件明细：动作 + 参数 + 原始请求 / 响应，修复重试另附次数与校验错误（AI 底座 2.6.3）。 */
    private static Map<String, Object> decisionDetail(UiStepDecision decision, Map<String, Object> params,
                                                      DecisionCall call) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("action", decision.stepDone() ? "stepDone" : decision.block() ? "block" : decision.action());
        detail.put("params", params);
        if (decision.block() && decision.blockReason() != null) {
            detail.put("blockReason", decision.blockReason());
        }
        detail.put("rawRequest", call.rawRequest());
        detail.put("rawResponse", call.rawResponse());
        if (call.repairAttempt() > 0) {
            detail.put("repairAttempt", call.repairAttempt());
            detail.put("validationError", call.validationError());
        }
        return detail;
    }

    /** 请求摘要的 UI 业务上下文：不含 system 提示词、模型 options 与密钥（AI 底座 4.2）。 */
    private static Map<String, Object> requestContext(UUID nodeId, String stepContext,
                                                      Map<String, Object> observation, String history, String hints) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("taskType", Constants.AiTaskType.UI_EXECUTION);
        context.put("caseNodeId", nodeId == null ? null : nodeId.toString());
        context.put("step", stepContext);
        context.put("observation", UiTraceText.digest(observation));
        context.put("history", history);
        context.put("hints", hints);
        return context;
    }

    private void checkStop(AiTask task, UUID executionId,
                           RunnerSessionRef dispatch,
                           ExecutionControl control, int actions, String nodeId, int caseSort) {
        if (!lifecycle.isCurrentActive(task.getId(), executionId) || !isActiveExecution(task)) {
            throw new StopSignal("cancelled", ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code(), "用户中止或执行失活",
                    unknownCaseMeta(nodeId, caseSort, "action", null), actions);
        }
    }

    private boolean isActiveExecution(AiTask task) {
        return Constants.AiTaskFlowStatus.RUNNING.equals(task.getStatus());
    }

    private void finishSuccess(AiTask task, UUID executionId, RunnerSessionRef dispatch,
                               Map<String, Object> resultMeta, ExecutionLifecycle.Usage usage) {
        lifecycle.succeed(task.getId(), executionId, List.of(), resultMeta, usage, false);
        scheduleScreenshotCleanup(task, executionId);
        sessions.end(task.getId(), "done");
        jobLifecycle.finish(dispatch.jobId());
    }

    private void finishAbort(AiTask task, UUID executionId, RunnerSessionRef dispatch,
                             String reason, int code, String message, Map<String, Object> partial, int actions,
                             ExecutionLifecycle.Usage usage) {
        Map<String, Object> abortMeta = new LinkedHashMap<>(partial);
        abortMeta.put("reason", reason);
        abortMeta.putIfAbsent("unknownCaseIds", List.of());
        abortMeta.put("actions", actions);
        abortMeta.put("tokensIn", usage.tokensIn());
        abortMeta.put("tokensOut", usage.tokensOut());
        abortMeta.put("cost", usage.cost());
        lifecycle.terminateWithAbortMeta(task.getId(), executionId, code, message, abortMeta);
        scheduleScreenshotCleanup(task, executionId);
        sessions.end(task.getId(), "aborted");
        if ("cancelled".equals(reason)) {
            jobLifecycle.cancel(dispatch.jobId());
        } else {
            jobLifecycle.fail(dispatch.jobId(), reason);
        }
    }

    /** 截图不随批次终态立即删除：登记保留期任务，由每日扫描按 verdict / 动作区分回收。 */
    private void scheduleScreenshotCleanup(AiTask task, UUID executionId) {
        try {
            screenshotCleanup.scheduleForExecution(task.getProjectId(), executionId);
        } catch (RuntimeException e) {
            // 清理登记失败不能影响执行终态落库，留待孤儿扫描兜底。
            log.warn("UI 截图清理任务登记失败 executionId={}", executionId, e);
        }
    }

    private void recordStatus(UUID executionId, String summary, Map<String, Object> detail) {
        traces.record(executionId, Constants.AiTraceEventType.STATUS_CHANGE, summary, detail);
    }

    private static Map<String, Object> detail(String status, String nodeId, int caseSort, String caseTitle) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("kind", "ui_progress");
        detail.put("status", status);
        detail.put("nodeId", nodeId);
        detail.put("caseSort", caseSort);
        detail.put("caseTitle", caseTitle);
        return detail;
    }

    private static Map<String, Object> progressDetail(UUID nodeId, int caseSort, String caseTitle, int step, int total,
                                                      int actions, boolean ok) {
        Map<String, Object> detail = detail("running", nodeId == null ? null : nodeId.toString(), caseSort, caseTitle);
        detail.put("step", step);
        detail.put("stepTotal", total);
        detail.put("actions", actions);
        detail.put("ok", ok);
        return detail;
    }

    private static Map<String, Object> decomposeDetail(UUID nodeId, int caseSort, String caseTitle,
                                                       List<Map<String, Object>> steps) {
        Map<String, Object> detail = detail("decomposed", nodeId == null ? null : nodeId.toString(), caseSort,
                caseTitle);
        detail.put("kind", "ui_decompose");
        detail.put("steps", steps.stream().map(step -> String.valueOf(step.getOrDefault("title", ""))).toList());
        return detail;
    }

    private static String caseTitle(Map<String, Object> caseNode) {
        return clip(String.valueOf(caseNode.getOrDefault("title", "")), 200);
    }

    /** 进度与状态摘要统一带用例序号与标题，运行中不必回读用例快照就知道在跑哪条。 */
    private static String caseSummary(int caseSort, Map<String, Object> caseNode, String action) {
        String title = caseTitle(caseNode);
        String prefix = "用例 " + caseSort + (title.isBlank() ? "" : " · " + title);
        return prefix + " · " + action;
    }

    /** 阻塞记录备注：原因码必填，模型给出的原因附在后面供人工复盘（详设 4.3）。 */
    private static String blockNote(CaseBlockSignal signal) {
        return "[AI判定] block；原因：" + signal.getMessage();
    }

    private static String progressSummary(int caseSort, Map<String, Object> caseNode, int step, int total,
                                          int actions) {
        return caseSummary(caseSort, caseNode, "步骤 " + step + "/" + total + " · 已 " + actions + " 动作");
    }

    private static String verdictLabel(UiVerdictValidator.Verdict verdict) {
        return switch (verdict) {
            case PASS -> "通过";
            case FAIL -> "失败";
            case BLOCK -> "阻塞";
            case SKIPPED -> "跳过";
        };
    }

    private static Map<String, Object> partialMeta(Map<String, Object> counts, List<Map<String, Object>> caseResults,
                                                   ExecutionLifecycle.Usage usage, int actions) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("counts", new LinkedHashMap<>(counts));
        meta.put("caseResults", new ArrayList<>(caseResults));
        meta.put("budget", Map.of("actions", actions, "tokens",
                (long) usage.tokensIn() + usage.tokensOut(), "cost", usage.cost()));
        return meta;
    }

    private static Map<String, Object> unknownCaseMeta(UUID nodeId, int caseSort, String phase, Long budgetSeq) {
        return unknownCaseMeta(nodeId == null ? null : nodeId.toString(), caseSort, phase, budgetSeq);
    }

    private static Map<String, Object> unknownCaseMeta(String nodeId, int caseSort, String phase, Long budgetSeq) {
        if (nodeId == null || nodeId.isBlank()) {
            return Map.of();
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("snapshotNodeId", nodeId);
        item.put("caseSort", caseSort);
        item.put("phase", phase);
        if (budgetSeq != null) {
            item.put("budgetSeq", budgetSeq);
        }
        return Map.of("unknownCaseIds", List.of(item));
    }

    private static List<Map<String, Object>> caseNodes(Map<?, ?> frozen) {
        if (!(frozen.get("cases") instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> cases = new ArrayList<>();
        for (Object value : raw) {
            if (value instanceof Map<?, ?> map) {
                cases.add(copy(map));
            }
        }
        cases.sort(Comparator.comparingInt(node -> ((Number) node.getOrDefault("sortOrder", 0)).intValue()));
        return cases;
    }

    private static List<Map<String, Object>> children(Map<String, Object> caseNode) {
        if (!(caseNode.get("children") instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> children = new ArrayList<>();
        for (Object value : raw) {
            if (value instanceof Map<?, ?> map) {
                children.add(copy(map));
            }
        }
        children.sort(Comparator.comparingInt(node -> ((Number) node.getOrDefault("sortOrder", 0)).intValue()));
        return children;
    }

    private static List<Map<String, Object>> byType(List<Map<String, Object>> children, String type) {
        return children.stream().filter(child -> type.equals(child.get("type"))).toList();
    }

    private static List<String> titlesOf(List<Map<String, Object>> children, String type) {
        return byType(children, type).stream()
                .map(child -> clip(String.valueOf(child.getOrDefault("title", "")), 500))
                .filter(value -> !value.isBlank())
                .toList();
    }

    private static List<Map<String, Object>> syntheticSteps(List<String> expectations) {
        // 需求 3.3/3.4：无步骤用例拆解至多 10 步，超出部分并入第 10 步以免单用例步骤膨胀。
        int size = Math.min(expectations.size(), 10);
        List<Map<String, Object>> steps = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            String title = "验证：" + expectations.get(i);
            if (i == size - 1 && expectations.size() > size) {
                List<String> rest = expectations.subList(i, expectations.size());
                title = "验证：" + String.join("、", rest);
            }
            steps.add(Map.of("title", title));
        }
        return steps;
    }

    private static String buildCaseContext(Map<?, ?> frozen, Map<String, Object> caseNode) {
        StringBuilder text = new StringBuilder();
        appendEnvironment(text, frozen);
        text.append("# 用例：").append(clip(String.valueOf(caseNode.getOrDefault("title", "")), 300)).append('\n');
        String modulePath = modulePath(frozen, caseNode);
        if (!modulePath.isBlank()) {
            text.append("模块锚点：").append(clip(modulePath, 300)).append('\n');
        }
        List<Map<String, Object>> children = children(caseNode);
        appendTitles(text, "前置条件", titlesOf(children, Constants.NodeType.PRECONDITION));
        appendTitles(text, "步骤", titlesOf(children, Constants.NodeType.STEP));
        appendTitles(text, "必要预期", titlesOf(children, Constants.NodeType.EXPECTED));
        return clip(text.toString(), 16 * 1024);
    }

    /**
     * 按用例最小化授予凭据：只在模型确实使用 {{别名}} 占位符时下发，并累计到当前用例的授权集合。
     * 明文仅经 Runner 帧传递，不进轨迹、日志或冻结结构。
     */
    private void ensureCaseCredentials(AiTask task, AiTaskExecution execution,
                                       RunnerSessionRef dispatch, Map<?, ?> frozen, UUID nodeId,
                                       String action, Map<String, Object> params, Set<String> grantedAliases)
            throws CaseBlockSignal {
        if (!"fill".equals(action) || !(params.get("value") instanceof String value)) {
            return;
        }
        Set<String> needed = new LinkedHashSet<>();
        Matcher matcher = CREDENTIAL_PLACEHOLDER.matcher(value);
        while (matcher.find()) {
            String alias = matcher.group(1).trim();
            if (!alias.isEmpty()) {
                needed.add(alias);
            }
        }
        if (needed.isEmpty()) {
            return;
        }
        if (!accountAliases(frozen).containsAll(needed)) {
            throw new CaseBlockSignal("unknown_credential_alias");
        }
        if (grantedAliases.containsAll(needed)) {
            return;
        }
        if (!(frozen.get("environment") instanceof Map<?, ?> env)
                || !(env.get("id") instanceof String environmentId)) {
            throw new CaseBlockSignal("credential_unavailable");
        }
        Set<String> union = new LinkedHashSet<>(grantedAliases);
        union.addAll(needed);
        Map<String, Object> grant;
        try {
            grant = caseCredentials.grant(task.getProjectId(), UUID.fromString(environmentId), union);
        } catch (UiPresetCredentials.Unavailable | IllegalArgumentException e) {
            throw new CaseBlockSignal("credential_unavailable");
        }
        if (!(grant.get("expiresAt") instanceof String expiresAt)
                || !(grant.get("credentials") instanceof Map<?, ?> secrets)) {
            throw new CaseBlockSignal("credential_unavailable");
        }
        Map<String, String> plain = new LinkedHashMap<>();
        secrets.forEach((alias, secret) -> {
            if (alias instanceof String key && secret instanceof String text) {
                plain.put(key, text);
            }
        });
        try {
            sessions.grantCaseCredentials(dispatch, nodeId == null ? "" : nodeId.toString(),
                    Instant.parse(expiresAt), plain);
        } catch (IOException | RuntimeException e) {
            throw new CaseBlockSignal("credential_grant_failed");
        }
        grantedAliases.clear();
        grantedAliases.addAll(union);
        credentialEvent(execution.getId(), nodeId, "authorized", union.size());
    }

    private void revokeCaseCredentials(AiTask task, AiTaskExecution execution,
                                       RunnerSessionRef dispatch, UUID nodeId,
                                       Set<String> grantedAliases) {
        if (grantedAliases.isEmpty() || nodeId == null) {
            return;
        }
        try {
            sessions.grantCaseCredentials(dispatch, nodeId.toString(),
                    Instant.now().plusSeconds(60), Map.of());
            credentialEvent(execution.getId(), nodeId, "closed", grantedAliases.size());
        } catch (IOException | RuntimeException ignored) {
            // 清理失败不改变用例终态；Runner 到期与批次结束仍会清零。
        }
    }

    private void credentialEvent(UUID executionId, UUID nodeId, String event, int accountCount) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("kind", "ui_credential_scope");
        detail.put("event", event);
        if (nodeId != null) {
            detail.put("caseId", nodeId.toString());
        }
        detail.put("accountCount", accountCount);
        traces.recordIfActive(executionId, Constants.AiTraceEventType.STATUS_CHANGE, "凭据按用例授权范围", detail);
    }

    private static Set<String> accountAliases(Map<?, ?> frozen) {
        if (!(frozen.get("environment") instanceof Map<?, ?> env)
                || !(env.get("accounts") instanceof List<?> accounts)) {
            return Set.of();
        }
        Set<String> aliases = new LinkedHashSet<>();
        for (Object raw : accounts) {
            if (raw instanceof Map<?, ?> account && account.get("alias") instanceof String alias && !alias.isBlank()) {
                aliases.add(alias);
            }
        }
        return aliases;
    }

    /** 环境内容按冻结结构拼装：入口供导航、提示供决策、账号仅暴露别名/角色与占位符。 */
    private static void appendEnvironment(StringBuilder text, Map<?, ?> frozen) {
        if (!(frozen.get("environment") instanceof Map<?, ?> env)) {
            return;
        }
        text.append("# 环境：").append(clip(string(env, "name", ""), 200)).append('\n');
        if (env.get("entryUrls") instanceof List<?> entries && !entries.isEmpty()) {
            text.append("## 入口\n");
            for (Object raw : entries) {
                if (raw instanceof Map<?, ?> entry) {
                    text.append("- ").append(clip(string(entry, "name", ""), 100))
                            .append("：").append(clip(string(entry, "url", ""), 500))
                            .append('\n');
                }
            }
        }
        String dataState = env.get("dataState") == null ? "" : String.valueOf(env.get("dataState"));
        if (!dataState.isBlank()) {
            text.append("## 已知数据状态\n- ").append(clip(dataState, 1000)).append('\n');
        }
        String tips = env.get("tips") == null ? "" : String.valueOf(env.get("tips"));
        if (!tips.isBlank()) {
            text.append("## 操作提示 / 已知问题\n- ").append(clip(tips, 1000)).append('\n');
        }
        if (env.get("accounts") instanceof List<?> accounts && !accounts.isEmpty()) {
            text.append("## 可用账号（密码一律使用占位符，禁止输出明文）\n");
            for (Object raw : accounts) {
                if (raw instanceof Map<?, ?> account) {
                    String alias = string(account, "alias", "");
                    String role = string(account, "role", "");
                    text.append("- 别名 ").append(clip(alias, 100))
                            .append(role.isBlank() ? "" : "（角色：" + clip(role, 100) + "）")
                            .append("，密码占位符 {{").append(clip(alias, 100)).append("}}\n");
                }
            }
        }
    }

    private static void appendTitles(StringBuilder target, String heading, List<String> titles) {
        target.append("## ").append(heading).append('\n');
        if (titles.isEmpty()) {
            target.append("- （无）\n");
            return;
        }
        for (String title : titles) {
            target.append("- ").append(title).append('\n');
        }
    }

    private static String modulePath(Map<?, ?> frozen, Map<String, Object> caseNode) {
        Object documentId = caseNode.get("documentSnapshotId");
        if (!(frozen.get("modules") instanceof List<?> modules) || documentId == null) {
            return "";
        }
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Object value : modules) {
            if (value instanceof Map<?, ?> map && map.get("id") != null) {
                byId.put(String.valueOf(map.get("id")), copy(map));
            }
        }
        Map<String, Object> current = byId.get(String.valueOf(documentId));
        Deque<String> names = new ArrayDeque<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        while (current != null && seen.add(String.valueOf(current.get("id")))) {
            names.addFirst(String.valueOf(current.getOrDefault("name", "")));
            Object parent = current.get("parentId");
            current = parent == null ? null : byId.get(String.valueOf(parent));
        }
        return String.join(" / ", names);
    }

    /**
     * `stale` 表示 Runner 的 ref 映射已整体重建（详设 9-runner 4.6）：回执里的快照可能早于界面稳定，
     * 直接拿它决策会让模型照着旧界面原样重试（实测点「确定」后回执仍带弹窗，模型又点一次必 not_found）。
     * 重观察失败不换掉已有回执：宁可基于稍旧观察决策，也不中断用例。
     */
    private Map<String, Object> reobserve(AiTask task, RunnerSessionRef dispatch, UUID nodeId,
                                          int caseSort, long budgetSeq, Map<String, Object> fallback) {
        try {
            RunnerObserveResult observed = sessions.observe(dispatch, UUID.randomUUID(), "stale",
                    OBSERVE_WAIT);
            Map<String, Object> observation = observed.observation();
            return observation == null || observation.isEmpty() ? fallback : observation;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StopSignal("interrupted", ErrorCodeConstants.AI_MODEL_CALL_FAILED.code(),
                    "重观察等待被中断", unknownCaseMeta(nodeId, caseSort, "action", budgetSeq), (int) budgetSeq);
        } catch (Exception e) {
            return fallback;
        }
    }

    static String buildHints(int stepActions, int limit, Map<String, Integer> failedSignatures,
                             int stepIndex, int stepTotal) {
        List<String> hints = new ArrayList<>();
        // 步骤只有模型显式输出 stepDone 才前进：缺这句时模型把「继续动作」当成推进步骤，
        // 实测在同一步里反复点「新建」建出多个工作空间，19 个动作仍停在步骤 1/2。
        if (stepActions >= 1 && stepIndex + 1 < stepTotal) {
            hints.add("步骤纪律：当前仍是步骤 " + (stepIndex + 1) + "/" + stepTotal
                    + "，只有输出 {\"stepDone\":true} 才会进入步骤 " + (stepIndex + 2)
                    + "；本步骤目标一旦在观察中达成，必须立即只输出 {\"stepDone\":true}，"
                    + "不要再执行后续步骤的动作。");
        }
        if (limit > 0 && stepActions * 100 >= limit * 80) {
            hints.add("已使用 80% 步级动作预算，请尽快完成当前步骤。");
        }
        failedSignatures.forEach((signature, count) -> {
            if (count >= 2) {
                hints.add("动作 " + signature + " 已原样失败 " + count
                        + " 次：ref 只在生成它的那次观察内有效，请改用最新观察里的 ref 或可见文本重新定位。");
            }
        });
        return String.join("\n", hints);
    }

    static String actionSignature(String action, Map<String, Object> params) {
        return action + " " + JsonUtils.toJsonString(params == null ? Map.of() : params);
    }

    /**
     * 判定证据前置的确定性界面状态：弹窗是否存在只取 semantic.dialogs，
     * 页面上的「新建…」入口文案不代表弹窗未关闭——模型把入口误读成弹窗会判出假反证。
     */
    static String observationStateText(Map<String, Object> observation) {
        if (observation == null || observation.isEmpty()) {
            return "界面状态：无观察";
        }
        Object semanticRaw = observation.get("semantic");
        Map<?, ?> semantic = semanticRaw instanceof Map<?, ?> map ? map : Map.of();
        List<?> dialogs = semantic.get("dialogs") instanceof List<?> list ? list : List.of();
        List<?> toasts = semantic.get("toasts") instanceof List<?> list ? list : List.of();
        return "界面状态：标题=" + string(observation, "title", "")
                + "；地址=" + string(observation, "url", "")
                + "；打开弹窗=" + (dialogs.isEmpty() ? "无" : dialogs.size() + " 个")
                + "；提示条=" + (toasts.isEmpty() ? "无" : String.join(" | ",
                        toasts.stream().map(String::valueOf).toList()));
    }

    /**
     * 观察按「标题 / 语义 / 元素」压缩成行文本：整段 JSON 在真实页面上超过 1 万字符，
     * 按字符首段截断会把弹窗输入框与按钮切掉，模型只能靠猜 placeholder（实测猜错即 not_found）。
     * 因此只保留可交互元素与带文本元素，并优先列可交互元素，保证关键定位信息不会被截断。
     */
    static String renderObservation(Map<String, Object> observation) {
        if (observation == null || observation.isEmpty()) {
            return "（无最新观察）";
        }
        StringBuilder text = new StringBuilder();
        text.append("标题=").append(string(observation, "title", ""))
                .append("；地址=").append(string(observation, "url", ""))
                .append("；框架=").append(string(observation, "frameId", "main"))
                .append("；元素已截断=").append(Boolean.TRUE.equals(observation.get("truncated")) ? "是" : "否")
                .append('\n');
        if (observation.get("semantic") instanceof Map<?, ?> semantic) {
            text.append("弹窗=").append(joinValues(semantic.get("dialogs")))
                    .append("；提示条=").append(joinValues(semantic.get("toasts")));
            Object evaluateResult = semantic.get("evaluateResult");
            if (evaluateResult != null) {
                text.append("；evaluate 结果=").append(clip(String.valueOf(evaluateResult), 300));
            }
            text.append('\n');
        }
        appendElements(text, observation.get("elements"));
        return text.toString();
    }

    private static void appendElements(StringBuilder text, Object raw) {
        if (!(raw instanceof List<?> elements) || elements.isEmpty()) {
            text.append("元素：无\n");
            return;
        }
        List<String> kept = new ArrayList<>();
        int folded = 0;
        // 目标由模型选，服务端只能给「候选目标 + 文本锚点」：没有文本、可访问名又不可操作的
        // 结构包装（div / svg / path / header 等）永远不是可靠点击目标，只占上下文。
        int dialogDepth = -1;
        for (Object element : elements) {
            if (!(element instanceof Map<?, ?> node)) {
                continue;
            }
            int depth = intValue(node.get("depth"), 0);
            String role = string(node, "role", "");
            if ("dialog".equals(role) || "alertdialog".equals(role)) {
                dialogDepth = depth;
            } else if (dialogDepth >= 0 && depth <= dialogDepth) {
                dialogDepth = -1;
            }
            String line = elementLine(node);
            if (line.isEmpty()) {
                continue;
            }
            // 弹窗内部一律保留：写操作高发区，且弹窗元素量有限，宁可多几行也不漏控件。
            if (dialogDepth >= 0 || ACTIONABLE_ROLES.contains(role) || hasAccessibleName(node)) {
                kept.add(line);
            } else {
                folded++;
            }
        }
        text.append("元素（共 ").append(elements.size()).append("，列出 ").append(kept.size())
                .append("，折叠 ").append(folded).append(" 个无文本结构节点）：\n");
        int written = appendLines(text, kept, OBSERVATION_BUDGET);
        int remaining = kept.size() - written;
        if (remaining > 0) {
            // 截断必须显式告知模型，否则会把「没列出」当成「页面上没有」。
            text.append("…（还有 ").append(remaining).append(" 个元素未列出，改用 find_text 或更精确的 refHint 定位）\n");
        }
    }

    private static boolean hasAccessibleName(Map<?, ?> node) {
        return hasText(node.get("text")) || hasText(node.get("placeholder")) || hasText(node.get("name"));
    }

    private static boolean hasText(Object value) {
        return value != null && !String.valueOf(value).isEmpty();
    }

    private static int intValue(Object value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int appendLines(StringBuilder text, List<String> lines, int budget) {
        int written = 0;
        for (String line : lines) {
            if (text.length() + line.length() > budget) {
                break;
            }
            text.append(line).append('\n');
            written++;
        }
        return written;
    }

    private static String elementLine(Map<?, ?> node) {
        String ref = string(node, "ref", "");
        if (ref.isEmpty()) {
            return "";
        }
        StringBuilder line = new StringBuilder(ref).append(" | ").append(string(node, "role", ""))
                .append(" | depth=").append(string(node, "depth", "0"));
        appendField(line, "text", node.get("text"));
        appendField(line, "placeholder", node.get("placeholder"));
        appendField(line, "name", node.get("name"));
        return line.toString();
    }

    private static void appendField(StringBuilder line, String name, Object value) {
        if (value == null) {
            return;
        }
        String text = String.valueOf(value);
        if (text.isEmpty()) {
            return;
        }
        line.append(" | ").append(name).append("=\"").append(clip(text, 120)).append('"');
    }

    private static String joinValues(Object raw) {
        if (!(raw instanceof List<?> values) || values.isEmpty()) {
            return "无";
        }
        return String.join(" | ", values.stream().map(String::valueOf).toList());
    }

    private static String string(Map<?, ?> source, String key, String fallback) {
        Object value = source.get(key);
        return value == null ? fallback : String.valueOf(value);
    }

    private static String clip(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    private static UUID parseUuid(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(String.valueOf(value));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Map<String, Object> copy(Map<?, ?> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    private record DecisionCall(UiStepDecision decision, Map<String, Object> rawRequest,
                                Map<String, Object> rawResponse, int repairAttempt, String validationError) {
    }

    private static final class CaseBlockSignal extends RuntimeException {
        CaseBlockSignal(String message) {
            this(message, null);
        }

        CaseBlockSignal(String message, String detail) {
            // 原因截断上限与 ai_decision 的 reason 口径对齐（详设 4.2 定为 200 字符），阻塞轨迹读得到更完整原因。
            super(detail == null || detail.isBlank() ? message : message + " · " + clip(detail, 200));
        }
    }

    private static final class StopSignal extends RuntimeException {
        private final String reason;
        private final int code;
        private final Map<String, Object> partialMeta;
        private final int actions;

        StopSignal(String reason, int code, String message, Map<String, Object> partialMeta, int actions) {
            super(message);
            this.reason = reason;
            this.code = code;
            this.partialMeta = partialMeta;
            this.actions = actions;
        }

        String reason() { return reason; }
        int code() { return code; }
        Map<String, Object> partialMeta() { return partialMeta; }
        int actions() { return actions; }
    }
}
