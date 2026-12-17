package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiExecPrecheckRespDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlan;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import io.github.xiaomisum.robotest.repository.ai.AiModelConfigMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanModuleSnapshotMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanNodeSnapshotMapper;
import io.github.xiaomisum.robotest.service.ai.config.AiSettingsReader;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 只读预检编排（详设 3.7）：成员校验先于任何资源读取；不写库、不抢占 Runner。
 */
@Service
public class AiExecPrecheckServiceImpl implements AiExecPrecheckService {

    @Resource
    private ProjectAccessGuard projectAccessGuard;
    @Resource
    private AiSettingsReader settingsReader;
    @Resource
    private TestPlanMapper planMapper;
    @Resource
    private TestPlanNodeSnapshotMapper nodeSnapshotMapper;
    @Resource
    private TestPlanModuleSnapshotMapper moduleSnapshotMapper;
    @Resource
    private FtEnvironmentMapper environmentMapper;
    @Resource
    private AiModelConfigMapper modelMapper;
    @Resource
    private AiTaskMapper taskMapper;
    @Resource
    private RunnerInstanceService runnerInstanceService;
    @Resource
    private PlanSnapshotRevisionCalculator revisionCalculator;

    @Override
    public AiExecPrecheckRespDTO precheck(UUID projectId, UUID workspaceId, UUID planId, UUID userId) {
        projectAccessGuard.requireProjectMember(projectId, workspaceId, userId);
        AiExecPrecheckRespDTO resp = new AiExecPrecheckRespDTO();
        resp.setRunnable(true);
        resp.setScopes(List.of("all", "selected"));
        resp.setCorrectableActions(new ArrayList<>());

        if (!settingsReader.settings().enabled()) {
            return block(resp, "ai_disabled", "hard", List.of());
        }
        AiExecPrecheckRespDTO.Progress progress = new AiExecPrecheckRespDTO.Progress();
        resp.setProgress(progress);
        TestPlan plan = planMapper.selectById(planId);
        // 已完成计划允许再次发起（发起即回退执行中）；已关闭 / 已阻塞仍为 plan_not_allowed
        if (plan == null || !projectId.equals(plan.getProjectId())
                || (!Constants.Status.NEW.equals(plan.getStatus())
                && !Constants.Status.IN_PROGRESS.equals(plan.getStatus())
                && !Constants.Status.COMPLETED.equals(plan.getStatus()))) {
            return block(resp, "plan_not_allowed", "hard", List.of());
        }
        resp.setSnapshotRevision(revisionCalculator.calculate(
                nodeSnapshotMapper.listRevisionNodesByPlanId(planId),
                moduleSnapshotMapper.listRevisionModulesByPlanId(planId)));

        AiTask running = taskMapper.findRunningUiByPlanId(projectId, planId);
        progress.setRunningTaskId(running == null ? null : running.getId());
        if (running != null) {
            return block(resp, "duplicate_running", "hard", List.of());
        }

        resp.setRunner(runnerInstanceService.precheck(userId));
        // 字段装载先于可修正阻断判定：no_runner / runner_busy / environment_required 下表单仍可编辑，
        // 先把环境、模型、用例与参数回填，阻断只体现在提示行与 [开始执行] 禁用（交互 07 §2.3）
        List<FtEnvironment> environments = environmentMapper.listByProject(projectId);
        resp.setEnvironments(environments.stream().map(this::environmentOption).toList());
        FtEnvironment bound = boundEnvironment(plan, environments);
        if (bound != null) {
            resp.setBoundEnvironmentId(bound.getId());
            resp.setBoundEnvironmentName(bound.getName());
        }

        UUID defaultModelId = settingsReader.settings().defaultModelId();
        List<AiModelConfig> enabledModels = modelMapper.selectList(new LambdaQueryWrapperX<AiModelConfig>()
                .eq(AiModelConfig::getEnabled, Boolean.TRUE)
                .orderByAsc(AiModelConfig::getPriority));
        resp.setModels(enabledModels.stream()
                .map(model -> modelOption(model, defaultModelId))
                .toList());
        List<TestPlanNodeSnapshot> cases = nodeSnapshotMapper.listCaseSnapshotsByPlanId(planId);
        resp.setTotalAssociated(cases.size());
        Set<UUID> unknownCaseIds = unknownCaseIds(taskMapper.findLatestAbortedUiByPlanId(projectId, planId));
        List<AiExecPrecheckRespDTO.CaseItem> items = cases.stream()
                .map(node -> caseItem(node, unknownCaseIds))
                .toList();
        resp.setCases(items);
        resp.setCandidateCount((int) items.stream()
                .filter(item -> !item.isActionOutcomeUnknown()
                        && (isUntested(item.getLastResult()) || "block".equals(item.getLastResult())))
                .count());
        int caseCount = cases.size();
        AiExecPrecheckRespDTO.Params params = new AiExecPrecheckRespDTO.Params();
        params.setStepActionLimit(UiExecutionInput.STEP_ACTION_MAX / 4);
        params.setStepActionLimitMax(UiExecutionInput.STEP_ACTION_MAX);
        params.setBatchActionLimit(UiExecutionInput.batchActionLimitFor(caseCount));
        params.setBatchActionLimitMax(UiExecutionInput.batchActionLimitFor(caseCount));
        params.setBatchTokenLimit(UiExecutionInput.batchTokenLimitFor(caseCount));
        params.setBatchTokenLimitMax(UiExecutionInput.batchTokenLimitFor(caseCount));
        params.setBatchCostLimit(UiExecutionInput.batchCostLimitFor(caseCount));
        params.setBatchCostLimitMax(UiExecutionInput.batchCostLimitFor(caseCount));
        params.setBudgetFormula(budgetFormula(caseCount));
        resp.setParams(params);

        // 阻断优先级仍按详设 3.7：执行端 → 有效环境 → 计划用例，仅把装载与判定解耦
        if (!resp.getRunner().isAvailable()) {
            String reason = resp.getRunner().isBusy() ? "runner_busy" : "no_runner";
            String action = resp.getRunner().isBusy() ? "wait_runner" : "start_runner";
            return block(resp, reason, "correctable", List.of(action));
        }
        if (bound == null) {
            return block(resp, "environment_required", "correctable", List.of("bind_environment"));
        }
        if (cases.isEmpty()) {
            return block(resp, "no_plan_cases", "hard", List.of());
        }
        return resp;
    }

    private static AiExecPrecheckRespDTO.BudgetFormula budgetFormula(int caseCount) {
        AiExecPrecheckRespDTO.BudgetFormula formula = new AiExecPrecheckRespDTO.BudgetFormula();
        formula.setCaseCount(caseCount);
        formula.setActionBase(UiExecutionInput.BATCH_ACTION_MIN);
        formula.setActionPerCase(UiExecutionInput.BATCH_ACTION_PER_CASE);
        formula.setActionAbsoluteMax(UiExecutionInput.BATCH_ACTION_MAX);
        formula.setTokenBase(UiExecutionInput.TOKEN_MIN);
        formula.setTokenPerCase(UiExecutionInput.TOKEN_PER_CASE);
        formula.setTokenAbsoluteMax(UiExecutionInput.TOKEN_MAX);
        formula.setCostBase(UiExecutionInput.COST_MIN);
        formula.setCostPerCase(UiExecutionInput.COST_PER_CASE);
        formula.setCostAbsoluteMax(UiExecutionInput.COST_MAX);
        return formula;
    }

    private AiExecPrecheckRespDTO block(AiExecPrecheckRespDTO resp, String reason, String type,
                                        Collection<String> actions) {
        resp.setRunnable(false);
        resp.setBlockReason(reason);
        resp.setBlockType(type);
        resp.setCorrectableActions(new ArrayList<>(actions));
        return resp;
    }

    private AiExecPrecheckRespDTO.ModelOption modelOption(AiModelConfig model, UUID defaultModelId) {
        AiExecPrecheckRespDTO.ModelOption option = new AiExecPrecheckRespDTO.ModelOption();
        option.setId(model.getId());
        option.setName(model.getName());
        option.setIsDefault(model.getId().equals(defaultModelId));
        option.setImageInput(model.getCapabilities() != null
                && model.getCapabilities().contains(AiSettingsReader.CAPABILITY_VISION));
        return option;
    }

    private AiExecPrecheckRespDTO.EnvironmentOption environmentOption(FtEnvironment environment) {
        AiExecPrecheckRespDTO.EnvironmentOption option = new AiExecPrecheckRespDTO.EnvironmentOption();
        option.setId(environment.getId());
        option.setName(environment.getName());
        option.setIsDefault(Boolean.TRUE.equals(environment.getIsDefault()));
        return option;
    }

    private FtEnvironment boundEnvironment(TestPlan plan, List<FtEnvironment> environments) {
        for (FtEnvironment environment : environments) {
            if (environment.getId().equals(plan.getEnvironmentId())) {
                return environment;
            }
        }
        return environments.stream()
                .filter(environment -> Boolean.TRUE.equals(environment.getIsDefault()))
                .findFirst().orElse(null);
    }

    private AiExecPrecheckRespDTO.CaseItem caseItem(TestPlanNodeSnapshot node, Set<UUID> unknownCaseIds) {
        AiExecPrecheckRespDTO.CaseItem item = new AiExecPrecheckRespDTO.CaseItem();
        item.setId(node.getId());
        item.setTitle(node.getTitle());
        item.setPriority(node.getPriority());
        item.setDocumentId(node.getDocumentSnapshotId());
        item.setLastResult(node.getLastResult() == null || node.getLastResult().isBlank()
                ? "untested" : node.getLastResult());
        item.setActionOutcomeUnknown(unknownCaseIds.contains(node.getId()));
        return item;
    }

    private boolean isUntested(String lastResult) {
        return "untested".equals(lastResult);
    }

    /** unknownCaseIds 仅来自最近一次已终止批次的 abort_meta，不猜测执行中状态。 */
    @SuppressWarnings("unchecked")
    private Set<UUID> unknownCaseIds(AiTask aborted) {
        if (aborted == null || aborted.getAbortMeta() == null) {
            return Set.of();
        }
        Object raw = aborted.getAbortMeta().get("unknownCaseIds");
        if (!(raw instanceof List<?> rows)) {
            return Set.of();
        }
        Set<UUID> ids = new LinkedHashSet<>();
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> item)) {
                continue;
            }
            Object id = item.get("snapshotNodeId");
            if (id == null) {
                continue;
            }
            try {
                ids.add(UUID.fromString(String.valueOf(id)));
            } catch (IllegalArgumentException ignored) {
                // 非法历史条目不阻断预检，且不得据此把用例标记为结果未知
            }
        }
        return ids;
    }
}
