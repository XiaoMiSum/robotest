package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiExecPrecheckRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerPrecheckSnapshotDTO;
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
import java.util.Map;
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

/** 预检只读分级、成员优先与未知用例派生（详设 3.7）。 */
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
    @Mock private AiTaskMapper taskMapper;
    @Mock private RunnerInstanceService runnerInstanceService;
    @Mock private UiExecutionAvailability uiExecutionAvailability;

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
        ReflectionTestUtils.setField(service, "taskMapper", taskMapper);
        ReflectionTestUtils.setField(service, "runnerInstanceService", runnerInstanceService);
        ReflectionTestUtils.setField(service, "revisionCalculator", revisionCalculator);
        ReflectionTestUtils.setField(service, "uiExecutionAvailability", uiExecutionAvailability);
        // 下游分支单测默认放行能力判定；能力本身由独立用例与 UiExecutionAvailabilityTest 验证
        org.mockito.Mockito.lenient().when(uiExecutionAvailability.available()).thenReturn(true);
    }

    @Test
    void nonMemberShortCircuits_beforeAnyResourceRead() {
        ServiceException denied = ServiceExceptionUtil.get(ErrorCodeConstants.NO_PERMISSION);
        doThrow(denied).when(projectAccessGuard)
                .requireProjectMember(PROJECT_ID, WORKSPACE_ID, USER_ID);

        ServiceException thrown = assertThrows(ServiceException.class,
                () -> service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID));

        assertEquals(ErrorCodeConstants.NO_PERMISSION.code(), thrown.getCode());
        verifyNoInteractions(planMapper, nodeSnapshotMapper, runnerInstanceService, taskMapper,
                uiExecutionAvailability);
    }

    @Test
    void masterSwitchOff_blocksAsAiDisabled_beforeCapabilityCheck() {
        when(settingsReader.settings()).thenReturn(
                new AiSettingsReader.AiSettings(false, MODEL_ID, 600, 2));

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertFalse(resp.isRunnable());
        assertEquals("ai_disabled", resp.getBlockReason());
        assertEquals("hard", resp.getBlockType());
        verifyNoInteractions(planMapper, runnerInstanceService, uiExecutionAvailability);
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
        verifyNoInteractions(runnerInstanceService, uiExecutionAvailability);
    }

    @Test
    void uiExecutionUnavailable_isHardBlock_beforeRunnerAndDuplicateCheck() {
        when(settingsReader.settings()).thenReturn(
                new AiSettingsReader.AiSettings(true, MODEL_ID, 600, 2));
        TestPlan plan = new TestPlan();
        plan.setId(PLAN_ID);
        plan.setProjectId(PROJECT_ID);
        plan.setStatus(Constants.Status.IN_PROGRESS);
        when(planMapper.selectById(PLAN_ID)).thenReturn(plan);
        when(uiExecutionAvailability.available()).thenReturn(false);

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertFalse(resp.isRunnable());
        assertEquals("ui_execution_unavailable", resp.getBlockReason());
        assertEquals("hard", resp.getBlockType());
        assertTrue(resp.getCorrectableActions().isEmpty());
        verifyNoInteractions(runnerInstanceService, taskMapper, environmentMapper, modelMapper,
                nodeSnapshotMapper, moduleSnapshotMapper);
    }

    @Test
    void completedPlan_passesPlanStatusGate_forRelaunch() {
        when(settingsReader.settings()).thenReturn(
                new AiSettingsReader.AiSettings(true, MODEL_ID, 600, 2));
        TestPlan plan = new TestPlan();
        plan.setId(PLAN_ID);
        plan.setProjectId(PROJECT_ID);
        plan.setStatus(Constants.Status.COMPLETED);
        when(planMapper.selectById(PLAN_ID)).thenReturn(plan);
        RunnerPrecheckSnapshotDTO runner = new RunnerPrecheckSnapshotDTO();
        runner.setAvailable(false);
        runner.setBusy(false);
        when(runnerInstanceService.precheck(USER_ID)).thenReturn(runner);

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
        verifyNoInteractions(runnerInstanceService);
    }

    @Test
    void duplicateRunning_isHardBlock_withoutRunnerOrEnvironmentLookup() {
        stubMemberAndPlan();
        AiTask running = new AiTask();
        running.setId(UUID.randomUUID());
        when(taskMapper.findRunningUiByPlanId(PROJECT_ID, PLAN_ID)).thenReturn(running);

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertFalse(resp.isRunnable());
        assertEquals("duplicate_running", resp.getBlockReason());
        assertEquals("hard", resp.getBlockType());
        assertEquals(running.getId(), resp.getProgress().getRunningTaskId());
        assertNotNullRevision(resp);
        verifyNoInteractions(runnerInstanceService, environmentMapper);
    }

    @Test
    void noRunner_isCorrectable_andRunnerSnapshotIsForwarded() {
        stubMemberAndPlan();
        when(taskMapper.findRunningUiByPlanId(PROJECT_ID, PLAN_ID)).thenReturn(null);
        RunnerPrecheckSnapshotDTO runner = new RunnerPrecheckSnapshotDTO();
        runner.setAvailable(false);
        runner.setBusy(false);
        when(runnerInstanceService.precheck(USER_ID)).thenReturn(runner);

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertFalse(resp.isRunnable());
        assertEquals("no_runner", resp.getBlockReason());
        assertEquals("correctable", resp.getBlockType());
        assertTrue(resp.getCorrectableActions().contains("start_runner"));
        assertSame(runner, resp.getRunner());
    }

    @Test
    void actionOutcomeUnknown_comesFromAbortMeta_andDefaultCandidatesExcludeIt() {
        stubMemberAndPlan();
        when(taskMapper.findRunningUiByPlanId(PROJECT_ID, PLAN_ID)).thenReturn(null);
        RunnerPrecheckSnapshotDTO runner = new RunnerPrecheckSnapshotDTO();
        runner.setAvailable(true);
        when(runnerInstanceService.precheck(USER_ID)).thenReturn(runner);
        FtEnvironment env = new FtEnvironment();
        env.setId(ENV_ID);
        env.setName("staging");
        env.setIsDefault(true);
        when(environmentMapper.listByProject(PROJECT_ID)).thenReturn(List.of(env));
        when(modelMapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of(visionModel()));

        UUID unknownId = UUID.randomUUID();
        UUID blockedId = UUID.randomUUID();
        TestPlanNodeSnapshot unknown = caseNode(unknownId, "block", 1);
        TestPlanNodeSnapshot blocked = caseNode(blockedId, "block", 2);
        when(nodeSnapshotMapper.listCaseSnapshotsByPlanId(PLAN_ID)).thenReturn(List.of(unknown, blocked));
        AiTask aborted = new AiTask();
        aborted.setAbortMeta(Map.of("unknownCaseIds",
                List.of(Map.of("snapshotNodeId", unknownId.toString()))));
        when(taskMapper.findLatestAbortedUiByPlanId(PROJECT_ID, PLAN_ID)).thenReturn(aborted);

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertTrue(resp.isRunnable());
        assertEquals(2, resp.getTotalAssociated());
        assertEquals(1, resp.getCandidateCount());
        assertTrue(resp.getCases().get(0).isActionOutcomeUnknown());
        assertFalse(resp.getCases().get(1).isActionOutcomeUnknown());
        assertEquals("staging", resp.getBoundEnvironmentName());
    }

    @Test
    void textOnlyModel_doesNotBlockPrecheck() {
        stubMemberAndPlan();
        RunnerPrecheckSnapshotDTO runner = new RunnerPrecheckSnapshotDTO();
        runner.setAvailable(true);
        when(runnerInstanceService.precheck(USER_ID)).thenReturn(runner);
        FtEnvironment env = new FtEnvironment();
        env.setId(ENV_ID);
        env.setName("staging");
        env.setIsDefault(true);
        when(environmentMapper.listByProject(PROJECT_ID)).thenReturn(List.of(env));
        when(modelMapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of(textModel()));
        when(nodeSnapshotMapper.listCaseSnapshotsByPlanId(PLAN_ID))
                .thenReturn(List.of(caseNode(UUID.randomUUID(), "untested", 1)));

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertTrue(resp.isRunnable());
        assertEquals(1, resp.getModels().size());
        assertFalse(resp.getModels().get(0).isImageInput());
        assertEquals(MODEL_ID, resp.getModels().get(0).getId());
        assertNull(resp.getBlockReason());
    }

    @Test
    void noCandidate_keepsBudgetParams_andCasesForManualSelection() {
        stubMemberAndPlan();
        when(taskMapper.findRunningUiByPlanId(PROJECT_ID, PLAN_ID)).thenReturn(null);
        RunnerPrecheckSnapshotDTO runner = new RunnerPrecheckSnapshotDTO();
        runner.setAvailable(true);
        when(runnerInstanceService.precheck(USER_ID)).thenReturn(runner);
        FtEnvironment env = new FtEnvironment();
        env.setId(ENV_ID);
        env.setName("staging");
        env.setIsDefault(true);
        when(environmentMapper.listByProject(PROJECT_ID)).thenReturn(List.of(env));
        when(modelMapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of(textModel()));
        when(nodeSnapshotMapper.listCaseSnapshotsByPlanId(PLAN_ID))
                .thenReturn(List.of(caseNode(UUID.randomUUID(), "pass", 1)));

        AiExecPrecheckRespDTO resp = service.precheck(PROJECT_ID, WORKSPACE_ID, PLAN_ID, USER_ID);

        assertFalse(resp.isRunnable());
        assertEquals("no_candidate", resp.getBlockReason());
        assertEquals("correctable", resp.getBlockType());
        // 已执行用例默认候选为零仍允许手选重跑：用例与预算参数随预检返回，前端手选即可发起
        assertEquals(1, resp.getCases().size());
        assertEquals(0, resp.getCandidateCount());
        assertNotNull(resp.getParams());
        assertEquals(UiExecutionInput.STEP_ACTION_MAX / 4, resp.getParams().getStepActionLimit());
    }

    private void stubMemberAndPlan() {
        when(settingsReader.settings()).thenReturn(
                new AiSettingsReader.AiSettings(true, MODEL_ID, 600, 2));
        TestPlan plan = new TestPlan();
        plan.setId(PLAN_ID);
        plan.setProjectId(PROJECT_ID);
        plan.setStatus(Constants.Status.IN_PROGRESS);
        when(planMapper.selectById(PLAN_ID)).thenReturn(plan);
        when(nodeSnapshotMapper.listRevisionNodesByPlanId(PLAN_ID)).thenReturn(List.of());
        when(moduleSnapshotMapper.listRevisionModulesByPlanId(PLAN_ID)).thenReturn(List.of());
    }

    private void assertNotNullRevision(AiExecPrecheckRespDTO resp) {
        assertTrue(resp.getSnapshotRevision() != null && resp.getSnapshotRevision().startsWith("s-"));
    }

    private static AiModelConfig visionModel() {
        AiModelConfig model = new AiModelConfig();
        model.setId(MODEL_ID);
        model.setName("vision-model");
        model.setCapabilities(List.of(AiSettingsReader.CAPABILITY_VISION));
        return model;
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
