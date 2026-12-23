package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.ai.task.core.TraceRecorder;
import io.github.xiaomisum.robotest.service.runner.RunnerJobLifecycle;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerBatchSessions;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerPresetResult;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerSessionRef;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 会话就绪后批次入口：预置动作前置与失败终止（详设 4.2）。 */
class UiExecutionSessionStarterTest {
    private final RunnerBatchSessions sessions = mock(RunnerBatchSessions.class);
    private final ExecutionLifecycle lifecycle = mock(ExecutionLifecycle.class);
    private final RunnerJobLifecycle jobLifecycle = mock(RunnerJobLifecycle.class);
    private final TraceRecorder traces = mock(TraceRecorder.class);
    private final UiExecutionLoop loop = mock(UiExecutionLoop.class);
    private final UiExecutionSessionStarter starter = new UiExecutionSessionStarter(sessions, lifecycle, jobLifecycle,
            traces, mock(UiPresetCredentials.class), loop);

    @Test
    void noPresetsRunsMainLoopDirectly() throws Exception {
        AiTask task = task();
        UUID executionId = UUID.randomUUID();
        RunnerSessionRef ref = ref(task, executionId);

        starter.run(task, executionId, ref);

        verify(loop).run(task, executionId, ref);
        verify(sessions, never()).executePresets(any(), any(), any(), any());
        verify(sessions, never()).executePresets(any(), any(), any(), any(), any());
        verifyNoInteractions(lifecycle, jobLifecycle);
    }

    @Test
    void legacyMissingOptionTerminatesBeforeAnyPresetDispatch() throws Exception {
        AiTask task = task();
        task.setInput(Map.of("frozen", Map.of("presets", Map.of("failedStep", 1,
                "reason", "preset_failed", "message", "预置参数不完整"))));
        UUID executionId = UUID.randomUUID();
        RunnerSessionRef ref = ref(task, executionId);

        starter.run(task, executionId, ref);

        verify(sessions, never()).executePresets(any(), any(), any(), any());
        verify(sessions, never()).executePresets(any(), any(), any(), any(), any());
        verify(sessions).endByJob(ref.jobId(), "done");
        verify(lifecycle).terminateWithAbortMeta(task.getId(), executionId,
                ErrorCodeConstants.FT_PRESET_ACTION_INVALID.code(), "第 2 步：预置参数不完整",
                Map.of("reason", "preset_failed", "unknownCaseIds", List.of()));
        verify(jobLifecycle).fail(ref.jobId(), "预置动作失败");
        verify(sessions).forget(ref.jobId());
        verify(loop, never()).run(any(), any(), any());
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
        RunnerSessionRef ref = ref(task, executionId);

        when(sessions.executePresets(eq(ref), eq("project"), eq(steps), eq(Duration.ofSeconds(90))))
                .thenReturn(new RunnerPresetResult(false, 1, "not_found", List.of(
                        new RunnerPresetResult.Step(0, true, null, null),
                        new RunnerPresetResult.Step(1, false, "not_found", null))));
        when(traces.recordIfActive(eq(executionId), any(), any(), any())).thenReturn(true);

        starter.run(task, executionId, ref);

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
        verify(jobLifecycle).fail(ref.jobId(), "预置动作失败");
        verify(sessions).endByJob(ref.jobId(), "done");
        verify(sessions).forget(ref.jobId());
        verify(loop, never()).run(any(), any(), any());
    }

    private AiTask task() {
        var task = new AiTask();
        task.setId(UUID.randomUUID());
        task.setSubmittedBy(UUID.randomUUID());
        task.setInput(Map.of());
        return task;
    }

    private RunnerSessionRef ref(AiTask task, UUID executionId) {
        return new RunnerSessionRef(UUID.randomUUID(), task.getId(), executionId);
    }
}
