package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.service.runner.AiRunnerConfigService;
import io.github.xiaomisum.robotest.service.runner.RunnerOrchestrationService;
import io.github.xiaomisum.robotest.service.runner.RunnerRuntimeConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 一次性 Runner 通道帧处理（AI UI 详设 4.1）。握手成功后立即生成 sessionId 并下发 session.start；
 * 无 register / register.ack 首帧声明、无心跳池、无分派。业务层单帧上限按数据库 max_frame_bytes 校验，
 * 超限以 1009 关闭并判定批次失败、销毁资源。
 */
@Slf4j
@Component
public class RunnerHandler extends TextWebSocketHandler {

    static final String IDENTITY_ATTRIBUTE = RunnerHandshakeInterceptor.IDENTITY_ATTRIBUTE;

    private final RunnerBatchSessions sessions;
    private final RunnerOrchestrationService orchestration;
    private final AiRunnerConfigService configService;
    private final RunnerShutdownGuard shutdownGuard;

    public RunnerHandler(RunnerBatchSessions sessions, RunnerOrchestrationService orchestration,
                         AiRunnerConfigService configService, RunnerShutdownGuard shutdownGuard) {
        this.sessions = sessions;
        this.orchestration = orchestration;
        this.configService = configService;
        this.shutdownGuard = shutdownGuard;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        RunnerHandshakeInterceptor.HandshakeIdentity identity = identity(session);
        if (identity == null || !sessions.onConnected(identity.jobId(), session.getId(), session)) {
            close(session, CloseStatus.POLICY_VIOLATION);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        RunnerHandshakeInterceptor.HandshakeIdentity identity = identity(session);
        if (identity == null) {
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        int maxFrameBytes = maxFrameBytes();
        if (message.getPayloadLength() > maxFrameBytes) {
            // 超业务上限：以 1009 关闭通道并判定批次失败，销毁编排资源
            log.warn("[RunnerHandler][单帧超限，关闭会话][jobId={}, bytes={}, limit={}]",
                    identity.jobId(), message.getPayloadLength(), maxFrameBytes);
            close(session, CloseStatus.TOO_BIG_TO_PROCESS);
            orchestration.onFrameTooLarge(identity.jobId());
            return;
        }
        RunnerProtocol.Envelope envelope = RunnerProtocol.parse(message.getPayload());
        if (envelope == null) {
            send(session, RunnerProtocol.error(RunnerConstants.ERROR_WS_PROTOCOL_INVALID, "invalid frame"));
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        if (!sessions.handleFrame(session.getId(), envelope)) {
            send(session, RunnerProtocol.error(RunnerConstants.ERROR_WS_PROTOCOL_INVALID, "unsupported frame"));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        UUID jobId = sessions.disconnected(session.getId());
        if (jobId == null || shutdownGuard.isShuttingDown()) {
            return;
        }
        // 运行中断连即失败；终态批次由编排任务状态条件写幂等忽略
        orchestration.onConnectionLost(jobId);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        if (shutdownGuard.isShuttingDown()) {
            log.debug("[RunnerHandler][停机关闭连接][session={}]", session.getId());
            return;
        }
        // 不输出异常详情，避免凭据或帧内容经堆栈泄漏
        log.warn("[RunnerHandler][传输异常，关闭连接][session={}]", session.getId());
        close(session, CloseStatus.SERVER_ERROR);
    }

    private int maxFrameBytes() {
        RunnerRuntimeConfig config = configService.currentOrNull();
        int configured = config == null ? RunnerConstants.CONTAINER_MAX_FRAME_BYTES : config.maxFrameBytes();
        return Math.min(configured, RunnerConstants.CONTAINER_MAX_FRAME_BYTES);
    }

    private static RunnerHandshakeInterceptor.HandshakeIdentity identity(WebSocketSession session) {
        Object attribute = session.getAttributes().get(IDENTITY_ATTRIBUTE);
        return attribute instanceof RunnerHandshakeInterceptor.HandshakeIdentity value ? value : null;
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
            // 发送失败由连接关闭回调统一摘除
        }
    }

    private void close(WebSocketSession session, CloseStatus status) {
        if (session.isOpen()) {
            try {
                session.close(status);
            } catch (IOException ignored) {
                // 关闭失败不改变状态
            }
        }
    }

    @SuppressWarnings("unused")
    private static int utf8Length(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }
}
