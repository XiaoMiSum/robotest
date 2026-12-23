package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiExecPrecheckRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerPrecheckSnapshotDTO;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 预检只读分级、成员优先与编排可用性提示（详设 3.7）。 */
@ExtendWith(MockitoExtension.class)
class AiExecPrecheckServiceImplTest {

    private static final UUID PROJECT_ID = UUID.randomUUID();
    private static final UUID WORKSPACE_ID = UUID.randomUUID();
    private static final UUID PLAN_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID MODEL_ID = UUID.randomUUID();
    private static final UUID ENV_ID = UUID.randomUUID();

    @Mock private ProjectAccessGuard projectAccessGuard;
    @Mock private AiSettingsReader settingsReader;
    @Mock private TestPlanMapper planMapper;
    @Mock private TestPlanNodeSnapshotMapper nodeSnapshotMapper;
    @Mock private TestPlanModuleSnapshotMapper moduleSnapshotMapper;
    @Mock private FtEnvironmentMapper environmentMapper;
    @Mock private AiModelConfigMapper modelMapper;
    @Mock private RunnerOrchestrationService runnerOrchestrationService;

    private AiExecPrecheckServiceImpl service;
    private final PlanSnapshotRevisionCalculator revisionCalculator = new PlanSnapshotRevisionCalculator();

    @BeforeEach
    void setUp() {
        service = new AiExecPrecheckServiceImpl();
        ReflectionTestUtils.setField(service, "projectAccessGuard", projectAccessGuard);
        ReflectionTestUtils.setField(service, "settingsReader", settingsReader);
        ReflectionTestUtils.setField(service, "planMapper", planMapper);
        ReflectionTestUtils.setField(service, "nodeSnapshotMapper", nodeSnapshotMapper);
        ReflectionTestUtils.setField(service, "moduleSnapshotMapper", moduleSnapshotMapper);
        ReflectionTestUtils.setField(service, "environmentMapper", environmentMapper);
        ReflectionTestUtils.setField(service, "modelMapper", modelMapper);
        ReflectionTestUtils.setField(service, "runnerOrchestrationService", runnerOrchestrationService);
        ReflectionTestUtils.setField(service, "revisionCalculator", revisionCalculator);
    }

    @Test
    void nonMemberShortCircuits_beforeAnyResourceRead() {
        ServiceException denied = ServiceExceptionUtil.get(ErrorCodeConstants.NO_PERMISSION);
        doThrow(denied).when(projectAccessGuard)
                .requireProjectMember(PROJECT_ID, WORKSPACE_ID, USER_ID);

        ServiceException thrown = assertThrows(ServiceException.class,
                () -> service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID));

        assertEquals(ErrorCodeConstants.NO_PERMISSION.code(), thrown.getCode());
        verifyNoInteractions(planMapper, nodeSnapshotMapper, runnerOrchestrationService);
    }

    @Test
    void masterSwitchOff_blocksAsAiDisabled_beforeCapabilityCheck() {
        when(settingsReader.settings()).thenReturn(
                new AiSettingsReader.AiSettings(false, MODEL_ID, 600, 2));

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertFalse(resp.isRunnable());
        assertEquals("ai_disabled", resp.getBlockReason());
        assertEquals("hard", resp.getBlockType());
        verifyNoInteractions(planMapper, runnerOrchestrationService);
    }

    @Test
    void planNotAllowed_precedesCapabilityCheck() {
        when(settingsReader.settings()).thenReturn(
                new AiSettingsReader.AiSettings(true, MODEL_ID, 600, 2));
        when(planMapper.selectById(PLAN_ID)).thenReturn(null);

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertFalse(resp.isRunnable());
        assertEquals("plan_not_allowed", resp.getBlockReason());
        assertEquals("hard", resp.getBlockType());
        verifyNoInteractions(runnerOrchestrationService);
    }

    @Test
    void completedPlan_passesPlanStatusGate_forRelaunch() {
        stubSettingsAndPlan(Constants.Status.COMPLETED);
        stubRunner(runnerSnapshot(false, false));
        stubSelectableFields(1);

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        // 已完成计划通过状态门，阻断落到执行端可用性而非 plan_not_allowed
        assertEquals("no_runner", resp.getBlockReason());
    }

    @Test
    void closedPlan_isHardPlanNotAllowed() {
        when(settingsReader.settings()).thenReturn(
                new AiSettingsReader.AiSettings(true, MODEL_ID, 600, 2));
        TestPlan plan = new TestPlan();
        plan.setId(PLAN_ID);
        plan.setProjectId(PROJECT_ID);
        plan.setStatus(Constants.Status.CLOSED);
        when(planMapper.selectById(PLAN_ID)).thenReturn(plan);

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertFalse(resp.isRunnable());
        assertEquals("plan_not_allowed", resp.getBlockReason());
        assertEquals("hard", resp.getBlockType());
    }

    @Test
    void noRunner_isCorrectable_andStillReturnsSelectableFields() {
        stubSettingsAndPlan(Constants.Status.IN_PROGRESS);
        RunnerPrecheckSnapshotDTO runner = runnerSnapshot(false, false);
        stubRunner(runner);
        stubSelectableFields(1);

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertFalse(resp.isRunnable());
        assertEquals("no_runner", resp.getBlockReason());
        assertEquals("correctable", resp.getBlockType());
        assertTrue(resp.getCorrectableActions().contains("start_runner"));
        assertSame(runner, resp.getRunner());
        // 可修正阻断下弹窗仍可编辑，模型 / 环境 / 用例 / 参数必须回填（交互 07 §2.3）
        assertEquals(1, resp.getModels().size());
        assertEquals(1, resp.getEnvironments().size());
        assertTrue(resp.getEnvironments().get(0).getIsDefault());
        assertEquals(1, resp.getTotalAssociated());
        assertEquals(1, resp.getCases().size());
        assertNotNull(resp.getParams());
    }

    @Test
    void runnerBusy_isCorrectable_withWaitRunnerHint() {
        stubSettingsAndPlan(Constants.Status.IN_PROGRESS);
        stubRunner(runnerSnapshot(false, true));
        stubSelectableFields(1);

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertFalse(resp.isRunnable());
        assertEquals("runner_busy", resp.getBlockReason());
        assertEquals("correctable", resp.getBlockType());
        assertTrue(resp.getCorrectableActions().contains("wait_runner"));
    }

    @Test
    void noEnvironment_isCorrectable_andStillReturnsModelsAndCases() {
        stubSettingsAndPlan(Constants.Status.IN_PROGRESS);
        stubRunner(runnerSnapshot(true, false));
        when(environmentMapper.listByProject(PROJECT_ID)).thenReturn(List.of());
        when(modelMapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of(textModel()));
        when(nodeSnapshotMapper.listCaseSnapshotsByPlanId(PLAN_ID))
                .thenReturn(List.of(caseNode(UUID.randomUUID(), "untested", 1)));

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertEquals("environment_required", resp.getBlockReason());
        assertEquals("correctable", resp.getBlockType());
        assertEquals(1, resp.getModels().size());
        assertEquals(1, resp.getTotalAssociated());
    }

    @Test
    void noPlanCases_isHardBlock_afterFieldsLoaded() {
        stubSettingsAndPlan(Constants.Status.IN_PROGRESS);
        stubRunner(runnerSnapshot(true, false));
        when(environmentMapper.listByProject(PROJECT_ID)).thenReturn(List.of(defaultEnv()));
        when(modelMapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of(textModel()));
        when(nodeSnapshotMapper.listCaseSnapshotsByPlanId(PLAN_ID)).thenReturn(List.of());

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertFalse(resp.isRunnable());
        assertEquals("no_plan_cases", resp.getBlockReason());
        assertEquals("hard", resp.getBlockType());
    }

    @Test
    void textOnlyModel_doesNotBlockPrecheck() {
        stubSettingsAndPlan(Constants.Status.IN_PROGRESS);
        stubRunner(runnerSnapshot(true, false));
        stubSelectableFields(1);

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertTrue(resp.isRunnable());
        assertEquals(1, resp.getModels().size());
        assertFalse(resp.getModels().get(0).isImageInput());
        assertEquals(MODEL_ID, resp.getModels().get(0).getId());
        // 默认模型标记按契约字段 isDefault 回传（原始 boolean 会被序列化成 default）
        assertTrue(resp.getModels().get(0).getIsDefault());
        assertNull(resp.getBlockReason());
    }

    @Test
    void allCasesReturnedRegardlessOfLastResult() {
        stubSettingsAndPlan(Constants.Status.IN_PROGRESS);
        stubRunner(runnerSnapshot(true, false));
        when(environmentMapper.listByProject(PROJECT_ID)).thenReturn(List.of(defaultEnv()));
        when(modelMapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of(textModel()));
        when(nodeSnapshotMapper.listCaseSnapshotsByPlanId(PLAN_ID)).thenReturn(List.of(
                caseNode(UUID.randomUUID(), "pass", 1),
                caseNode(UUID.randomUUID(), "block", 2)));

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        // scope=all 默认下发全部关联用例，不按结果状态过滤（详设 09 §3.7）
        assertTrue(resp.isRunnable());
        assertNull(resp.getBlockReason());
        assertEquals(2, resp.getTotalAssociated());
        assertEquals(2, resp.getCases().size());
        assertNotNull(resp.getParams());
        assertEquals(UiExecutionInput.STEP_ACTION_MAX / 4, resp.getParams().getStepActionLimit());
        assertEquals(UiExecutionInput.STEP_ACTION_MAX, resp.getParams().getStepActionLimitMax());
    }

    private void stubSettingsAndPlan(String status) {
        when(settingsReader.settings()).thenReturn(
                new AiSettingsReader.AiSettings(true, MODEL_ID, 600, 2));
        TestPlan plan = new TestPlan();
        plan.setId(PLAN_ID);
        plan.setProjectId(PROJECT_ID);
        plan.setStatus(status);
        when(planMapper.selectById(PLAN_ID)).thenReturn(plan);
        when(nodeSnapshotMapper.listRevisionNodesByPlanId(PLAN_ID)).thenReturn(List.of());
        when(moduleSnapshotMapper.listRevisionModulesByPlanId(PLAN_ID)).thenReturn(List.of());
    }

    private void stubRunner(RunnerPrecheckSnapshotDTO runner) {
        when(runnerOrchestrationService.precheckSnapshot()).thenReturn(runner);
    }

    private void stubSelectableFields(int caseCount) {
        when(environmentMapper.listByProject(PROJECT_ID)).thenReturn(List.of(defaultEnv()));
        when(modelMapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of(textModel()));
        List<TestPlanNodeSnapshot> cases = new java.util.ArrayList<>();
        for (int i = 1; i <= caseCount; i++) {
            cases.add(caseNode(UUID.randomUUID(), "untested", i));
        }
        when(nodeSnapshotMapper.listCaseSnapshotsByPlanId(PLAN_ID)).thenReturn(cases);
    }

    private static RunnerPrecheckSnapshotDTO runnerSnapshot(boolean available, boolean busy) {
        RunnerPrecheckSnapshotDTO dto = new RunnerPrecheckSnapshotDTO();
        dto.setAvailable(available);
        dto.setBusy(busy);
        dto.setOrchestrator("docker");
        dto.setRunning(0);
        dto.setMaxConcurrent(4);
        return dto;
    }

    private static FtEnvironment defaultEnv() {
        FtEnvironment env = new FtEnvironment();
        env.setId(ENV_ID);
        env.setName("staging");
        env.setIsDefault(true);
        return env;
    }

    private static AiModelConfig textModel() {
        AiModelConfig model = new AiModelConfig();
        model.setId(MODEL_ID);
        model.setName("text-model");
        model.setCapabilities(List.of("chat"));
        return model;
    }

    private static TestPlanNodeSnapshot caseNode(UUID id, String lastResult, int sortOrder) {
        TestPlanNodeSnapshot node = new TestPlanNodeSnapshot();
        node.setId(id);
        node.setPlanId(PLAN_ID);
        node.setType(Constants.NodeType.CASE);
        node.setTitle("case-" + sortOrder);
        node.setSortOrder(sortOrder);
        node.setIsAssociated(true);
        node.setLastResult(lastResult);
        return node;
    }
}
