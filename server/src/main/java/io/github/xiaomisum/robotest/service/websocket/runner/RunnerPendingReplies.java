package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** One in-flight reply per connection; a reconnect never inherits a previous wait. */
@Component
class RunnerPendingReplies {

    private final ConcurrentHashMap<String, Pending> pending = new ConcurrentHashMap<>();
    private final RunnerConnectionRegistry connections;
    private final AiRunnerInstanceMapper instances;

    RunnerPendingReplies(RunnerConnectionRegistry connections, AiRunnerInstanceMapper instances) {
        this.connections = connections;
        this.instances = instances;
    }

    CompletableFuture<RunnerProtocol.Envelope> expect(String runnerId, UUID taskId, RunnerReplyKey key,
                                                     Duration timeout) {
        Objects.requireNonNull(taskId);
        long timeoutMillis = timeout.toMillis();
        if (timeoutMillis <= 0 || ("session.ready".equals(key.type()) && timeoutMillis > 10_000)) {
            throw new IllegalArgumentException("invalid Runner reply timeout");
        }
        if (!connections.isCurrentBatchConnection(runnerId, key.connectionId())) {
            return CompletableFuture.failedFuture(new IllegalStateException("Runner connection unavailable"));
        }
        var result = new CompletableFuture<RunnerProtocol.Envelope>();
        var wait = new Pending(runnerId, taskId, key, result);
        if (pending.compute(key.connectionId(), (id, current) ->
                current == null || current.result().isDone() ? wait : current) != wait) {
            return CompletableFuture.failedFuture(new IllegalStateException("Runner reply already pending"));
        }
        result.whenComplete((reply, error) -> pending.remove(key.connectionId(), wait));
        if (!connections.isCurrentBatchConnection(runnerId, key.connectionId())) {
            connectionClosed(key.connectionId());
        }
        return result.orTimeout(timeoutMillis, TimeUnit.MILLISECONDS);
    }

    boolean accept(String runnerId, String connectionId, RunnerProtocol.Envelope reply) {
        Pending wait = pending.get(connectionId);
        if (wait == null || !wait.runnerId().equals(runnerId) || !wait.key().matches(connectionId, reply)
                || !connections.isCurrentBatchConnection(runnerId, connectionId)) {
            return false;
        }
        AiRunnerInstance instance = instances.selectByRunnerId(runnerId);
        if (instance == null || !RunnerConstants.STATUS_ONLINE.equals(instance.getStatus())
                || !wait.taskId().equals(instance.getCurrentTaskId()) || instance.getLeaseExpiresAt() == null
                || !instance.getLeaseExpiresAt().isAfter(LocalDateTime.now())
                || !connections.isCurrentBatchConnection(runnerId, connectionId)) {
            return false;
        }
        return pending.remove(connectionId, wait) && wait.result().complete(reply);
    }

    void connectionClosed(String connectionId) {
        Pending wait = pending.remove(connectionId);
        if (wait != null) {
            wait.result().completeExceptionally(new IllegalStateException("Runner connection closed"));
        }
    }

    private record Pending(String runnerId, UUID taskId, RunnerReplyKey key,
                           CompletableFuture<RunnerProtocol.Envelope> result) {
    }
}
