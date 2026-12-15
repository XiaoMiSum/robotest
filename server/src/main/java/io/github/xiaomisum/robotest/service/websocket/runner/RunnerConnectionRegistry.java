package io.github.xiaomisum.robotest.service.websocket.runner;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 按 runner_id 路由的活动连接注册表（AI UI 详设 4.1）。
 * <p>V1 单节点内存态。删除必须带 sessionId 条件，避免旧连接关闭回调把新连接置下线。
 */
@Slf4j
@Component
public class RunnerConnectionRegistry {

    private final ConcurrentMap<String, Connection> connections = new ConcurrentHashMap<>();

    /** 注册当前连接；同 runner_id 的旧连接立即关闭，但不在此改写数据库状态。 */
    public UUID register(String runnerId, RunnerIdentity identity, String protocolVersion, WebSocketSession session) {
        UUID nonce = RunnerConstants.BATCH_PROTOCOL_VERSION.equals(protocolVersion) ? UUID.randomUUID() : null;
        Connection next = new Connection(runnerId, session.getId(), identity, protocolVersion, nonce, session);
        Connection previous = connections.put(runnerId, next);
        if (previous != null && !previous.sessionId().equals(session.getId()) && previous.session().isOpen()) {
            try {
                previous.session().close(CloseStatus.POLICY_VIOLATION.withReason("Runner connection replaced"));
            } catch (Exception ignored) {
                // 旧连接关闭失败不影响新连接接管
            }
        }
        return nonce;
    }

    public boolean isCurrent(String runnerId, String sessionId) {
        Connection current = connections.get(runnerId);
        return current != null && current.sessionId().equals(sessionId);
    }

    public Optional<WebSocketSession> currentSession(String runnerId) {
        Connection current = connections.get(runnerId);
        return current == null ? Optional.empty() : Optional.of(current.session());
    }

    /** 真实在线容量判据：表记录在线还不够，必须有仍打开的活动连接。 */
    public boolean isActive(String runnerId) {
        Connection current = connections.get(runnerId);
        return current != null && current.session().isOpen();
    }

    public boolean isBatchCapable(String runnerId) {
        Connection current = connections.get(runnerId);
        return isOpenBatchConnection(current);
    }

    Optional<String> batchConnectionId(String runnerId) {
        Connection current = connections.get(runnerId);
        return isOpenBatchConnection(current) ? Optional.of(current.sessionId()) : Optional.empty();
    }

    boolean isCurrentBatchConnection(String runnerId, String connectionId) {
        Connection current = connections.get(runnerId);
        return isOpenBatchConnection(current) && current.sessionId().equals(connectionId);
    }

    Optional<BatchBinding> batchBinding(String runnerId, String connectionId) {
        Connection current = connections.get(runnerId);
        if (!isOpenBatchConnection(current) || !current.sessionId().equals(connectionId)) {
            return Optional.empty();
        }
        return Optional.of(new BatchBinding(current.nonce(), current.identity()));
    }

    private boolean isOpenBatchConnection(Connection connection) {
        return connection != null && RunnerConstants.BATCH_PROTOCOL_VERSION.equals(connection.protocolVersion())
                && connection.session().isOpen();
    }

    /** 仅当 sessionId 与当前连接一致时才摘除，返回 true 的调用方才允许触发 offline。 */
    public boolean removeIfCurrent(String runnerId, String sessionId) {
        Connection current = connections.get(runnerId);
        if (current == null || !current.sessionId().equals(sessionId)) {
            return false;
        }
        return connections.remove(runnerId, current);
    }

    /**
     * 应用关闭时主动关闭全部连接。
     * <p>Tomcat 停机先停连接器再销毁 WebSocket 容器，届时再发关闭帧会写入已关闭通道；
     * 先于容器销毁关闭可正常通知执行端，并避免停机日志出现传输异常堆栈。
     */
    public void closeAll(CloseStatus status) {
        for (Connection connection : connections.values()) {
            WebSocketSession session = connection.session();
            if (!session.isOpen()) {
                continue;
            }
            try {
                session.close(status);
            } catch (Exception ignored) {
                // 单个连接关闭失败不影响其余连接与停机流程
            }
        }
    }

    private record Connection(String runnerId, String sessionId, RunnerIdentity identity, String protocolVersion,
                              UUID nonce, WebSocketSession session) {
    }

    record BatchBinding(UUID nonce, RunnerIdentity identity) {}
}
