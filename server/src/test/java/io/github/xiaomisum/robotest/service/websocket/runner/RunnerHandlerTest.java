package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.config.RunnerProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 首帧模式错配立即终止且不注册、协议版本拒绝、心跳与断线回调隔离。 */
@ExtendWith(MockitoExtension.class)
class RunnerHandlerTest {

    @Mock
    private RunnerProperties properties;
    @Mock
    private RunnerInstanceService service;
    @Mock
    private RunnerConnectionRegistry registry;

    private RunnerHandler handler;
    private RunnerIdentity cliIdentity;

    @BeforeEach
    void setUp() {
        handler = new RunnerHandler(properties, service, registry);
        cliIdentity = new RunnerIdentity("sharedKey", RunnerConstants.MODE_CLI, null, "shared");
    }

    @Test
    void firstFrameModeMismatch_closesWithoutRegisterOrAck() throws Exception {
        WebSocketSession session = session("session-1");
        session.getAttributes().put(RunnerHandshakeInterceptor.IDENTITY_ATTRIBUTE, cliIdentity);
        handler.afterConnectionEstablished(session);

        handler.handleTextMessage(session, new TextMessage(frame("register",
                "{\"mode\":\"desktop-hosted\",\"protocolVersion\":\"v1\",\"runnerId\":\"runner-1\"}")));

        verify(service, never()).register(any(), any(), any());
        verify(session).close(CloseStatus.POLICY_VIOLATION);
        verify(session, never()).sendMessage(any());
        verify(registry, never()).register(any(), any(), any());
    }

    @Test
    void incompatibleProtocolVersion_sendsErrorAndCloses() throws Exception {
        WebSocketSession session = session("session-2");
        session.getAttributes().put(RunnerHandshakeInterceptor.IDENTITY_ATTRIBUTE, cliIdentity);
        handler.afterConnectionEstablished(session);
        when(properties.getProtocolVersion()).thenReturn("v1");

        handler.handleTextMessage(session, new TextMessage(frame("register",
                "{\"mode\":\"cli\",\"protocolVersion\":\"v2\",\"runnerId\":\"runner-1\"}")));

        ArgumentCaptor<WebSocketMessage<?>> sent = ArgumentCaptor.forClass(WebSocketMessage.class);
        verify(session).sendMessage(sent.capture());
        assertTrue(((TextMessage) sent.getValue()).getPayload()
                .contains(RunnerConstants.ERROR_PROTOCOL_VERSION));
        verify(service, never()).register(any(), any(), any());
        verify(session).close(CloseStatus.POLICY_VIOLATION);
    }

    @Test
    void validRegister_sendsAckAndRegistersConnection() throws Exception {
        WebSocketSession session = session("session-3");
        session.getAttributes().put(RunnerHandshakeInterceptor.IDENTITY_ATTRIBUTE, cliIdentity);
        handler.afterConnectionEstablished(session);
        when(properties.getProtocolVersion()).thenReturn("v1");
        when(service.register("runner-1", cliIdentity, "v1")).thenReturn(Optional.of(
                new RunnerInstanceService.RegisteredRunner("runner-1", RunnerConstants.MODE_CLI, null, "v1")));

        handler.handleTextMessage(session, new TextMessage(frame("register",
                "{\"mode\":\"cli\",\"protocolVersion\":\"v1\",\"runnerId\":\"runner-1\"}")));

        verify(registry).register("runner-1", cliIdentity, session);
        ArgumentCaptor<WebSocketMessage<?>> sent = ArgumentCaptor.forClass(WebSocketMessage.class);
        verify(session).sendMessage(sent.capture());
        String payload = ((TextMessage) sent.getValue()).getPayload();
        assertTrue(payload.contains(RunnerConstants.FRAME_REGISTER_ACK));
        assertTrue(payload.contains("runner-1"));
        assertTrue(payload.contains("\"owner\":null"));
    }

    @Test
    void heartbeatBeforeRegister_isRejectedAsProtocolError() throws Exception {
        WebSocketSession session = session("session-4");
        session.getAttributes().put(RunnerHandshakeInterceptor.IDENTITY_ATTRIBUTE, cliIdentity);
        handler.afterConnectionEstablished(session);

        handler.handleTextMessage(session, new TextMessage(frame("heartbeat",
                "{\"runnerId\":\"runner-1\",\"status\":\"idle\"}")));

        ArgumentCaptor<WebSocketMessage<?>> sent = ArgumentCaptor.forClass(WebSocketMessage.class);
        verify(session).sendMessage(sent.capture());
        assertTrue(((TextMessage) sent.getValue()).getPayload()
                .contains(RunnerConstants.ERROR_WS_PROTOCOL_INVALID));
        verify(session).close(CloseStatus.POLICY_VIOLATION);
        verify(service, never()).heartbeat(any(), any(), any());
    }

    @Test
    void unsupportedFrameAfterRegister_onlySendsError() throws Exception {
        WebSocketSession session = session("session-5");
        session.getAttributes().put(RunnerHandshakeInterceptor.IDENTITY_ATTRIBUTE, cliIdentity);
        handler.afterConnectionEstablished(session);
        when(properties.getProtocolVersion()).thenReturn("v1");
        when(service.register("runner-1", cliIdentity, "v1")).thenReturn(Optional.of(
                new RunnerInstanceService.RegisteredRunner("runner-1", RunnerConstants.MODE_CLI, null, "v1")));
        handler.handleTextMessage(session, new TextMessage(frame("register",
                "{\"mode\":\"cli\",\"protocolVersion\":\"v1\",\"runnerId\":\"runner-1\"}")));

        handler.handleTextMessage(session, new TextMessage(frame("session.start", "{}")));

        verify(service, never()).dispatch(any());
        verify(session, never()).close(any());
    }

    @Test
    void heartbeat_valid_refreshesStatus() throws Exception {
        WebSocketSession session = session("session-6");
        session.getAttributes().put(RunnerHandshakeInterceptor.IDENTITY_ATTRIBUTE, cliIdentity);
        handler.afterConnectionEstablished(session);
        session.getAttributes().put(RunnerHandler.RUNNER_ID_ATTRIBUTE, "runner-1");
        session.getAttributes().put("runnerRegistered", Boolean.TRUE);
        when(registry.isCurrent("runner-1", "session-6")).thenReturn(true);
        when(service.heartbeat("runner-1", cliIdentity, "idle")).thenReturn(true);

        handler.handleTextMessage(session, new TextMessage(frame("heartbeat",
                "{\"runnerId\":\"runner-1\",\"status\":\"idle\"}")));

        verify(service).heartbeat("runner-1", cliIdentity, "idle");
        verify(session, never()).close(any());
    }

    @Test
    void oldConnectionClose_doesNotOfflineNewConnection() {
        WebSocketSession oldSession = session("old-session");
        oldSession.getAttributes().put(RunnerHandler.RUNNER_ID_ATTRIBUTE, "runner-1");
        when(registry.removeIfCurrent("runner-1", "old-session")).thenReturn(false);

        handler.afterConnectionClosed(oldSession, CloseStatus.NORMAL);

        verify(service, never()).offline(any());
    }

    @Test
    void currentConnectionClose_offlinesAndReportsReleasedTasks() {
        WebSocketSession session = session("session-7");
        session.getAttributes().put(RunnerHandler.RUNNER_ID_ATTRIBUTE, "runner-1");
        UUID taskId = UUID.randomUUID();
        when(registry.removeIfCurrent("runner-1", "session-7")).thenReturn(true);
        when(service.offline("runner-1")).thenReturn(List.of(taskId));

        handler.afterConnectionClosed(session, CloseStatus.NORMAL);

        verify(service).offline("runner-1");
    }

    @Test
    void missingIdentityAttribute_closesImmediately() throws Exception {
        WebSocketSession session = session("session-8");
        handler.afterConnectionEstablished(session);
        verify(session).close(CloseStatus.POLICY_VIOLATION);
        verify(registry, never()).register(any(), any(), any());
    }

    private static String frame(String type, String payloadJson) {
        return "{\"type\":\"" + type + "\",\"payload\":" + payloadJson
                + ",\"ts\":\"2026-11-28T00:00:00Z\"}";
    }

    private static WebSocketSession session(String id) {
        WebSocketSession session = mock(WebSocketSession.class);
        Map<String, Object> attributes = new HashMap<>();
        org.mockito.Mockito.lenient().when(session.getId()).thenReturn(id);
        when(session.getAttributes()).thenReturn(attributes);
        org.mockito.Mockito.lenient().when(session.isOpen()).thenReturn(true);
        return session;
    }
}
