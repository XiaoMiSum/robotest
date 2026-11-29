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
        if (!hasCurrentLease(wait)) {
            return false;
        }
        synchronized (wait) {
            var reference = reply.payload().get("screenshotRef");
            if (reference != null && !reference.isNull()
                    && (!reference.isString() || !reference.asString().equals(wait.screenshotRef))) {
                return false;
            }
            return pending.remove(connectionId, wait) && wait.result().complete(reply);
        }
    }

    private boolean hasCurrentLease(Pending wait) {
        AiRunnerInstance instance = instances.selectByRunnerId(wait.runnerId());
        return instance != null && RunnerConstants.STATUS_ONLINE.equals(instance.getStatus())
                && wait.taskId().equals(instance.getCurrentTaskId()) && instance.getLeaseExpiresAt() != null
                && instance.getLeaseExpiresAt().isAfter(LocalDateTime.now())
                && connections.isCurrentBatchConnection(wait.runnerId(), wait.key().connectionId());
    }

    Pending screenshotWait(String runnerId, String connectionId, UUID taskId, UUID sessionId,
                           UUID requestId, Long budgetSeq) {
        Pending wait = pending.get(connectionId);
        if (wait == null || !wait.runnerId.equals(runnerId) || !wait.taskId.equals(taskId)
                || !wait.key.sessionId().equals(sessionId)
                || !Objects.equals(wait.key.requestId(), requestId)
                || !Objects.equals(wait.key.budgetSeq(), budgetSeq)
                || (requestId == null && budgetSeq == null) || !isPending(wait)) {
            return null;
        }
        return wait;
    }

    boolean isPending(Pending wait) {
        return pending.get(wait.key.connectionId()) == wait && !wait.result.isDone();
    }

    boolean rejectStart(String runnerId, String connectionId, RunnerProtocol.Envelope reply) {
        Pending wait = pending.get(connectionId);
        if (wait == null || !"session.ready".equals(wait.key().type()) || !wait.runnerId().equals(runnerId)
                || !connections.isCurrentBatchConnection(runnerId, connectionId)
                || !RunnerReplyKey.matchesUuid(reply.payload().get("sessionId"), wait.key().sessionId())) {
            return false;
        }
        String code = reply.payload().path("code").asText();
        if (!"OWNER_MISMATCH".equals(code) && !"READONLY_NOT_PROVEN".equals(code)) {
            return false;
        }
        return hasCurrentLease(wait)
                && wait.result().completeExceptionally(new IllegalStateException("Runner rejected session start"));
    }

    void connectionClosed(String connectionId) {
        Pending wait = pending.remove(connectionId);
        if (wait != null) {
            wait.result().completeExceptionally(new IllegalStateException("Runner connection closed"));
        }
    }

    static final class Pending {
        private final String runnerId;
        private final UUID taskId;
        private final RunnerReplyKey key;
        private final CompletableFuture<RunnerProtocol.Envelope> result;
        boolean uploading;
        String screenshotRef;

        Pending(String runnerId, UUID taskId, RunnerReplyKey key, CompletableFuture<RunnerProtocol.Envelope> result) {
            this.runnerId = runnerId;
            this.taskId = taskId;
            this.key = key;
            this.result = result;
        }

        String runnerId() { return runnerId; }
        UUID taskId() { return taskId; }
        RunnerReplyKey key() { return key; }
        CompletableFuture<RunnerProtocol.Envelope> result() { return result; }
    }
}
