package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiExecPrecheckRespDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlan;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import io.github.xiaomisum.robotest.repository.ai.AiModelConfigMapper;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanModuleSnapshotMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanNodeSnapshotMapper;
import io.github.xiaomisum.robotest.service.ai.config.AiSettingsReader;
import io.github.xiaomisum.robotest.service.runner.RunnerOrchestrationService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * 只读预检编排（详设 3.7）：成员校验先于任何资源读取；不写库、不抢占编排资源。
 * <p>编排可用性与并发容量以服务端编排器快照提示；同计划进行中批次不构成阻断。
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
    private RunnerOrchestrationService runnerOrchestrationService;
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

        resp.setRunner(runnerOrchestrationService.precheckSnapshot());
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
        List<AiExecPrecheckRespDTO.CaseItem> items = cases.stream()
                .map(this::caseItem)
                .toList();
        resp.setCases(items);
        AiExecPrecheckRespDTO.Params params = new AiExecPrecheckRespDTO.Params();
        params.setStepActionLimit(UiExecutionInput.STEP_ACTION_MAX / 4);
        params.setStepActionLimitMax(UiExecutionInput.STEP_ACTION_MAX);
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

    private AiExecPrecheckRespDTO.CaseItem caseItem(TestPlanNodeSnapshot node) {
        AiExecPrecheckRespDTO.CaseItem item = new AiExecPrecheckRespDTO.CaseItem();
        item.setId(node.getId());
        item.setTitle(node.getTitle());
        item.setPriority(node.getPriority());
        item.setDocumentId(node.getDocumentSnapshotId());
        item.setLastResult(node.getLastResult() == null || node.getLastResult().isBlank()
                ? "untested" : node.getLastResult());
        return item;
    }
}
