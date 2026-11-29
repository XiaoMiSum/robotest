package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerBatchSessions;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class UiExecutionSessionStarter {
    private final RunnerBatchSessions sessions;
    private final ExecutionLifecycle lifecycle;
    private final RunnerInstanceService instances;

    public UiExecutionSessionStarter(RunnerBatchSessions sessions, ExecutionLifecycle lifecycle,
                                     RunnerInstanceService instances) {
        this.sessions = sessions;
        this.lifecycle = lifecycle;
        this.instances = instances;
    }

    @Async
    public void start(AiTask task, UUID executionId, RunnerInstanceService.DispatchResult dispatch, Instant deadline) {
        if (!sessions.start(dispatch, task.getId(), task.getSubmittedBy(), task.getInput(), deadline)) {
            fail(task.getId(), executionId, dispatch.runnerId());
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void fail(UUID taskId, UUID executionId, String runnerId) {
        lifecycle.terminateWithAbortMeta(taskId, executionId, ErrorCodeConstants.RUNNER_NOT_AVAILABLE.code(),
                "执行端会话启动失败", Map.of("reason", "session_start_failed", "unknownCaseIds", List.of()));
        instances.release(runnerId, taskId);
    }
}
