package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerBatchSessions;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService;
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
import static org.mockito.Mockito.when;

class UiExecutionSessionStarterTest {
    private final RunnerBatchSessions sessions = mock(RunnerBatchSessions.class);
    private final ExecutionLifecycle lifecycle = mock(ExecutionLifecycle.class);
    private final RunnerInstanceService instances = mock(RunnerInstanceService.class);
    private final UiExecutionSessionStarter starter = new UiExecutionSessionStarter(sessions, lifecycle, instances);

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

        starter.start(task, UUID.randomUUID(), dispatch, deadline);

        verifyNoInteractions(lifecycle, instances);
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
