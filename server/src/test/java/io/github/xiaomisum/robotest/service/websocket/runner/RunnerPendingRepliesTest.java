package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketSession;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RunnerPendingRepliesTest {

    private static final String RUNNER = "runner-1";
    private static final String CONNECTION = "connection-1";
    private static final String READY_SUMMARY = ",\"resolved\":{\"accountAliases\":[]}";
    private final UUID taskId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();
    private final RunnerConnectionRegistry connections = new RunnerConnectionRegistry();
    private final AiRunnerInstanceMapper instances = mock(AiRunnerInstanceMapper.class);
    private final RunnerPendingReplies replies = new RunnerPendingReplies(connections, instances);

    @Test
    void rejectsStaleReadyAndRequiresCurrentLeaseBeforeCompletingOnce() {
        register(CONNECTION);
        var wait = replies.expect(RUNNER, taskId, readyKey(CONNECTION), Duration.ofSeconds(10));
        var ready = reply("session.ready", sessionId, READY_SUMMARY);
        var lease = lease();
        // 租约有效性由 SQL 判定：用动态桩让测试仍以 lease 实体状态驱动有效性
        when(instances.hasActiveLease(eq(RUNNER), any())).thenAnswer(call ->
                RunnerConstants.STATUS_ONLINE.equals(lease.getStatus())
                        && call.<UUID>getArgument(1).equals(lease.getCurrentTaskId())
                        && lease.getLeaseExpiresAt() != null
                        && lease.getLeaseExpiresAt().isAfter(LocalDateTime.now()));

        assertFalse(replies.accept(RUNNER, CONNECTION, reply("session.ready", UUID.randomUUID(), READY_SUMMARY)));
        assertFalse(replies.accept(RUNNER, CONNECTION, reply("session.ready", sessionId, "")));
        assertFalse(replies.accept(RUNNER, "other-connection", ready));
        lease.setCurrentTaskId(UUID.randomUUID());
        assertFalse(replies.accept(RUNNER, CONNECTION, ready));
        lease.setCurrentTaskId(taskId);
        lease.setLeaseExpiresAt(LocalDateTime.now().minusSeconds(1));
        assertFalse(replies.accept(RUNNER, CONNECTION, ready));
        assertFalse(wait.isDone());

        lease.setLeaseExpiresAt(LocalDateTime.now().plusMinutes(1));
        assertTrue(replies.accept(RUNNER, CONNECTION, ready));
        assertSame(ready, wait.join());
        assertFalse(replies.accept(RUNNER, CONNECTION, ready));
    }

    @Test
    void pairsObservationAndActionWithTheirOwnIdentifiers() {
        register(CONNECTION);
        when(instances.hasActiveLease(RUNNER, taskId)).thenReturn(true);
        UUID requestId = UUID.randomUUID();
        var observe = replies.expect(RUNNER, taskId,
                new RunnerReplyKey(CONNECTION, sessionId, "observe.result", requestId, null), Duration.ofSeconds(2));
        assertFalse(replies.accept(RUNNER, CONNECTION, reply("observe.result", sessionId, "")));
        assertFalse(replies.accept(RUNNER, CONNECTION, reply("observe.result", sessionId,
                ",\"requestId\":\"" + UUID.randomUUID() + "\"")));
        assertTrue(replies.accept(RUNNER, CONNECTION, reply("observe.result", sessionId,
                ",\"requestId\":\"" + requestId + "\"")));
        assertNotNull(observe.join());

        var action = replies.expect(RUNNER, taskId,
                new RunnerReplyKey(CONNECTION, sessionId, "action.result", null, 3L), Duration.ofSeconds(2));
        assertFalse(replies.accept(RUNNER, CONNECTION, reply("action.result", sessionId, ",\"budgetSeq\":2")));
        assertFalse(replies.accept(RUNNER, CONNECTION, reply("action.result", sessionId, ",\"budgetSeq\":\"3\"")));
        assertTrue(replies.accept(RUNNER, CONNECTION, reply("action.result", sessionId, ",\"budgetSeq\":3")));
        assertNotNull(action.join());
    }

    @Test
    void replacementCannotInheritWaitAndCloseCompletesOnlyOldWait() {
        register(CONNECTION);
        var previous = replies.expect(RUNNER, taskId, readyKey(CONNECTION), Duration.ofSeconds(2));
        String replacement = "connection-2";
        register(replacement);
        var current = replies.expect(RUNNER, taskId, readyKey(replacement), Duration.ofSeconds(2));
        var ready = reply("session.ready", sessionId, READY_SUMMARY);
        assertFalse(replies.accept(RUNNER, CONNECTION, ready));
        replies.connectionClosed(CONNECTION);
        assertTrue(previous.isCompletedExceptionally());
        assertFalse(current.isDone());
        replies.connectionClosed(replacement);
    }

    @Test
    void readyWaitIsBoundedAndDoesNotBlockNextWait() throws Exception {
        register(CONNECTION);
        assertThrows(IllegalArgumentException.class,
                () -> replies.expect(RUNNER, taskId, readyKey(CONNECTION), Duration.ofSeconds(11)));
        var wait = replies.expect(RUNNER, taskId, readyKey(CONNECTION), Duration.ofMillis(20));
        ExecutionException error = assertThrows(ExecutionException.class, () -> wait.get(2, TimeUnit.SECONDS));
        assertInstanceOf(TimeoutException.class, error.getCause());
        var next = replies.expect(RUNNER, taskId, readyKey(CONNECTION), Duration.ofSeconds(2));
        assertFalse(next.isDone());
        replies.connectionClosed(CONNECTION);
    }

    private void register(String connectionId) {
        WebSocketSession socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn(connectionId);
        when(socket.isOpen()).thenReturn(true);
        connections.register(RUNNER, new RunnerIdentity("cli", null), "v2", socket);
    }

    private RunnerReplyKey readyKey(String connectionId) {
        return new RunnerReplyKey(connectionId, sessionId, "session.ready", null, null);
    }

    private AiRunnerInstance lease() {
        var lease = new AiRunnerInstance();
        lease.setStatus(RunnerConstants.STATUS_ONLINE);
        lease.setCurrentTaskId(taskId);
        lease.setLeaseExpiresAt(LocalDateTime.now().plusMinutes(1));
        return lease;
    }

    private static RunnerProtocol.Envelope reply(String type, UUID sessionId, String suffix) {
        return RunnerProtocol.parse("{\"type\":\"%s\",\"payload\":{\"sessionId\":\"%s\"%s}}"
                .formatted(type, sessionId, suffix));
    }
}
