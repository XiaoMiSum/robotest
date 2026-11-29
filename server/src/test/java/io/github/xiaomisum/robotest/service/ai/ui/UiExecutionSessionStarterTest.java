package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.ai.task.core.TraceRecorder;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerBatchSessions;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerPresetResult;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

class UiExecutionSessionStarterTest {
    private final RunnerBatchSessions sessions = mock(RunnerBatchSessions.class);
    private final ExecutionLifecycle lifecycle = mock(ExecutionLifecycle.class);
    private final RunnerInstanceService instances = mock(RunnerInstanceService.class);
    private final TraceRecorder traces = mock(TraceRecorder.class);
    private final UiExecutionLoop loop = mock(UiExecutionLoop.class);
    private final UiExecutionSessionStarter starter = new UiExecutionSessionStarter(sessions, lifecycle, instances, traces,
            mock(UiPresetCredentials.class), loop);

    @Test
    void failedHandshakeTerminatesAndReleasesOnlyItsOwnLeaseEvenWhenAlreadyAborted() {
        AiTask task = task();
        UUID executionId = UUID.randomUUID();
        var dispatch = dispatch(task);

        starter.start(task, executionId, dispatch, Instant.now().plusSeconds(30));

        var order = inOrder(sessions, lifecycle, instances);
        order.verify(sessions).start(eq(dispatch), eq(task.getId()),
                eq(task.getSubmittedBy()), eq(task.getInput()), any());
        order.verify(lifecycle).terminateWithAbortMeta(task.getId(), executionId,
                ErrorCodeConstants.RUNNER_NOT_AVAILABLE.code(), "执行端会话启动失败",
                Map.of("reason", "session_start_failed", "unknownCaseIds", List.of()));
        order.verify(instances).release("runner", task.getId());
        order.verifyNoMoreInteractions();
    }

    @Test
    void successfulHandshakeKeepsTaskAndLeaseActive() {
        AiTask task = task();
        var dispatch = dispatch(task);
        Instant deadline = Instant.now().plusSeconds(30);
        when(sessions.start(dispatch, task.getId(), task.getSubmittedBy(), task.getInput(), deadline)).thenReturn(true);

        UUID executionId = UUID.randomUUID();
        starter.start(task, executionId, dispatch, deadline);

        verify(loop).run(task, executionId, dispatch, deadline);
        verifyNoInteractions(lifecycle, instances);
    }

    @Test
    void legacyMissingOptionTerminatesBeforeAnyPresetDispatch() throws Exception {
        AiTask task = task();
        task.setInput(Map.of("frozen", Map.of("presets", Map.of("failedStep", 1,
                "reason", "preset_failed", "message", "预置参数不完整"))));
        UUID executionId = UUID.randomUUID();
        var dispatch = dispatch(task);
        Instant deadline = Instant.now().plusSeconds(30);
        when(sessions.start(dispatch, task.getId(), task.getSubmittedBy(), task.getInput(), deadline)).thenReturn(true);

        starter.start(task, executionId, dispatch, deadline);

        verify(sessions, never()).executePresets(any(), any(), any(), any(), any());
        verify(sessions).end(task.getId(), "done");
        verify(lifecycle).terminateWithAbortMeta(task.getId(), executionId,
                ErrorCodeConstants.FT_PRESET_ACTION_INVALID.code(), "第 2 步：预置参数不完整",
                Map.of("reason", "preset_failed", "unknownCaseIds", List.of()));
        verify(instances).release("runner", task.getId());
        verifyNoInteractions(traces);
    }

    @Test
    void presetFailureRecordsActualStepsBeforeTerminatingWithoutStoringParameters() throws Exception {
        AiTask task = task();
        var steps = List.<Map<String, Object>>of(Map.of("action", "fill", "params", Map.of("value", "fixture")),
                Map.of("action", "select", "params", Map.of("value", "cn-east")),
                Map.of("action", "wait", "params", Map.of("seconds", 1)));
        task.setInput(Map.of("frozen", Map.of("presets", Map.of("source", "project", "steps", steps))));
        UUID executionId = UUID.randomUUID();
        var dispatch = dispatch(task);
        Instant deadline = Instant.now().plusSeconds(30);
        when(sessions.start(dispatch, task.getId(), task.getSubmittedBy(), task.getInput(), deadline)).thenReturn(true);
        when(sessions.executePresets(eq(dispatch), eq(task.getId()), eq("project"), eq(steps), any()))
                .thenReturn(new RunnerPresetResult(false, 1, "not_found", List.of(
                        new RunnerPresetResult.Step(0, true, null, null),
                        new RunnerPresetResult.Step(1, false, "not_found", null))));
        when(traces.recordIfActive(eq(executionId), any(), any(), any())).thenReturn(true);

        starter.start(task, executionId, dispatch, deadline);

        var order = inOrder(traces, lifecycle);
        order.verify(traces).recordIfActive(executionId, Constants.AiTraceEventType.TOOL_RESULT, "预置动作第 1 步",
                Map.of("kind", "action", "phase", "precondition", "stepIndex", 0, "action", "fill", "ok", true));
        order.verify(traces).recordIfActive(executionId, Constants.AiTraceEventType.TOOL_RESULT, "预置动作第 2 步",
                Map.of("kind", "action", "phase", "precondition", "stepIndex", 1, "action", "select", "ok", false,
                        "reasonCode", "not_found"));
        order.verify(lifecycle).terminateWithAbortMeta(task.getId(), executionId,
                ErrorCodeConstants.FT_PRESET_ACTION_INVALID.code(), "第 2 步：not_found",
                Map.of("reason", "preset_failed", "unknownCaseIds", List.of()));
        order.verifyNoMoreInteractions();
    }

    private AiTask task() {
        var task = new AiTask();
        task.setId(UUID.randomUUID());
        task.setSubmittedBy(UUID.randomUUID());
        task.setInput(Map.of());
        return task;
    }

    private RunnerInstanceService.DispatchResult dispatch(AiTask task) {
        return new RunnerInstanceService.DispatchResult("runner", "desktop-hosted", task.getSubmittedBy(),
                LocalDateTime.now().plusMinutes(2), "connection");
    }
}
