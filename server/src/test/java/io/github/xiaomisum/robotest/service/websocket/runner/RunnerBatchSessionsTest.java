package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.config.RunnerProperties;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.time.Instant;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RunnerBatchSessionsTest {
    private final RunnerConnectionRegistry connections = new RunnerConnectionRegistry();
    private final AiRunnerInstanceMapper instances = mock(AiRunnerInstanceMapper.class);
    private final RunnerPendingReplies replies = new RunnerPendingReplies(connections, instances);
    private final RunnerBatchTokenIssuer tokens = mock(RunnerBatchTokenIssuer.class);
    private final RunnerBatchSessions sessions = new RunnerBatchSessions(connections, replies, tokens,
            instances, new RunnerProperties());
    private final UUID taskId = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final AiRunnerInstance lease = new AiRunnerInstance();
    private WebSocketSession socket;

    @BeforeEach
    void setUp() {
        socket = register("selected");
        lease.setStatus("online");
        lease.setCurrentTaskId(taskId);
        lease.setLeaseExpiresAt(LocalDateTime.now().plusMinutes(2));
        when(instances.selectByRunnerId("runner")).thenReturn(lease);
        // 租约有效性由 SQL 判定，这里用动态桩模拟该行状态，保持「换任务/下线即失效」的用例语义
        when(instances.hasActiveLease(eq("runner"), any())).thenAnswer(call ->
                "online".equals(lease.getStatus()) && call.<UUID>getArgument(1).equals(lease.getCurrentTaskId()));
        when(tokens.issue(eq("runner"), eq("selected"), eq(taskId), any(), eq(owner))).thenReturn("signed");
    }

    @Test
    void immediateReadyIsCorrelatedAndOnlyBoundHeartbeatRenewsSelectedTask() throws Exception {
        doAnswer(call -> {
            var frame = RunnerProtocol.parse(call.<TextMessage>getArgument(0).getPayload());
            assertEquals("session.start", frame.type());
            assertEquals(taskId.toString(), frame.payload().get("taskId").asText());
            assertFalse(frame.payload().has("cases"));
            assertFalse(frame.payload().has("uploadGrant"));
            assertFalse(frame.payload().path("execParams").path("allowEvaluate").asBoolean());
            var id = frame.payload().get("sessionId");
            sessions.heartbeat("runner", "selected", id);
            verify(instances, never()).renewLease(any(), any(), any(), any());
            assertTrue(replies.accept("runner", "selected", ready(id.asText())));
            sessions.heartbeat("runner", "selected", ready(UUID.randomUUID().toString()).payload().get("sessionId"));
            return null;
        }).when(socket).sendMessage(any(TextMessage.class));

        assertTrue(start());
        var frame = org.mockito.ArgumentCaptor.forClass(TextMessage.class);
        verify(socket).sendMessage(frame.capture());
        sessions.heartbeat("runner", "selected", RunnerProtocol.parse(frame.getValue().getPayload()).payload().get("sessionId"));
        verify(instances).renewLease(eq("runner"), eq(taskId), any(), any());
    }

    @Test
    void presetsAcceptOnlyOrderedFinalResultAndCannotBeSentTwice() throws Exception {
        doAnswer(call -> {
            var frame = RunnerProtocol.parse(call.<TextMessage>getArgument(0).getPayload());
            String id = frame.payload().path("sessionId").asString();
            if ("session.start".equals(frame.type())) {
                assertTrue(replies.accept("runner", "selected", ready(id)));
            } else {
                assertEquals("initial_actions.execute", frame.type());
                assertFalse(replies.accept("runner", "selected", RunnerProtocol.parse(RunnerProtocol.frame(
                        "initial_actions.result", Map.of("sessionId", UUID.randomUUID(), "ok", true)))));
                assertTrue(replies.accept("runner", "selected", RunnerProtocol.parse(RunnerProtocol.frame(
                        "initial_actions.result", Map.of("sessionId", id, "ok", false, "failedStep", 1,
                                "reasonCode", "not_found", "stepResults", List.of(
                                        Map.of("stepIndex", 0, "ok", true),
                                        Map.of("stepIndex", 1, "ok", false, "reasonCode", "not_found")))))));
            }
            return null;
        }).when(socket).sendMessage(any(TextMessage.class));
        assertTrue(start());
        var dispatch = new RunnerInstanceService.DispatchResult("runner", "desktop-hosted", owner,
                lease.getLeaseExpiresAt(), "selected");
        List<Map<String, Object>> steps = List.of(Map.of("action", "wait"), Map.of("action", "select"));
        var result = sessions.executePresets(dispatch, taskId, "project", steps, Duration.ofSeconds(1));
        assertFalse(result.ok());
        assertEquals(List.of(0, 1), result.steps().stream().map(RunnerPresetResult.Step::index).toList());
        assertThrows(IllegalStateException.class,
                () -> sessions.executePresets(dispatch, taskId, "project", steps, Duration.ofSeconds(1)));
        verify(socket, times(2)).sendMessage(any(TextMessage.class));
    }

    @Test
    void caseCredentialsAreSentOnlyForCurrentLockedSession() throws Exception {
        doAnswer(call -> {
            var frame = RunnerProtocol.parse(call.<TextMessage>getArgument(0).getPayload());
            if ("session.start".equals(frame.type())) {
                assertTrue(replies.accept("runner", "selected", ready(frame.payload().get("sessionId").asText())));
            }
            return null;
        }).when(socket).sendMessage(any(TextMessage.class));
        assertTrue(start());
        var dispatch = new RunnerInstanceService.DispatchResult("runner", "desktop-hosted", owner,
                lease.getLeaseExpiresAt(), "selected");

        sessions.grantCaseCredentials(dispatch, taskId, "case-1", Instant.now().plusSeconds(60),
                Map.of("admin", "secret"));

        var captor = org.mockito.ArgumentCaptor.forClass(TextMessage.class);
        verify(socket, org.mockito.Mockito.atLeast(2)).sendMessage(captor.capture());
        var frame = RunnerProtocol.parse(captor.getValue().getPayload());
        assertEquals("credential.grant", frame.type());
        assertEquals("case-1", frame.payload().get("caseId").asText());
        assertEquals("secret", frame.payload().path("credentials").path("admin").asText());
        assertThrows(IllegalArgumentException.class, () -> sessions.grantCaseCredentials(dispatch, taskId,
                " ", Instant.now().plusSeconds(60), Map.of()));
    }

    @Test
    void malformedPresetResultCannotAdvanceExecution() {
        var payload = RunnerProtocol.parse(RunnerProtocol.frame("initial_actions.result", Map.of(
                "ok", true, "stepResults", List.of(Map.of("stepIndex", 1, "ok", true))))).payload();
        assertThrows(IllegalArgumentException.class, () -> RunnerPresetResult.parse(payload, 1));
    }

    @Test
    void replacementDoesNotInheritSelectedLease() throws Exception {
        var replacement = register("replacement");
        assertFalse(start());
        verify(socket, never()).sendMessage(any());
        verify(replacement, never()).sendMessage(any());
        verifyNoInteractions(tokens);
    }

    @Test
    void readyCannotBindAfterLeaseMovesToAnotherTask() throws Exception {
        doAnswer(call -> {
            var frame = RunnerProtocol.parse(call.<TextMessage>getArgument(0).getPayload());
            if ("session.start".equals(frame.type())) {
                assertTrue(replies.accept("runner", "selected", ready(frame.payload().get("sessionId").asText())));
                lease.setCurrentTaskId(UUID.randomUUID());
            }
            return null;
        }).when(socket).sendMessage(any(TextMessage.class));

        assertFalse(start());
        verify(instances, never()).renewLease(any(), any(), any(), any());
    }

    @Test
    void disconnectDuringStartEndsWaitWithoutSendingToReplacement() throws Exception {
        doAnswer(call -> {
            connections.removeIfCurrent("runner", "selected");
            sessions.disconnected("selected");
            replies.connectionClosed("selected");
            return null;
        }).when(socket).sendMessage(any(TextMessage.class));

        assertFalse(start());
        verify(socket).sendMessage(any(TextMessage.class));
    }

    @Test
    void rejectionEndsSessionAndRejectsLateReady() throws Exception {
        var id = new java.util.concurrent.atomic.AtomicReference<String>();
        doAnswer(call -> {
            var frame = RunnerProtocol.parse(call.<TextMessage>getArgument(0).getPayload());
            if ("session.start".equals(frame.type())) {
                id.set(frame.payload().get("sessionId").asText());
                assertTrue(replies.rejectStart("runner", "selected", RunnerProtocol.parse(RunnerProtocol.frame(
                        "error", Map.of("sessionId", id.get(), "code", "OWNER_MISMATCH")))));
            } else {
                assertEquals("session.end", frame.type());
                assertEquals(id.get(), frame.payload().get("sessionId").asText());
            }
            return null;
        }).when(socket).sendMessage(any(TextMessage.class));

        assertFalse(start());
        verify(socket, times(2)).sendMessage(any(TextMessage.class));
        assertFalse(replies.accept("runner", "selected", ready(id.get())));
    }

    private boolean start() {
        return sessions.start(new RunnerInstanceService.DispatchResult("runner", "desktop-hosted", owner,
                        lease.getLeaseExpiresAt(), "selected"), taskId, owner,
                Map.of("frozen", Map.of("environment", Map.of(),
                        "cases", List.of(Map.of("title", "fixture")))), Instant.now().plusSeconds(30));
    }

    private WebSocketSession register(String id) {
        var registered = mock(WebSocketSession.class);
        when(registered.getId()).thenReturn(id);
        when(registered.isOpen()).thenReturn(true);
        connections.register("runner", new RunnerIdentity("desktop-hosted", owner), "v2", registered);
        return registered;
    }

    private RunnerProtocol.Envelope ready(String sessionId) {
        return RunnerProtocol.parse(RunnerProtocol.frame("session.ready",
                Map.of("sessionId", sessionId, "resolved", Map.of("accountAliases", List.of()))));
    }
}
