package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.repository.ai.AiTaskExecutionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.service.domain.plan.PlanExecutionRecordAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 已校验证据结果的内部追加入口：锁序、冻结归属、终态迟到与去重透传（详设 4.2 步骤 6）。 */
@ExtendWith(MockitoExtension.class)
class UiVerdictWritebackServiceTest {

    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID EXECUTION_ID = UUID.randomUUID();
    private static final UUID CASE_ID = UUID.randomUUID();
    private static final UUID PLAN_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final LocalDateTime TASK_CREATED_AT = LocalDateTime.of(2026, 11, 29, 10, 0);

    @Mock private AiTaskMapper taskMapper;
    @Mock private AiTaskExecutionMapper executionMapper;
    @Mock private PlanExecutionRecordAppender appender;

    private UiVerdictWritebackService service;

    @BeforeEach
    void setUp() {
        service = new UiVerdictWritebackService();
        ReflectionTestUtils.setField(service, "taskMapper", taskMapper);
        ReflectionTestUtils.setField(service, "executionMapper", executionMapper);
        ReflectionTestUtils.setField(service, "appender", appender);
    }

    @Test
    void append_passVerdict_appendsWithFrozenOwnershipAndSubmitter() {
        stubLockedRun();
        when(appender.append(any())).thenReturn(PlanExecutionRecordAppender.AppendResult.APPENDED);

        boolean appended = service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.PASS), "[AI判定] 通过；证据：观察到目标文本");

        assertTrue(appended);
        ArgumentCaptor<PlanExecutionRecordAppender.Command> captor =
                ArgumentCaptor.forClass(PlanExecutionRecordAppender.Command.class);
        verify(appender).append(captor.capture());
        PlanExecutionRecordAppender.Command command = captor.getValue();
        assertEquals(PLAN_ID, command.planId());
        assertEquals(CASE_ID, command.snapshotNodeId());
        assertEquals(USER_ID, command.executorId());
        assertEquals(EXECUTION_ID, command.executionId());
        assertEquals(Constants.ExecutionRecordSource.AI, command.source());
        assertEquals(Constants.ExecutionResult.PASS, command.result());
        assertEquals(TASK_CREATED_AT, command.aiTaskCreatedAt());
    }

    @Test
    void append_blockedSignal_appendsBlockRecordForSameFrozenCase() {
        stubLockedRun();
        when(appender.append(any())).thenReturn(PlanExecutionRecordAppender.AppendResult.APPENDED);

        boolean appended = service.appendBlocked(TASK_ID, EXECUTION_ID, CASE_ID,
                "[AI判定] block；原因：model_blocked · 前置条件不可达");

        assertTrue(appended);
        ArgumentCaptor<PlanExecutionRecordAppender.Command> captor =
                ArgumentCaptor.forClass(PlanExecutionRecordAppender.Command.class);
        verify(appender).append(captor.capture());
        PlanExecutionRecordAppender.Command command = captor.getValue();
        assertEquals(Constants.ExecutionResult.BLOCK, command.result());
        assertEquals(Constants.ExecutionRecordSource.AI, command.source());
        assertEquals(EXECUTION_ID, command.executionId());
    }

    @Test
    void append_allFourVerdicts_mapToExecutionResults() {
        stubLockedRun();
        when(appender.append(any())).thenReturn(PlanExecutionRecordAppender.AppendResult.APPENDED);

        service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.FAIL), "fail");
        service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.BLOCK), "block");
        service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.SKIPPED), "skipped");

        ArgumentCaptor<PlanExecutionRecordAppender.Command> captor =
                ArgumentCaptor.forClass(PlanExecutionRecordAppender.Command.class);
        verify(appender, org.mockito.Mockito.times(3)).append(captor.capture());
        assertEquals(List.of(Constants.ExecutionResult.FAIL, Constants.ExecutionResult.BLOCK,
                        Constants.ExecutionResult.SKIPPED),
                captor.getAllValues().stream().map(PlanExecutionRecordAppender.Command::result).toList());
    }

    @Test
    void append_terminalTask_skipsLateWrite() {
        AiTask task = task();
        task.setStatus(Constants.AiTaskFlowStatus.ABORTED);
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(task);

        assertFalse(service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.PASS), "late"));
        verifyNoInteractions(executionMapper, appender);
    }

    @Test
    void append_nonUiTask_skips() {
        AiTask task = task();
        task.setType(Constants.AiTaskType.MINDMAP_CASE_GENERATION);
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(task);

        assertFalse(service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.PASS), "wrong type"));
        verifyNoInteractions(appender);
    }

    @Test
    void append_rerunLatestExecutionMismatch_skips() {
        AiTask task = task();
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(task);
        AiTaskExecution latest = execution();
        latest.setId(UUID.randomUUID());
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(latest);

        assertFalse(service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.PASS), "old execution"));
        verifyNoInteractions(appender);
    }

    @Test
    void append_terminalExecution_skipsLateReceipt() {
        AiTask task = task();
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(task);
        AiTaskExecution latest = execution();
        latest.setStatus(Constants.AiTaskExecutionStatus.SUCCEEDED);
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(latest);

        assertFalse(service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.PASS), "terminal execution"));
        verifyNoInteractions(appender);
    }

    @Test
    void append_caseNotInFrozenSet_skipsWrongOwnership() {
        AiTask task = task();
        Map<String, Object> input = realInput(PLAN_ID, UUID.randomUUID());
        input.put("caseIds", List.of(CASE_ID.toString()));
        task.setInput(input);
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(task);
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(execution());

        assertFalse(service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.PASS), "foreign case"));
        verifyNoInteractions(appender);
    }

    @Test
    void append_rootOnlyInput_doesNotAuthorizeWriteback() {
        AiTask task = task();
        task.setInput(rootOnlyInput(PLAN_ID, CASE_ID));
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(task);
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(execution());
        assertFalse(service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.PASS), "root shape"));
        verifyNoInteractions(appender);
    }

    @Test
    void append_conflictingFrozenAndRequestPlanIds_skips() {
        AiTask task = task();
        Map<String, Object> input = realInput(PLAN_ID, CASE_ID);
        input.put("planId", UUID.randomUUID().toString());
        task.setInput(input);
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(task);
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(execution());

        assertFalse(service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.PASS), "conflicting plan"));
        verifyNoInteractions(appender);
    }

    @Test
    void append_waitingConfirmationExecution_skipsBecauseOnlyRunningIsAllowed() {
        AiTask task = task();
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(task);
        AiTaskExecution latest = execution();
        latest.setStatus(Constants.AiTaskExecutionStatus.WAITING_CONFIRMATION);
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(latest);

        assertFalse(service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.PASS), "waiting confirmation"));
        verifyNoInteractions(appender);
    }

    @Test
    void append_nullVerdict_skipsWithoutLock() {
        assertFalse(service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID, null, "none"));
        verifyNoInteractions(taskMapper, executionMapper, appender);
    }

    @Test
    void append_appenderSkip_propagatesFalse() {
        stubLockedRun();
        when(appender.append(any())).thenReturn(PlanExecutionRecordAppender.AppendResult.SKIPPED_NEWER_MANUAL);

        assertFalse(service.appendVerifiedVerdict(TASK_ID, EXECUTION_ID, CASE_ID,
                verdict(UiVerdictValidator.Verdict.PASS), "manual won"));
        verify(appender).append(any());
    }

    private void stubLockedRun() {
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(task());
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(execution());
        when(appender.append(any())).thenReturn(PlanExecutionRecordAppender.AppendResult.APPENDED);
    }

    private static AiTask task() {
        AiTask task = new AiTask();
        task.setId(TASK_ID);
        task.setType(Constants.AiTaskType.UI_EXECUTION);
        task.setStatus(Constants.AiTaskFlowStatus.RUNNING);
        task.setProjectId(PLAN_ID);
        task.setSubmittedBy(USER_ID);
        task.setCreatedAt(TASK_CREATED_AT);
        task.setInput(realInput(PLAN_ID, CASE_ID));
        return task;
    }

    private static AiTaskExecution execution() {
        AiTaskExecution execution = new AiTaskExecution();
        execution.setId(EXECUTION_ID);
        execution.setTaskId(TASK_ID);
        execution.setStatus(Constants.AiTaskExecutionStatus.RUNNING);
        return execution;
    }

    /** 与 UiExecutionSupport.freeze 一致的真实形状：planId / caseIds 在根，冻结用例在 input.frozen.cases。 */
    private static Map<String, Object> realInput(UUID planId, UUID caseId) {
        Map<String, Object> input = rootOnlyInput(planId, caseId);
        input.put("frozen", Map.of("planId", planId.toString(),
                "scope", "selected",
                "cases", List.of(Map.of("nodeId", caseId.toString(), "children", List.of()))));
        return input;
    }

    private static Map<String, Object> rootOnlyInput(UUID planId, UUID caseId) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("planId", planId.toString());
        input.put("scope", "selected");
        input.put("caseIds", List.of(caseId.toString()));
        return input;
    }

    private static UiVerdictValidator.Result verdict(UiVerdictValidator.Verdict value) {
        return new UiVerdictValidator.Result(value, UiVerdictValidator.Reason.EXPECTATIONS_MET, List.of());
    }
}
