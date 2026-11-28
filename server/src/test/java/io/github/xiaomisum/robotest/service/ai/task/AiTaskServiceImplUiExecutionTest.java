package io.github.xiaomisum.robotest.service.ai.task;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiTaskSubmitReqDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskAdoption;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlan;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskAdoptionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskExecutionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskProposalMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskTraceEventMapper;
import io.github.xiaomisum.robotest.service.ai.config.AiSettingsReader;
import io.github.xiaomisum.robotest.service.ai.task.core.BudgetGuard;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.ai.task.core.TaskExecutionDispatcher;
import io.github.xiaomisum.robotest.service.ai.task.core.TraceRecorder;
import io.github.xiaomisum.robotest.service.ai.task.type.TaskTypeAdapter;
import io.github.xiaomisum.robotest.service.ai.task.type.TaskTypeAdapterRegistry;
import io.github.xiaomisum.robotest.service.ai.ui.PlanSnapshotLock;
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionInput;
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionSupport;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** ui_execution 专用提交链与取消落存（详设 3.8、4.2）。 */
@ExtendWith(MockitoExtension.class)
class AiTaskServiceImplUiExecutionTest {

    private static final UUID PROJECT_ID = UUID.randomUUID();
    private static final UUID WORKSPACE_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PLAN_ID = UUID.randomUUID();
    private static final UUID MODEL_ID = UUID.randomUUID();
    private static final UUID ENV_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID EXEC_ID = UUID.randomUUID();

    @Mock private AiTaskMapper taskMapper;
    @Mock private AiTaskExecutionMapper executionMapper;
    @Mock private AiTaskProposalMapper proposalMapper;
    @Mock private AiTaskAdoptionMapper adoptionMapper;
    @Mock private AiTaskTraceEventMapper traceEventMapper;
    @Mock private AiSettingsReader settingsReader;
    @Mock private TaskTypeAdapterRegistry adapterRegistry;
    @Mock private BudgetGuard budgetGuard;
    @Mock private TaskExecutionDispatcher executionDispatcher;
    @Mock private TraceRecorder traceRecorder;
    @Mock private ExecutionLifecycle executionLifecycle;
    @Mock private PlatformTransactionManager transactionManager;
    @Mock private ProjectAccessGuard projectAccessGuard;
    @Mock private UiExecutionSupport uiExecutionSupport;
    @Mock private PlanSnapshotLock planSnapshotLock;
    @Mock private RunnerInstanceService runnerInstanceService;
    @Mock private AiRunnerInstanceMapper runnerInstanceMapper;

    @InjectMocks private AiTaskServiceImpl service;

    private LoginUser loginUser;

    @BeforeEach
    void setUp() {
        loginUser = new LoginUser();
        loginUser.setId(USER_ID);
        loginUser.setActiveProjectId(PROJECT_ID);
        loginUser.setActiveWorkspaceId(WORKSPACE_ID);
        ReflectionTestUtils.setField(service, "uiExecutionEnabled", true);
        // 共享桩：仅部分用例走到相应分支（禁用前置失败、重复前置失败、abort 不经 submit）
        org.mockito.Mockito.lenient().when(settingsReader.settings()).thenReturn(
                new AiSettingsReader.AiSettings(true, MODEL_ID, 600, 2));
        org.mockito.Mockito.lenient().when(transactionManager.getTransaction(any()))
                .thenReturn(new SimpleTransactionStatus());
    }

    @Test
    void disabledUiExecution_failsClosed_withoutDbWriteOrLease() {
        ReflectionTestUtils.setField(service, "uiExecutionEnabled", false);

        ServiceException error = assertThrows(ServiceException.class, () -> submit());

        assertEquals(ErrorCodeConstants.RUNNER_NOT_AVAILABLE.code(), error.getCode());
        verifyNoInteractions(taskMapper, runnerInstanceService, executionDispatcher);
    }

    @Test
    void duplicateRunningPlan_isRejected_beforeFreezeAndDispatch() {
        UiExecutionSupport.Validated validated = validated();
        when(uiExecutionSupport.validate(any(), eq(PROJECT_ID))).thenReturn(validated);
        AiTask running = new AiTask();
        running.setId(TASK_ID);
        when(taskMapper.findRunningUiByPlanId(PROJECT_ID, PLAN_ID)).thenReturn(running);

        ServiceException error = assertThrows(ServiceException.class, () -> submit());

        assertEquals(ErrorCodeConstants.FT_PLAN_AI_RUNNING.code(), error.getCode());
        verify(uiExecutionSupport, never()).freeze(any(), any());
        verifyNoInteractions(runnerInstanceService, planSnapshotLock);
    }

    @Test
    void dispatchFailure_rollsBackTransaction_beforeExecutionCreated() {
        UiExecutionSupport.Validated validated = validated();
        when(uiExecutionSupport.validate(any(), eq(PROJECT_ID))).thenReturn(validated);
        when(taskMapper.findRunningUiByPlanId(PROJECT_ID, PLAN_ID)).thenReturn(null);
        when(budgetGuard.sign(any(), isNull())).thenReturn(Map.of("maxSteps", 580));
        when(uiExecutionSupport.currentRevision(PLAN_ID)).thenReturn("s-frozen");
        when(uiExecutionSupport.freeze(any(), any())).thenReturn(new LinkedHashMap<>());
        when(runnerInstanceService.dispatch(any())).thenThrow(
                ServiceExceptionUtil.get(ErrorCodeConstants.RUNNER_BUSY));
        doAnswer(invocation -> {
            invocation.getArgument(0, AiTask.class).setId(TASK_ID);
            return 1;
        }).when(taskMapper).insert(any(AiTask.class));

        ServiceException error = assertThrows(ServiceException.class, () -> submit());

        assertEquals(ErrorCodeConstants.RUNNER_BUSY.code(), error.getCode());
        verify(transactionManager).rollback(any());
        verify(executionMapper, never()).insert(any(AiTaskExecution.class));
        verifyNoInteractions(executionDispatcher);
    }

    @Test
    void enabledSubmit_freezesStructure_dispatchesOwnedLease_andWritesModelId() {
        UiExecutionSupport.Validated validated = validated();
        when(uiExecutionSupport.validate(any(), eq(PROJECT_ID))).thenReturn(validated);
        when(taskMapper.findRunningUiByPlanId(PROJECT_ID, PLAN_ID)).thenReturn(null);
        when(budgetGuard.sign(any(), isNull())).thenReturn(Map.of("maxSteps", 580));
        when(uiExecutionSupport.currentRevision(PLAN_ID)).thenReturn("s-frozen");
        when(uiExecutionSupport.freeze(any(), any())).thenAnswer(invocation -> {
            Map<String, Object> frozen = new LinkedHashMap<>();
            frozen.put("snapshotRevision", "s-frozen");
            return frozen;
        });
        when(uiExecutionSupport.credentialAliases(any())).thenReturn(Set.of("readonly"));
        when(uiExecutionSupport.readOnly(any())).thenReturn(true);
        when(runnerInstanceService.dispatch(any())).thenReturn(new RunnerInstanceService.DispatchResult(
                "runner-1", "cli", null, LocalDateTime.now().plusMinutes(2)));
        doAnswer(invocation -> {
            invocation.getArgument(0, AiTask.class).setId(TASK_ID);
            return 1;
        }).when(taskMapper).insert(any(AiTask.class));
        when(taskMapper.updateInput(eq(TASK_ID), any())).thenReturn(true);
        when(executionMapper.selectMaxSeqByTaskId(TASK_ID)).thenReturn(0);
        doAnswer(invocation -> {
            invocation.getArgument(0, AiTaskExecution.class).setId(EXEC_ID);
            return 1;
        }).when(executionMapper).insert(any(AiTaskExecution.class));

        service.submit(request(), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser);

        verify(planSnapshotLock).lock(PLAN_ID);
        ArgumentCaptor<RunnerInstanceService.DispatchCommand> dispatch =
                ArgumentCaptor.forClass(RunnerInstanceService.DispatchCommand.class);
        verify(runnerInstanceService).dispatch(dispatch.capture());
        assertEquals(TASK_ID, dispatch.getValue().taskId());
        assertEquals(Set.of("readonly"), dispatch.getValue().credentialAliases());
        assertTrue(dispatch.getValue().readOnly());

        ArgumentCaptor<AiTaskExecution> execution = ArgumentCaptor.forClass(AiTaskExecution.class);
        verify(executionMapper).insert(execution.capture());
        assertEquals(MODEL_ID, execution.getValue().getModelId());
        verifyNoInteractions(executionDispatcher);
    }

    @Test
    void submitInternal_rejectsUiExecution_noOrphanBatch() {
        ServiceException error = assertThrows(ServiceException.class,
                () -> service.submitInternal(Constants.AiTaskType.UI_EXECUTION,
                        request().getInput(), USER_ID, PROJECT_ID, WORKSPACE_ID));

        assertEquals(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED.code(), error.getCode());
        verifyNoInteractions(taskMapper, runnerInstanceService, executionDispatcher);
    }

    @Test
    void reExecute_rejectsUiExecution_noGenericAgentLoop() {
        AiTask task = new AiTask();
        task.setId(TASK_ID);
        task.setProjectId(PROJECT_ID);
        task.setWorkspaceId(WORKSPACE_ID);
        task.setSubmittedBy(USER_ID);
        task.setType(Constants.AiTaskType.UI_EXECUTION);
        task.setStatus(Constants.AiTaskFlowStatus.ABORTED);
        when(taskMapper.selectById(TASK_ID)).thenReturn(task);
        when(adapterRegistry.get(Constants.AiTaskType.UI_EXECUTION)).thenReturn(mock(TaskTypeAdapter.class));

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.reExecute(TASK_ID, null, loginUser));

        assertEquals(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED.code(), error.getCode());
        verifyNoInteractions(runnerInstanceService, executionDispatcher, planSnapshotLock);
    }

    @Test
    void uiAbort_writesCancelledMeta_andReleasesOwnedLease() {
        AiTask task = new AiTask();
        task.setId(TASK_ID);
        task.setProjectId(PROJECT_ID);
        task.setType(Constants.AiTaskType.UI_EXECUTION);
        task.setStatus(Constants.AiTaskFlowStatus.ABORTED);
        when(taskMapper.selectById(TASK_ID)).thenReturn(task);
        AiTaskExecution execution = new AiTaskExecution();
        execution.setId(EXEC_ID);
        execution.setTaskId(TASK_ID);
        when(executionMapper.selectById(EXEC_ID)).thenReturn(execution);
        when(executionLifecycle.terminateWithAbortMeta(eq(TASK_ID), eq(EXEC_ID),
                eq(ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code()), any(), any())).thenReturn(true);
        AiRunnerInstance instance = new AiRunnerInstance();
        instance.setRunnerId("runner-1");
        when(runnerInstanceMapper.selectByCurrentTaskId(TASK_ID)).thenReturn(instance);
        when(runnerInstanceService.release("runner-1", TASK_ID)).thenReturn(true);
        when(executionMapper.selectListByTaskId(TASK_ID)).thenReturn(List.of());
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution);

        service.abort(TASK_ID, EXEC_ID, loginUser);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> meta = ArgumentCaptor.forClass(Map.class);
        verify(executionLifecycle).terminateWithAbortMeta(eq(TASK_ID), eq(EXEC_ID),
                eq(ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code()), any(), meta.capture());
        assertEquals("cancelled", meta.getValue().get("reason"));
        assertEquals(List.of(), meta.getValue().get("unknownCaseIds"));
        verify(runnerInstanceService).release("runner-1", TASK_ID);
    }

    private void submit() {
        service.submit(request(), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser);
    }

    private AiTaskSubmitReqDTO request() {
        AiTaskSubmitReqDTO request = new AiTaskSubmitReqDTO();
        request.setType(Constants.AiTaskType.UI_EXECUTION);
        request.setInput(Map.of("planId", PLAN_ID.toString(), "scope", "all",
                "snapshotRevision", "s-frozen", "environmentId", ENV_ID.toString()));
        return request;
    }

    private UiExecutionSupport.Validated validated() {
        TestPlan plan = new TestPlan();
        plan.setId(PLAN_ID);
        plan.setProjectId(PROJECT_ID);
        plan.setName("plan");
        AiModelConfig model = new AiModelConfig();
        model.setId(MODEL_ID);
        FtEnvironment env = new FtEnvironment();
        env.setId(ENV_ID);
        env.setName("staging");
        UiExecutionInput input = UiExecutionInput.parse(request().getInput());
        TestPlanNodeSnapshot node = new TestPlanNodeSnapshot();
        node.setId(UUID.randomUUID());
        node.setPlanId(PLAN_ID);
        return new UiExecutionSupport.Validated(input, plan, List.of(node), model, env, "s-frozen");
    }
}
