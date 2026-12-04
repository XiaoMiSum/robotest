package io.github.xiaomisum.robotest.service.ai.task;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiTaskSubmitReqDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskTraceEvent;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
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
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionAvailability;
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionSupport;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerBatchSessions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import xyz.migoo.framework.common.exception.ServiceException;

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
    @Mock private AiSettingsReader settingsReader;
    @Mock private TaskTypeAdapterRegistry adapterRegistry;
    @Mock private BudgetGuard budgetGuard;
    @Mock private TaskExecutionDispatcher executionDispatcher;
    @Mock private ExecutionLifecycle executionLifecycle;
    @Mock private ProjectAccessGuard projectAccessGuard;
    @Mock private UiExecutionSupport uiExecutionSupport;
    @Mock private PlanSnapshotLock planSnapshotLock;
    @Mock private RunnerInstanceService runnerInstanceService;
    @Mock private RunnerBatchSessions runnerBatchSessions;
    @Mock private AiRunnerInstanceMapper runnerInstanceMapper;
    @Mock private AiTaskTraceEventMapper traceEventMapper;

    @InjectMocks private AiTaskServiceImpl service;

    private LoginUser loginUser;
    private UiExecutionAvailability availability;

    @BeforeEach
    void setUp() {
        availability = new UiExecutionAvailability();
        ReflectionTestUtils.setField(service, "uiExecutionAvailability", availability);
        loginUser = new LoginUser();
        loginUser.setId(USER_ID);
        loginUser.setActiveProjectId(PROJECT_ID);
        loginUser.setActiveWorkspaceId(WORKSPACE_ID);
        org.mockito.Mockito.lenient().when(settingsReader.settings()).thenReturn(
                new AiSettingsReader.AiSettings(true, MODEL_ID, 600, 2));
        org.mockito.Mockito.lenient().when(traceEventMapper.selectRecent(any(), anyInt())).thenReturn(List.of());
    }

    @Test
    void configEnabled_withoutConsumer_neverCreatesTaskOrClaimsLease() {
        // 只模拟运维打开总开关；消费者就绪未打开，配置不得放行也不代表集成
        ReflectionTestUtils.setField(availability, "enabledByConfig", true);
        ServiceException error = assertThrows(ServiceException.class, () -> submit());

        assertEquals(ErrorCodeConstants.RUNNER_NOT_AVAILABLE.code(), error.getCode());
        verifyNoInteractions(taskMapper, runnerInstanceService, planSnapshotLock, executionMapper,
                executionDispatcher, uiExecutionSupport, budgetGuard);
    }

    @Test
    void configDisabled_failsClosed_withoutDbWriteOrLease() {
        ReflectionTestUtils.setField(availability, "enabledByConfig", false);

        ServiceException error = assertThrows(ServiceException.class, () -> submit());

        assertEquals(ErrorCodeConstants.RUNNER_NOT_AVAILABLE.code(), error.getCode());
        verifyNoInteractions(taskMapper, runnerInstanceService, executionDispatcher);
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
        verify(runnerBatchSessions).end(TASK_ID, "cancelled");
        verify(runnerInstanceService).release("runner-1", TASK_ID);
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
        when(runnerInstanceMapper.selectByCurrentTaskId(TASK_ID)).thenReturn(null);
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

}
