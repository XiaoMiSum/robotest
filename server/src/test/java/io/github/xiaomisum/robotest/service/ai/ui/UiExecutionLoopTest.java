package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.repository.ai.AiModelConfigMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskExecutionMapper;
import io.github.xiaomisum.robotest.service.ai.task.core.BudgetGuard;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionControl;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.ai.task.core.TraceRecorder;
import io.github.xiaomisum.robotest.service.runner.RunnerJobLifecycle;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerActionResult;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerBatchSessions;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerObserveResult;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerSessionRef;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UiExecutionLoopTest {

    @Mock private RunnerBatchSessions sessions;
    @Mock private ExecutionLifecycle lifecycle;
    @Mock private RunnerJobLifecycle jobLifecycle;
    @Mock private TraceRecorder traces;
    @Mock private AiTaskExecutionMapper executionMapper;
    @Mock private AiModelConfigMapper modelMapper;
    @Mock private UiStepDecisionClient decisions;
    @Mock private UiVerdictWritebackService writeback;
    @Mock private UiActionLogRecorder actionLogs;
    @Mock private BudgetGuard budgetGuard;
    @Mock private UiScreenshotCleanupService screenshotCleanup;
    @Mock private UiPresetCredentials caseCredentials;
    @InjectMocks private UiExecutionLoop loop;

    private AiTask task;
    private AiTaskExecution execution;
    private AiModelConfig model;
    private RunnerSessionRef dispatch;
    private UUID nodeId;

    @BeforeEach
    void setUp() {
        nodeId = UUID.randomUUID();
        UUID planId = UUID.randomUUID();
        UUID environmentId = UUID.randomUUID();
        task = new AiTask();
        task.setId(UUID.randomUUID());
        task.setProjectId(UUID.randomUUID());
        task.setSubmittedBy(UUID.randomUUID());
        task.setStatus(Constants.AiTaskFlowStatus.RUNNING);
        task.setInput(input(planId, environmentId, List.of(caseNode(nodeId, "登录用例", "提示已发送"))));

        execution = new AiTaskExecution();
        execution.setId(UUID.randomUUID());
        execution.setTaskId(task.getId());
        execution.setStatus(Constants.AiTaskExecutionStatus.RUNNING);
        execution.setModelId(UUID.randomUUID());
        execution.setBudget(Map.of("maxSteps", 100, "maxTokens", 3_000_000, "maxCost", 50));
        execution.setSteps(0);
        execution.setTokensIn(0);
        execution.setTokensOut(0);
        execution.setCost(BigDecimal.ZERO);

        model = new AiModelConfig();
        dispatch = new RunnerSessionRef(UUID.randomUUID(), task.getId(), execution.getId());

        when(executionMapper.selectById(execution.getId())).thenReturn(execution);
        when(modelMapper.selectById(execution.getModelId())).thenReturn(model);
        when(lifecycle.isCurrentActive(task.getId(), execution.getId())).thenReturn(true);
        when(lifecycle.succeed(any(), any(), any(), any(), any(), anyBoolean())).thenReturn(true);
        when(lifecycle.terminateWithAbortMeta(any(), any(), anyInt(), anyString(), anyMap())).thenReturn(true);
        when(executionMapper.heartbeat(any(), anyInt(), anyInt(), anyInt(), any())).thenReturn(true);
        when(actionLogs.append(any())).thenReturn(1);
    }

    @Test
    void successfulStepVerdictAndWritebackClosesBatch() throws Exception {
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.DECISION_SCENE),
                anyMap(), anyString(), isNull(), isNull(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("{\"stepDone\":true}"));
        when(decisions.verdictVariables(anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> Map.of("caseContext", invocation.getArgument(0),
                        "evidence", invocation.getArgument(1), "hints", invocation.getArgument(2)));
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.VERDICT_SCENE),
                argThat(variables -> variables.get("evidence") != null
                        && variables.get("evidence").contains("观察序号：1")
                        && variables.get("evidence").contains("b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3")
                        && variables.get("evidence").contains("界面状态：")
                        && variables.get("evidence").contains("打开弹窗=无")),
                anyString(), isNull(), isNull(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("""
                        {"verdict":"pass","items":[{"expectation":"提示已发送","met":true,
                        "evidence":{"observationSeq":1,"screenshotRef":"b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"}}]}
                        """));
        when(sessions.observe(eq(dispatch), any(UUID.class), eq("verify"), any()))
                .thenAnswer(invocation -> new RunnerObserveResult(invocation.getArgument(1),
                        Map.of("title", "验证页"), "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"));

        loop.run(task, execution.getId(), dispatch);

        verify(writeback).appendVerifiedVerdict(eq(task.getId()), eq(execution.getId()), eq(nodeId),
                argThat(result -> result.verdict() == UiVerdictValidator.Verdict.PASS
                        && result.reason() == UiVerdictValidator.Reason.EXPECTATIONS_MET),
                contains("[AI判定] PASS"));
        verify(lifecycle).succeed(eq(task.getId()), eq(execution.getId()), eq(List.of()),
                argThat(meta -> meta.containsKey("counts") && meta.containsKey("caseResults")),
                any(), eq(false));
        verify(sessions).end(task.getId(), "done");
        verify(jobLifecycle).finish(dispatch.jobId());
        verify(screenshotCleanup).scheduleForExecution(task.getProjectId(), execution.getId());
    }

    @Test
    void verdictInvalidEvidenceRetriesWithRepairHintInsteadOfBlocking() throws Exception {
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.DECISION_SCENE),
                anyMap(), anyString(), isNull(), isNull(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("{\"stepDone\":true}"));
        when(decisions.verdictVariables(anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> Map.of("caseContext", invocation.getArgument(0),
                        "evidence", invocation.getArgument(1), "hints", invocation.getArgument(2)));
        // 首次输出把必要预期改写了：结构不合格应回灌重填，而不是直接判阻塞
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.VERDICT_SCENE),
                anyMap(), anyString(), any(), any(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("""
                        {"verdict":"pass","items":[{"expectation":"提示发送成功","met":true,
                        "evidence":{"observationSeq":1,"screenshotRef":"b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"}}]}
                        """), call("""
                        {"verdict":"pass","items":[{"expectation":"提示已发送","met":true,
                        "evidence":{"observationSeq":1,"screenshotRef":"b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"}}]}
                        """));
        when(sessions.observe(eq(dispatch), any(UUID.class), eq("verify"), any()))
                .thenAnswer(invocation -> new RunnerObserveResult(invocation.getArgument(1),
                        Map.of("title", "验证页"), "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"));

        loop.run(task, execution.getId(), dispatch);

        verify(decisions, times(2)).call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.VERDICT_SCENE),
                argThat(variables -> variables.get("evidence").contains("items[].evidence 逐字照抄：")
                        && variables.get("evidence").contains("\"observationSeq\":1")
                        && variables.get("evidence").contains("b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3")),
                anyString(), any(), any(), anyMap(), any(ExecutionControl.class));
        verify(writeback).appendVerifiedVerdict(eq(task.getId()), eq(execution.getId()), eq(nodeId),
                argThat(result -> result.verdict() == UiVerdictValidator.Verdict.PASS
                        && result.reason() == UiVerdictValidator.Reason.EXPECTATIONS_MET),
                contains("[AI判定] PASS"));
    }

    @Test
    void staleActionReobservesBeforeNextDecision() throws Exception {
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.DECISION_SCENE),
                anyMap(), anyString(), isNull(), isNull(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("{\"action\":\"click\",\"params\":{\"refHint\":{\"text\":\"确定\"}}}"),
                        call("{\"stepDone\":true}"));
        // 回执里的快照仍带弹窗（界面还没稳定），stale=true 表示 ref 映射已重建
        when(sessions.executeAction(eq(dispatch), anyLong(), eq("click"), anyMap(), any()))
                .thenReturn(new RunnerActionResult(1L, true, null, true,
                        Map.of("title", "动作后旧快照", "semantic", Map.of("dialogs", List.of("新建工作空间"))), null));
        when(sessions.observe(eq(dispatch), any(UUID.class), eq("stale"), any()))
                .thenAnswer(invocation -> new RunnerObserveResult(invocation.getArgument(1),
                        Map.of("title", "重观察后稳定快照", "semantic", Map.of("dialogs", List.of())), null));
        when(decisions.verdictVariables(anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> Map.of("caseContext", invocation.getArgument(0),
                        "evidence", invocation.getArgument(1), "hints", invocation.getArgument(2)));
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.VERDICT_SCENE),
                anyMap(), anyString(), isNull(), isNull(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("""
                        {"verdict":"pass","items":[{"expectation":"提示已发送","met":true,
                        "evidence":{"observationSeq":1,"screenshotRef":"b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"}}]}
                        """));
        when(sessions.observe(eq(dispatch), any(UUID.class), eq("verify"), any()))
                .thenAnswer(invocation -> new RunnerObserveResult(invocation.getArgument(1),
                        Map.of("title", "验证页"), "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"));

        loop.run(task, execution.getId(), dispatch);

        // 模型第二次决策必须看到重观察后的界面，否则会照着「弹窗还开着」的旧快照再点一次确定
        verify(sessions).observe(eq(dispatch), any(UUID.class), eq("stale"), any());
        verify(decisions).decisionVariables(anyString(), anyString(), argThat(observation ->
                observation.contains("重观察后稳定快照")), anyString(), anyString());
    }

    @Test
    void fillPlaceholderGrantsCaseScopedCredentialsAndClearsAfterCase() throws Exception {
        UUID environmentId = UUID.randomUUID();
        Map<String, Object> input = input(UUID.randomUUID(), environmentId, List.of(caseNode(nodeId, "登录用例", "首页可见")));
        @SuppressWarnings("unchecked")
        Map<String, Object> frozen = (Map<String, Object>) input.get("frozen");
        frozen.put("environment", Map.of("id", environmentId.toString(),
                "entryUrls", List.of(Map.of("name", "Web端", "url", "https://example.test/login")),
                "dataState", "已初始化", "tips", "注意只读",
                "accounts", List.of(Map.of("alias", "admin", "role", "管理员")),
                "execParams", Map.of("readOnly", true)));
        task.setInput(input);
        when(caseCredentials.grant(any(), any(), anySet())).thenReturn(Map.of(
                "expiresAt", Instant.now().plusSeconds(300).toString(),
                "credentials", Map.of("admin", "secret")));
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.DECISION_SCENE),
                anyMap(), anyString(), isNull(), isNull(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("{\"action\":\"fill\",\"params\":{\"refHint\":\"placeholder=密码\",\"value\":\"{{admin}}\"}}"),
                        call("{\"stepDone\":true}"));
        when(sessions.executeAction(eq(dispatch), anyLong(), eq("fill"), anyMap(), any()))
                .thenReturn(new RunnerActionResult(1L, true, null, false, Map.of("title", "首页"), null));
        when(decisions.verdictVariables(anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> Map.of("caseContext", invocation.getArgument(0),
                        "evidence", invocation.getArgument(1), "hints", invocation.getArgument(2)));
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.VERDICT_SCENE),
                anyMap(), anyString(), isNull(), isNull(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("""
                        {"verdict":"pass","items":[{"expectation":"首页可见","met":true,
                        "evidence":{"observationSeq":1,"screenshotRef":"b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"}}]}
                        """));
        when(sessions.observe(eq(dispatch), any(UUID.class), eq("verify"), any()))
                .thenAnswer(invocation -> new RunnerObserveResult(invocation.getArgument(1),
                        Map.of("title", "首页"), "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"));

        loop.run(task, execution.getId(), dispatch);

        verify(sessions).grantCaseCredentials(eq(dispatch), eq(nodeId.toString()),
                any(), eq(Map.of("admin", "secret")));
        verify(sessions).grantCaseCredentials(eq(dispatch), eq(nodeId.toString()),
                any(), eq(Map.of()));
        verify(decisions, atLeastOnce()).decisionVariables(
                argThat(context -> context.contains("https://example.test/login")
                        && context.contains("已初始化") && context.contains("注意只读")
                        && context.contains("{{admin}}")),
                anyString(), anyString(), anyString(), any());
    }

    @Test
    void blockDecisionStopsCaseAndWritesBlockRecord() throws Exception {
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.DECISION_SCENE),
                anyMap(), anyString(), isNull(), isNull(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("""
                        {"block":true,"reason":"需要接口返回 500，UI 原语无法构造"}
                        """));
        when(writeback.appendBlocked(any(), any(), any(), anyString())).thenReturn(true);

        loop.run(task, execution.getId(), dispatch);

        verify(sessions, never()).executeAction(any(), anyLong(), anyString(), anyMap(), any());
        verify(traces).record(eq(execution.getId()), eq(Constants.AiTraceEventType.STATUS_CHANGE),
                contains("阻塞：model_blocked"), argThat(detail -> Integer.valueOf(1).equals(detail.get("caseSort"))));
        verify(writeback).appendBlocked(eq(task.getId()), eq(execution.getId()), eq(nodeId),
                contains("model_blocked"));
        verify(traces).record(eq(execution.getId()), eq(Constants.AiTraceEventType.AI_DECISION),
                contains("主动阻塞"), anyMap());

        // 阻塞原因必须作为判定轨迹行落库，执行轨迹卡片才显示「阻塞」而非「未判定」并能看到原因。
        ArgumentCaptor<UiActionLogRecorder.Command> logCaptor =
                ArgumentCaptor.forClass(UiActionLogRecorder.Command.class);
        verify(actionLogs, atLeastOnce()).append(logCaptor.capture());
        assertTrue(logCaptor.getAllValues().stream().anyMatch(command -> "verdict".equals(command.kind())
                        && "BLOCK".equals(command.params().get("verdict"))
                        && String.valueOf(command.params().get("reason")).contains("model_blocked")),
                "阻塞应写一条含 model_blocked 原因的 verdict 轨迹行");
    }

    @Test
    void evaluateTouchingBrowserStorageBlocksCaseWithoutDispatch() throws Exception {
        task.setInput(input(UUID.randomUUID(), UUID.randomUUID(),
                List.of(caseNode(nodeId, "登录用例", "提示已发送")),
                Map.of("readOnly", false, "allowEvaluate", true)));
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.DECISION_SCENE),
                anyMap(), anyString(), isNull(), isNull(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("""
                        {"action":"evaluate","params":{"source":"localStorage.clear()"}}
                        """));

        loop.run(task, execution.getId(), dispatch);

        verify(sessions, never()).executeAction(any(), anyLong(), anyString(), anyMap(), any());
        verify(traces).record(eq(execution.getId()), eq(Constants.AiTraceEventType.STATUS_CHANGE),
                contains("阻塞：evaluate_forbidden"), anyMap());
        verify(writeback).appendBlocked(eq(task.getId()), eq(execution.getId()), eq(nodeId),
                contains("evaluate_forbidden"));
    }

    @Test
    void caseSortRenumbersFromOneInsteadOfUsingSnapshotOrder() throws Exception {
        task.setInput(input(UUID.randomUUID(), UUID.randomUUID(), List.of(
                caseNode(UUID.randomUUID(), "第一条", "预期1", 5),
                caseNode(UUID.randomUUID(), "第二条", "预期2", 6))));
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.DECISION_SCENE),
                anyMap(), anyString(), any(), any(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("not json"));

        loop.run(task, execution.getId(), dispatch);

        verify(traces).record(eq(execution.getId()), eq(Constants.AiTraceEventType.STATUS_CHANGE),
                contains("用例 1 · 第一条"), argThat(detail -> Integer.valueOf(1).equals(detail.get("caseSort"))));
        verify(traces).record(eq(execution.getId()), eq(Constants.AiTraceEventType.STATUS_CHANGE),
                contains("用例 2 · 第二条"), argThat(detail -> Integer.valueOf(2).equals(detail.get("caseSort"))));
    }

    @Test
    void consecutiveBlocksDoNotAbortBatch() {        task.setInput(input(UUID.randomUUID(), UUID.randomUUID(), List.of(
                caseNode(UUID.randomUUID(), "A", "预期A"),
                caseNode(UUID.randomUUID(), "B", "预期B"),
                caseNode(UUID.randomUUID(), "C", "预期C"))));
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.DECISION_SCENE),
                anyMap(), anyString(), nullable(String.class), nullable(String.class), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("not json"));

        loop.run(task, execution.getId(), dispatch);

        // 连续阻塞只影响该用例，其余用例继续执行，批次随范围穷尽正常结束
        verify(lifecycle).succeed(eq(task.getId()), eq(execution.getId()), eq(List.of()),
                argThat(meta -> {
                    Object counts = meta.get("counts");
                    return counts instanceof Map<?, ?> map
                            && Integer.valueOf(3).equals(map.get(Constants.ExecutionResult.BLOCK));
                }), any(), eq(false));
        verify(lifecycle, never()).terminateWithAbortMeta(any(), any(), anyInt(), any(), any());
        verify(writeback, never()).appendVerifiedVerdict(any(), any(), any(), any(), any());
        verify(sessions).end(task.getId(), "done");
    }

    @Test
    void actionDispatchFailureRecordsUnknownCaseInAbortMeta() throws Exception {
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.DECISION_SCENE),
                anyMap(), anyString(), isNull(), isNull(), anyMap(), any(ExecutionControl.class)))
                .thenReturn(call("{\"action\":\"click\",\"params\":{\"ref\":\"e1\"}}"));
        when(sessions.executeAction(eq(dispatch), anyLong(), eq("click"), anyMap(), any()))
                .thenThrow(new IllegalStateException("runner lost"));

        loop.run(task, execution.getId(), dispatch);

        verify(lifecycle).terminateWithAbortMeta(eq(task.getId()), eq(execution.getId()),
                eq(ErrorCodeConstants.RUNNER_NOT_AVAILABLE.code()), contains("Runner 会话不可用"),
                argThat(meta -> {
                    if (!"runner_unavailable".equals(meta.get("reason"))) {
                        return false;
                    }
                    Object raw = meta.get("unknownCaseIds");
                    if (!(raw instanceof List<?> items) || items.size() != 1) {
                        return false;
                    }
                    Object first = items.get(0);
                    return first instanceof Map<?, ?> item
                            && nodeId.toString().equals(item.get("snapshotNodeId"))
                            && "action".equals(item.get("phase"));
                }));
        verify(sessions).end(task.getId(), "aborted");
    }

    @Test
    void modelCallFailureSurfacesRealReasonInTerminateMsg() throws Exception {
        // 模型调用失败（如流式中断 / DNS 解析失败）要暴露真实原因，不能退化为「UI 执行处理器异常」或异常类型名
        when(decisions.call(eq(task), eq(execution), eq(model), eq(UiStepDecisionClient.DECISION_SCENE),
                anyMap(), anyString(), isNull(), isNull(), anyMap(), any(ExecutionControl.class)))
                .thenThrow(ServiceExceptionUtil.get(ErrorCodeConstants.AI_MODEL_CALL_FAILED.code(),
                        "Stream failed: Connection reset"));

        loop.run(task, execution.getId(), dispatch);

        verify(lifecycle).terminateWithAbortMeta(eq(task.getId()), eq(execution.getId()),
                eq(ErrorCodeConstants.AI_MODEL_CALL_FAILED.code()),
                contains("Connection reset"),
                argThat(meta -> "model_call_failed".equals(meta.get("reason"))));
    }

    @Test
    void observationStateText_reportsDialogsAndToastsFromSemanticOnly() {
        Map<String, Object> closed = new LinkedHashMap<>();
        closed.put("title", "我的空间");
        closed.put("url", "http://localhost:5173/workspaces");
        closed.put("semantic", Map.of("dialogs", List.of(), "toasts", List.of()));

        // 页面上的「新建…」入口不是弹窗：状态摘要只看 semantic.dialogs
        assertEquals("界面状态：标题=我的空间；地址=http://localhost:5173/workspaces；打开弹窗=无；提示条=无",
                UiExecutionLoop.observationStateText(closed));

        Map<String, Object> open = new LinkedHashMap<>();
        open.put("title", "列表");
        open.put("semantic", Map.of("dialogs", List.of("新建 确定 取消"), "toasts", List.of("保存成功")));
        assertEquals("界面状态：标题=列表；地址=；打开弹窗=1 个；提示条=保存成功",
                UiExecutionLoop.observationStateText(open));

        assertEquals("界面状态：无观察", UiExecutionLoop.observationStateText(Map.of()));
        assertEquals("界面状态：无观察", UiExecutionLoop.observationStateText(null));
    }

    @Test
    void buildHints_flagsIdenticalSignatureRepeatEvenWithOtherActionsInBetween() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("ref", "e36");
        String signature = UiExecutionLoop.actionSignature("click", params);
        assertEquals("click {\"ref\":\"e36\"}", signature);
        assertEquals("click {}", UiExecutionLoop.actionSignature("click", null));

        // 同一参数原样失败两次即提示换定位，不再依赖「连续同名动作」这种可被 wait 打断的计数
        // 末步骤（index+1 == total）不注入步骤纪律提示，避免给模型「推进」的错觉
        assertEquals("", UiExecutionLoop.buildHints(1, 50, Map.of(), 0, 1));
        assertEquals("", UiExecutionLoop.buildHints(1, 50, Map.of(signature, 1), 0, 1));
        assertEquals("动作 " + signature + " 已原样失败 2 次：ref 只在生成它的那次观察内有效，请改用最新观察里的 ref 或可见文本重新定位。",
                UiExecutionLoop.buildHints(1, 50, Map.of(signature, 2), 0, 1));

        String both = UiExecutionLoop.buildHints(45, 50, Map.of(signature, 3), 0, 1);
        assertTrue(both.contains("已使用 80% 步级动作预算"));
        assertTrue(both.contains("已原样失败 3 次"));
    }

    @Test
    void buildHints_demandsStepDoneBeforeAdvancingWhenMoreStepsRemain() {
        // 首个动作之前不提醒：还没有任何证据说明本步骤目标已达成
        assertEquals("", UiExecutionLoop.buildHints(0, 50, Map.of(), 0, 2));

        String hint = UiExecutionLoop.buildHints(2, 50, Map.of(), 0, 2);
        assertTrue(hint.contains("当前仍是步骤 1/2"), hint);
        assertTrue(hint.contains("只有输出 {\"stepDone\":true} 才会进入步骤 2"), hint);

        // 末步骤没有「下一步」，只保留预算与换路提示
        assertFalse(UiExecutionLoop.buildHints(2, 50, Map.of(), 1, 2).contains("步骤纪律"));
    }

    /** 门面返回正文 + 原始请求 / 响应；单测只关心正文，原始数据用可读占位。 */
    private static UiStepDecisionClient.Call call(String content) {
        return new UiStepDecisionClient.Call(content, Map.of("promptScene", "test"),
                Map.of("content", content));
    }

    @Test
    void renderObservation_keepsCandidatesAndFoldsStructuralNoise() {
        List<Map<String, Object>> elements = new ArrayList<>();
        // 大量无文本结构包装排在前面：整段 JSON 按字符截断会把后面的弹窗控件切掉
        for (int index = 0; index < 400; index++) {
            elements.add(Map.of("ref", "e" + index, "depth", 1, "role", "div", "text", ""));
        }
        elements.add(Map.of("ref", "e800", "depth", 2, "role", "dialog", "text", "新建工作空间"));
        // 弹窗内部即使没有文本也保留：写操作高发区，宁可多几行也不漏控件
        elements.add(Map.of("ref", "e801", "depth", 3, "role", "div", "text", ""));
        elements.add(Map.of("ref", "e900", "depth", 2, "role", "input", "text", "",
                "placeholder", "请输入工作空间名称", "interactable", true));
        elements.add(Map.of("ref", "e901", "depth", 2, "role", "button", "text", "确定", "interactable", true));
        Map<String, Object> observation = new LinkedHashMap<>();
        observation.put("title", "我的空间");
        observation.put("url", "http://localhost:5173/workspaces");
        observation.put("frameId", "main");
        observation.put("truncated", false);
        observation.put("semantic", Map.of("dialogs", List.of("新建工作空间 确定 取消"), "toasts", List.of()));
        observation.put("elements", elements);

        String rendered = UiExecutionLoop.renderObservation(observation);

        assertTrue(rendered.contains("元素（共 404，列出 4，折叠 400 个无文本结构节点）"), rendered);
        assertTrue(rendered.contains("placeholder=\"请输入工作空间名称\""), rendered);
        assertTrue(rendered.contains("e901 | button | depth=2 | text=\"确定\""), rendered);
        assertTrue(rendered.contains("e801 | div | depth=3"), rendered);
        assertFalse(rendered.contains("e399"), "无文本结构节点应被折叠");
        assertTrue(rendered.length() < 2000, "观察文本需受预算约束：" + rendered.length());
        assertFalse(rendered.contains("evaluate 结果="));
        assertEquals("（无最新观察）", UiExecutionLoop.renderObservation(Map.of()));
    }

    private static Map<String, Object> input(UUID planId, UUID environmentId, List<Object> cases) {
        return input(planId, environmentId, cases, Map.of("readOnly", true));
    }

    private static Map<String, Object> input(UUID planId, UUID environmentId, List<Object> cases,
                                             Map<String, Object> execParams) {
        Map<String, Object> frozen = new LinkedHashMap<>();
        frozen.put("planId", planId.toString());
        frozen.put("environment", Map.of("execParams", execParams));
        frozen.put("cases", cases);
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("planId", planId.toString());
        input.put("scope", "all");
        input.put("snapshotRevision", "rev");
        input.put("environmentId", environmentId.toString());
        input.put("stepActionLimit", 50);
        input.put("frozen", frozen);
        return input;
    }

    private static Map<String, Object> caseNode(UUID id, String title, String expectation) {
        return caseNode(id, title, expectation, 0);
    }

    private static Map<String, Object> caseNode(UUID id, String title, String expectation, int sortOrder) {
        return Map.of("nodeId", id.toString(), "title", title, "sortOrder", sortOrder,
                "children", List.of(
                        Map.of("nodeId", UUID.randomUUID().toString(), "type", Constants.NodeType.STEP,
                                "title", "执行动作", "sortOrder", 0),
                        Map.of("nodeId", UUID.randomUUID().toString(), "type", Constants.NodeType.EXPECTED,
                                "title", expectation, "sortOrder", 1)));
    }
}
