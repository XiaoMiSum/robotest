package io.github.xiaomisum.robotest.service.websocket.runner;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 连接注册表回归：旧连接关闭回调不得摘除新接管连接（sessionId 条件删除）。 */
class RunnerConnectionRegistryTest {

    private final RunnerConnectionRegistry registry = new RunnerConnectionRegistry();
    private final RunnerIdentity identity = new RunnerIdentity(
            RunnerConstants.MODE_DESKTOP_HOSTED, UUID.randomUUID());

    @Test
    void register_thenCurrentSessionIsActive() {
        WebSocketSession session = session("session-1", true);
        registry.register("runner-1", identity, "v1", session);

        assertTrue(registry.isCurrent("runner-1", "session-1"));
        assertTrue(registry.isActive("runner-1"));
        assertFalse(registry.isBatchCapable("runner-1"));
        assertTrue(registry.currentSession("runner-1").isPresent());
    }

    @Test
    void removeIfCurrent_wrongSessionId_keepsCurrentConnection() {
        WebSocketSession session = session("session-1", true);
        registry.register("runner-1", identity, "v2", session);

        assertFalse(registry.removeIfCurrent("runner-1", "old-session"));
        assertTrue(registry.isCurrent("runner-1", "session-1"), "旧 sessionId 不能摘除当前连接");
        assertTrue(registry.isBatchCapable("runner-1"));
    }

    @Test
    void registerReplacement_closesOldSession_butOldCloseCallbackCannotOfflineNewOne() throws Exception {
        WebSocketSession oldSession = session("old-session", true);
        WebSocketSession newSession = session("new-session", true);
        registry.register("runner-1", identity, "v2", oldSession);
        registry.register("runner-1", identity, "v1", newSession);

        verify(oldSession).close(any(CloseStatus.class));
        assertFalse(registry.removeIfCurrent("runner-1", "old-session"));
        assertTrue(registry.isCurrent("runner-1", "new-session"));
        assertFalse(registry.isBatchCapable("runner-1"));
        assertTrue(registry.removeIfCurrent("runner-1", "new-session"));
        assertFalse(registry.isActive("runner-1"));
    }

    @Test
    void register_closedOldSession_isNotClosedAgain() throws Exception {
        WebSocketSession oldSession = session("old-session", false);
        WebSocketSession newSession = session("new-session", true);
        registry.register("runner-1", identity, "v2", oldSession);
        assertFalse(registry.isBatchCapable("runner-1"));
        registry.register("runner-1", identity, "v2", newSession);

        verify(oldSession, never()).close(any(CloseStatus.class));
    }

    @Test
    void closeAll_closesOnlyOpenSessionsAndToleratesFailure() throws Exception {
        WebSocketSession open = session("open-session", true);
        WebSocketSession closed = session("closed-session", false);
        WebSocketSession failing = session("failing-session", true);
        registry.register("runner-1", identity, "v1", open);
        registry.register("runner-2", identity, "v1", closed);
        registry.register("runner-3", identity, "v1", failing);
        doThrow(new IOException("channel closed")).when(failing).close(any(CloseStatus.class));

        registry.closeAll(CloseStatus.GOING_AWAY);

        verify(open).close(CloseStatus.GOING_AWAY);
        verify(failing).close(CloseStatus.GOING_AWAY);
        verify(closed, never()).close(any(CloseStatus.class));
    }

    private static WebSocketSession session(String id, boolean open) {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        org.mockito.Mockito.lenient().when(session.isOpen()).thenReturn(open);
        return session;
    }
}
