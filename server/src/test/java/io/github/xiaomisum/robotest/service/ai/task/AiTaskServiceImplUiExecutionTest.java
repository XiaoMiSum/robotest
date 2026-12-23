package io.github.xiaomisum.robotest.service.ai.task;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiTaskSubmitReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskRespDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerJob;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskTraceEvent;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlan;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerJobMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskExecutionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskTraceEventMapper;
import io.github.xiaomisum.robotest.service.ai.config.AiSettingsReader;
import io.github.xiaomisum.robotest.service.ai.task.core.BudgetGuard;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.ai.task.core.TaskExecutionDispatcher;
import io.github.xiaomisum.robotest.service.ai.task.type.TaskTypeAdapter;
import io.github.xiaomisum.robotest.service.ai.task.type.TaskTypeAdapterRegistry;
import io.github.xiaomisum.robotest.service.ai.ui.PlanSnapshotLock;
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionInput;
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionSupport;
import io.github.xiaomisum.robotest.service.domain.plan.TestPlanService;
import io.github.xiaomisum.robotest.service.runner.RunnerOrchestrationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** ui_execution 专用提交链与取消落存（详设 3.8、4.1）。 */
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
    private static final UUID PREV_EXEC_ID = UUID.randomUUID();

    @Mock private AiTaskMapper taskMapper;
    @Mock private AiTaskExecutionMapper executionMapper;
    @Mock private AiSettingsReader settingsReader;
    @Mock private TaskTypeAdapterRegistry adapterRegistry;
    @Mock private BudgetGuard budgetGuard;
    @Mock private TaskExecutionDispatcher executionDispatcher;
    @Mock private ExecutionLifecycle executionLifecycle;
    @Mock private ProjectAccessGuard projectAccessGuard;
    @Mock private UiExecutionSupport uiExecutionSupport;
    @Mock private PlanSnapshotLock planSnapshotLock;
    @Mock private TestPlanService testPlanService;
    @Mock private PlatformTransactionManager transactionManager;
    @Mock private RunnerOrchestrationService runnerOrchestrationService;
    @Mock private AiRunnerJobMapper runnerJobMapper;
    @Mock private AiTaskTraceEventMapper traceEventMapper;

    @InjectMocks private AiTaskServiceImpl service;

    private LoginUser loginUser;

    @BeforeEach
    void setUp() {
        loginUser = new LoginUser();
        loginUser.setId(USER_ID);
        loginUser.setActiveProjectId(PROJECT_ID);
        loginUser.setActiveWorkspaceId(WORKSPACE_ID);
        org.mockito.Mockito.lenient().when(settingsReader.settings()).thenReturn(
                new AiSettingsReader.AiSettings(true, MODEL_ID, 600, 2));
        org.mockito.Mockito.lenient().when(traceEventMapper.selectRecent(any(), anyInt())).thenReturn(List.of());
    }

    @Test
    void submitInternal_rejectsUiExecution_noOrphanBatch() {
        ServiceException error = assertThrows(ServiceException.class,
                () -> service.submitInternal(Constants.AiTaskType.UI_EXECUTION,
                        request().getInput(), USER_ID, PROJECT_ID, WORKSPACE_ID));

        assertEquals(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED.code(), error.getCode());
        verifyNoInteractions(taskMapper, runnerOrchestrationService, executionDispatcher);
    }

    @Test
    void submitUiExecution_startsPlanAndWritesRunnerJobInCreationTransaction() {
        UiExecutionInput input = UiExecutionInput.parse(request().getInput());
        TestPlan plan = new TestPlan();
        plan.setId(PLAN_ID);
        plan.setName("回归计划");
        AiModelConfig model = new AiModelConfig();
        model.setId(MODEL_ID);
        UiExecutionSupport.Validated validated =
                new UiExecutionSupport.Validated(input, plan, List.of(), model, null, "s-frozen");
        when(uiExecutionSupport.validate(any(), eq(PROJECT_ID))).thenReturn(validated);
        when(uiExecutionSupport.currentRevision(PLAN_ID)).thenReturn("s-frozen");
        when(uiExecutionSupport.freeze(any(), any()))
                .thenReturn(new LinkedHashMap<>(Map.of("planId", PLAN_ID.toString())));
        when(budgetGuard.sign(any(), any())).thenReturn(Map.of("maxSteps", 1));
        when(runnerOrchestrationService.ensureCapacityForJob()).thenReturn("docker");
        when(runnerJobMapper.insert(any(AiRunnerJob.class))).thenReturn(1);
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.submit(request(), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        verify(runnerOrchestrationService).ensureSubmittable();
        verify(testPlanService).startPlanForAiExecution(PROJECT_ID, PLAN_ID, USER_ID);
        ArgumentCaptor<AiRunnerJob> job = ArgumentCaptor.forClass(AiRunnerJob.class);
        verify(runnerJobMapper).insert(job.capture());
        assertEquals("docker", job.getValue().getOrchestrator());
        assertEquals("pending", job.getValue().getStatus());
        verify(transactionManager).commit(any());
    }

    @Test
    void reExecute_uiExecution_aborted_createsNewExecutionAndProvisionsRunner() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());
        when(uiExecutionSupport.validate(any(), eq(PROJECT_ID))).thenReturn(validatedStub());
        when(budgetGuard.sign(any(), any())).thenReturn(Map.of("maxSteps", 1));
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(uiTask());
        when(executionMapper.countActiveByTaskId(TASK_ID)).thenReturn(0L);
        when(runnerOrchestrationService.ensureCapacityForJob()).thenReturn("docker");
        when(uiExecutionSupport.freeze(any(), any()))
                .thenReturn(new LinkedHashMap<>(Map.of("planId", PLAN_ID.toString(), "frozen", Map.of())));
        when(taskMapper.markRerun(TASK_ID)).thenReturn(true);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(previousExecution());
        when(executionMapper.selectMaxSeqByTaskId(TASK_ID)).thenReturn(1);
        when(executionMapper.insert(any(AiTaskExecution.class))).thenReturn(1);
        when(runnerJobMapper.insert(any(AiRunnerJob.class))).thenReturn(1);

        TransactionSynchronizationManager.initSynchronization();
        AiTaskRespDTO resp;
        try {
            resp = service.reExecute(TASK_ID, null, loginUser);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        verify(projectAccessGuard).requireProjectMember(PROJECT_ID, WORKSPACE_ID, USER_ID);
        verify(runnerOrchestrationService).ensureSubmittable();
        verify(testPlanService).startPlanForAiExecution(PROJECT_ID, PLAN_ID, USER_ID);
        verify(taskMapper).markRerun(TASK_ID);
        ArgumentCaptor<AiTaskExecution> exec = ArgumentCaptor.forClass(AiTaskExecution.class);
        verify(executionMapper).insert(exec.capture());
        assertEquals(Integer.valueOf(2), exec.getValue().getSeq());
        assertEquals(PREV_EXEC_ID, exec.getValue().getRetryOfExecutionId());
        ArgumentCaptor<AiRunnerJob> job = ArgumentCaptor.forClass(AiRunnerJob.class);
        verify(runnerJobMapper).insert(job.capture());
        assertEquals(TASK_ID, job.getValue().getTaskId());
        assertEquals("docker", job.getValue().getOrchestrator());
        assertEquals("pending", job.getValue().getStatus());
        verify(transactionManager).commit(any());
        assertEquals(Constants.AiTaskFlowStatus.RUNNING, resp.getStatus());
    }

    @Test
    void reExecute_uiExecution_planClosed_rejectsBeforeOrchestration() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());
        when(uiExecutionSupport.validate(any(), eq(PROJECT_ID)))
                .thenThrow(ServiceExceptionUtil.get(ErrorCodeConstants.FT_PLAN_STATUS_NOT_ALLOWED));

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.reExecute(TASK_ID, null, loginUser));

        assertEquals(ErrorCodeConstants.FT_PLAN_STATUS_NOT_ALLOWED.code(), error.getCode());
        verifyNoInteractions(runnerOrchestrationService, planSnapshotLock, runnerJobMapper);
    }

    @Test
    void reExecute_uiExecution_activeExecutionExists_throwsStateInvalid() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());
        when(uiExecutionSupport.validate(any(), eq(PROJECT_ID))).thenReturn(validatedStub());
        when(budgetGuard.sign(any(), any())).thenReturn(Map.of());
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(uiTask());
        when(executionMapper.countActiveByTaskId(TASK_ID)).thenReturn(1L);

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.reExecute(TASK_ID, null, loginUser));

        assertEquals(ErrorCodeConstants.AI_TASK_STATE_INVALID.code(), error.getCode());
        verify(taskMapper, org.mockito.Mockito.never()).markRerun(any());
        verifyNoInteractions(runnerJobMapper);
    }

    @Test
    void uiAbort_writesCancelledMeta_andCancelsOrchestrationJob() {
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
        when(executionMapper.selectListByTaskId(TASK_ID)).thenReturn(List.of());
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution);

        service.abort(TASK_ID, EXEC_ID, loginUser);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> meta = ArgumentCaptor.forClass(Map.class);
        verify(executionLifecycle).terminateWithAbortMeta(eq(TASK_ID), eq(EXEC_ID),
                eq(ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code()), any(), meta.capture());
        assertEquals("cancelled", meta.getValue().get("reason"));
        assertEquals(List.of(), meta.getValue().get("unknownCaseIds"));
        verify(runnerOrchestrationService).cancel(EXEC_ID);
    }

    @Test
    void uiAbort_derivesUnknownCaseFromRunningProgress() {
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
        when(executionMapper.selectListByTaskId(TASK_ID)).thenReturn(List.of());
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution);
        UUID snapshotNodeId = UUID.randomUUID();
        AiTaskTraceEvent progress = new AiTaskTraceEvent();
        progress.setDetail(Map.of("kind", "ui_progress", "status", "running",
                "nodeId", snapshotNodeId.toString(), "caseSort", 3));
        when(traceEventMapper.selectRecent(EXEC_ID, 200)).thenReturn(List.of(progress));

        service.abort(TASK_ID, EXEC_ID, loginUser);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> meta = ArgumentCaptor.forClass(Map.class);
        verify(executionLifecycle).terminateWithAbortMeta(eq(TASK_ID), eq(EXEC_ID),
                eq(ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code()), any(), meta.capture());
        Object raw = meta.getValue().get("unknownCaseIds");
        assertEquals(List.of(Map.of("snapshotNodeId", snapshotNodeId.toString(), "caseSort", 3, "phase", "action")), raw);
        verify(runnerOrchestrationService).cancel(EXEC_ID);
    }

    private AiTask uiTask() {
        AiTask task = new AiTask();
        task.setId(TASK_ID);
        task.setProjectId(PROJECT_ID);
        task.setWorkspaceId(WORKSPACE_ID);
        task.setSubmittedBy(USER_ID);
        task.setType(Constants.AiTaskType.UI_EXECUTION);
        task.setStatus(Constants.AiTaskFlowStatus.ABORTED);
        task.setInput(Map.of("planId", PLAN_ID.toString(), "scope", "all",
                "snapshotRevision", "s-frozen", "environmentId", ENV_ID.toString()));
        return task;
    }

    private UiExecutionSupport.Validated validatedStub() {
        UiExecutionInput input = UiExecutionInput.parse(Map.of("planId", PLAN_ID.toString(), "scope", "all",
                "snapshotRevision", "s-frozen", "environmentId", ENV_ID.toString()));
        TestPlan plan = new TestPlan();
        plan.setId(PLAN_ID);
        plan.setName("回归计划");
        AiModelConfig model = new AiModelConfig();
        model.setId(MODEL_ID);
        return new UiExecutionSupport.Validated(input, plan, List.of(), model, null, "s-new");
    }

    private AiTaskExecution previousExecution() {
        AiTaskExecution execution = new AiTaskExecution();
        execution.setId(PREV_EXEC_ID);
        execution.setTaskId(TASK_ID);
        return execution;
    }

    private AiTaskSubmitReqDTO request() {
        AiTaskSubmitReqDTO request = new AiTaskSubmitReqDTO();
        request.setType(Constants.AiTaskType.UI_EXECUTION);
        request.setInput(Map.of("planId", PLAN_ID.toString(), "scope", "all",
                "snapshotRevision", "s-frozen", "environmentId", ENV_ID.toString()));
        return request;
    }

}
