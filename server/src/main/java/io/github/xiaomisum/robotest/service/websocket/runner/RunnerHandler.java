package io.github.xiaomisum.robotest.service.websocket.runner;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Runner 注册控制面帧处理（WP-3.1）。
 * <p>批次回执只能交给对应的单次等待，不在通道线程修改任务状态。
 * 首帧模式错配在落库前终止，不注册、不回 ack。连接关闭按 sessionId 条件摘除，
 * 旧连接回调不会把新连接置下线。
 */
@Slf4j
@Component
public class RunnerHandler extends TextWebSocketHandler {

    static final String RUNNER_ID_ATTRIBUTE = "runnerId";
    private static final String REGISTERED_ATTRIBUTE = "runnerRegistered";
    private static final String NO_CREDENTIAL_MESSAGE = "invalid registration frame";
    private static final String MODE_MISMATCH_MESSAGE = "credential mode mismatch";
    private static final Set<String> BATCH_REPLIES = Set.of("session.ready", "initial_actions.result",
            "action.result", "observe.result", "session.closed");

    private final RunnerInstanceService service;
    private final RunnerConnectionRegistry registry;
    private final RunnerPendingReplies pendingReplies;
    private final RunnerBatchSessions batchSessions;
    private final RunnerShutdownGuard shutdownGuard;

    public RunnerHandler(RunnerInstanceService service, RunnerConnectionRegistry registry,
                         RunnerPendingReplies pendingReplies, RunnerBatchSessions batchSessions,
                         RunnerShutdownGuard shutdownGuard) {
        this.service = service;
        this.registry = registry;
        this.pendingReplies = pendingReplies;
        this.batchSessions = batchSessions;
        this.shutdownGuard = shutdownGuard;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        Object attribute = session.getAttributes().get(RunnerHandshakeInterceptor.IDENTITY_ATTRIBUTE);
        if (!(attribute instanceof RunnerIdentity)) {
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        session.getAttributes().put(REGISTERED_ATTRIBUTE, Boolean.FALSE);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Object attribute = session.getAttributes().get(RunnerHandshakeInterceptor.IDENTITY_ATTRIBUTE);
        if (!(attribute instanceof RunnerIdentity identity)) {
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        RunnerProtocol.Envelope envelope = RunnerProtocol.parse(message.getPayload());
        if (envelope == null) {
            sendError(session, RunnerConstants.ERROR_WS_PROTOCOL_INVALID, NO_CREDENTIAL_MESSAGE);
            return;
        }
        if (!Boolean.TRUE.equals(session.getAttributes().get(REGISTERED_ATTRIBUTE))) {
            if (!RunnerConstants.FRAME_REGISTER.equals(envelope.type())) {
                sendError(session, RunnerConstants.ERROR_WS_PROTOCOL_INVALID, "first frame must be register");
                close(session, CloseStatus.POLICY_VIOLATION);
                return;
            }
            handleRegister(session, identity, envelope.payload());
            return;
        }
        if (RunnerConstants.FRAME_REGISTER.equals(envelope.type())) {
            sendError(session, RunnerConstants.ERROR_WS_PROTOCOL_INVALID, "duplicate register");
            return;
        }
        if (RunnerConstants.FRAME_HEARTBEAT.equals(envelope.type())) {
            handleHeartbeat(session, identity, envelope.payload());
            return;
        }
        String runnerId = (String) session.getAttributes().get(RUNNER_ID_ATTRIBUTE);
        if (RunnerConstants.FRAME_ERROR.equals(envelope.type()) && runnerId != null
                && registry.isCurrentBatchConnection(runnerId, session.getId())) {
            pendingReplies.rejectStart(runnerId, session.getId(), envelope);
            return;
        }
        if (BATCH_REPLIES.contains(envelope.type()) && runnerId != null
                && registry.isCurrentBatchConnection(runnerId, session.getId())) {
            pendingReplies.accept(runnerId, session.getId(), envelope);
            return;
        }
        sendError(session, RunnerConstants.ERROR_WS_PROTOCOL_INVALID, "unsupported frame");
    }

    private void handleRegister(WebSocketSession session, RunnerIdentity identity,
                                tools.jackson.databind.JsonNode payload) {
        RunnerProtocol.RegisterFrame frame = RunnerProtocol.register(payload);
        if (frame == null || !frame.mode().equals(identity.expectedMode())) {
            // 凭据允许模式与首帧声明不一致：立即终止，不注册、不回 ack
            log.warn("[RunnerHandler][首帧模式不匹配，拒绝注册][expected={}]", identity.expectedMode());
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        if (!RunnerConstants.CONTROL_PROTOCOL_VERSION.equals(frame.protocolVersion())
                && !RunnerConstants.BATCH_PROTOCOL_VERSION.equals(frame.protocolVersion())) {
            sendError(session, RunnerConstants.ERROR_PROTOCOL_VERSION, "unsupported protocol version");
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        String runnerId = frame.runnerId() == null ? UUID.randomUUID().toString() : frame.runnerId();
        Optional<RunnerInstanceService.RegisteredRunner> registered =
                service.register(runnerId, identity, frame.protocolVersion());
        if (registered.isEmpty()) {
            // 跨 owner / mode 复用 runnerId 等身份冲突：不接管连接
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        UUID nonce = registry.register(runnerId, identity, frame.protocolVersion(), session);
        session.getAttributes().put(RUNNER_ID_ATTRIBUTE, runnerId);
        session.getAttributes().put(REGISTERED_ATTRIBUTE, Boolean.TRUE);
        RunnerInstanceService.RegisteredRunner value = registered.get();
        String owner = value.ownerId() == null ? null : value.ownerId().toString();
        send(session, RunnerProtocol.registerAck(value.runnerId(), owner, value.protocolVersion(), nonce));
    }

    private void handleHeartbeat(WebSocketSession session, RunnerIdentity identity,
                                 tools.jackson.databind.JsonNode payload) {
        String runnerId = (String) session.getAttributes().get(RUNNER_ID_ATTRIBUTE);
        RunnerProtocol.HeartbeatFrame frame = RunnerProtocol.heartbeat(payload);
        if (runnerId == null || frame == null || !Objects.equals(runnerId, frame.runnerId())
                || !registry.isCurrent(runnerId, session.getId())
                || !service.heartbeat(runnerId, identity, frame.status())) {
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        if (RunnerConstants.HEARTBEAT_BUSY.equals(frame.status())) {
            batchSessions.heartbeat(runnerId, session.getId(), payload.get("sessionId"));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String runnerId = (String) session.getAttributes().get(RUNNER_ID_ATTRIBUTE);
        boolean removed = runnerId != null && registry.removeIfCurrent(runnerId, session.getId());
        batchSessions.disconnected(session.getId());
        pendingReplies.connectionClosed(session.getId());
        if (!removed) {
            return;
        }
        if (shutdownGuard.isShuttingDown()) {
            // 上下文关闭时连接池先于 Web 容器销毁，此时落库必然失败；重启后由心跳清扫置 offline
            return;
        }
        List<UUID> released = service.offline(runnerId);
        if (!released.isEmpty()) {
            // 仅记录元数据；taskId 的终态落存属于 WP-5，本包不改写任务表
            log.warn("[RunnerHandler][断线释放租约][runnerId={}, tasks={}]", runnerId, released.size());
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        if (shutdownGuard.isShuttingDown()) {
            // 停机期间连接器已停，关闭帧写入失败属正常现象，不按业务异常告警
            log.debug("[RunnerHandler][停机关闭连接][session={}]", session.getId());
            return;
        }
        // 不输出异常详情，避免凭据或帧内容经堆栈泄漏
        log.warn("[RunnerHandler][传输异常，关闭连接][session={}]", session.getId());
        close(session, CloseStatus.SERVER_ERROR);
    }

    private void sendError(WebSocketSession session, String code, String message) {
        send(session, RunnerProtocol.error(code, message));
    }

    private void send(WebSocketSession session, String text) {
        if (!session.isOpen()) {
            return;
        }
        try {
            synchronized (session) {
                session.sendMessage(new TextMessage(text));
            }
        } catch (IOException ignored) {
            // 发送失败由连接关闭回调统一摘除，避免重复下线
        }
    }

    private void close(WebSocketSession session, CloseStatus status) {
        if (session.isOpen()) {
            try {
                session.close(status);
            } catch (IOException ignored) {
                // 关闭失败不改变注册表状态
            }
        }
    }
}
