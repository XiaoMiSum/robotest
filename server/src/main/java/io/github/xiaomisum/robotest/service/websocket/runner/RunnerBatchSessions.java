package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.config.RunnerProperties;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

@Slf4j
@Component
public class RunnerBatchSessions {
    private final RunnerConnectionRegistry connections;
    private final RunnerPendingReplies replies;
    private final RunnerBatchTokenIssuer tokens;
    private final AiRunnerInstanceMapper instances;
    private final RunnerProperties properties;
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();

    RunnerBatchSessions(RunnerConnectionRegistry connections, RunnerPendingReplies replies,
                        RunnerBatchTokenIssuer tokens,
                        AiRunnerInstanceMapper instances, RunnerProperties properties) {
        this.connections = connections;
        this.replies = replies;
        this.tokens = tokens;
        this.instances = instances;
        this.properties = properties;
    }

    public boolean start(RunnerInstanceService.DispatchResult dispatch, UUID taskId, UUID submitterId,
                         Map<String, Object> frozen, Instant deadline) {
        String runnerId = dispatch.runnerId();
        String connectionId = dispatch.connectionId();
        long beganAt = System.nanoTime();
        WebSocketSession socket = connections.currentSession(runnerId)
                .filter(candidate -> candidate.getId().equals(connectionId)).orElse(null);
        if (socket == null || !connections.isCurrentBatchConnection(runnerId, connectionId)) {
            log.warn("[RunnerBatch][会话启动失败][runnerId={}, taskId={}, reason=connection_unavailable]",
                    runnerId, taskId);
            return false;
        }
        var session = new Session(runnerId, taskId, UUID.randomUUID(), socket);
        if (sessions.putIfAbsent(connectionId, session) != null) {
            log.warn("[RunnerBatch][会话启动失败][runnerId={}, taskId={}, reason=session_conflict]",
                    runnerId, taskId);
            return false;
        }
        boolean sent = false;
        boolean ready = false;
        String reason = null;
        try {
            CompletableFuture<RunnerProtocol.Envelope> wait;
            synchronized (socket) {
                if (!isCurrent(session)) {
                    reason = "connection_replaced";
                    return false;
                }
                Map<String, Object> payload = startPayload(dispatch, session, submitterId, frozen);
                wait = replies.expect(runnerId, taskId,
                        new RunnerReplyKey(connectionId, session.id, "session.ready", null, null), Duration.ofSeconds(10));
                if (wait.isDone()) {
                    reason = "reply_slot_busy";
                    return false;
                }
                // A failed socket write can still have delivered the frame to the peer.
                sent = true;
                socket.sendMessage(new TextMessage(RunnerProtocol.frame("session.start", payload)));
            }
            wait.get();
            var lease = instances.selectByRunnerId(runnerId);
            ready = isCurrent(session) && lease != null && RunnerConstants.STATUS_ONLINE.equals(lease.getStatus())
                    && taskId.equals(lease.getCurrentTaskId()) && lease.getLeaseExpiresAt() != null
                    && lease.getLeaseExpiresAt().isAfter(LocalDateTime.now());
            session.ready = ready;
            reason = ready ? null : "lease_not_held";
            return ready;
        } catch (InterruptedException e) {
            reason = "interrupted";
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException e) {
            reason = "reply_failed[" + causeReason(e) + "]";
            return false;
        } catch (IOException e) {
            reason = "send_failed";
            return false;
        } catch (RuntimeException e) {
            reason = "start_rejected[" + safeMessage(e) + "]";
            return false;
        } finally {
            if (!ready) {
                // 只记录固定原因码与自建异常文案（无帧内容、令牌或凭据），否则失败原因不可定位
                log.warn("[RunnerBatch][会话未就绪][runnerId={}, taskId={}, sent={}, costMs={}, reason={}]",
                        runnerId, taskId, sent, (System.nanoTime() - beganAt) / 1_000_000, reason);
                end(session, sent ? "timeout" : null);
            }
        }
    }

    private static String causeReason(ExecutionException e) {
        Throwable cause = e.getCause();
        if (cause == null) {
            return e.getClass().getSimpleName();
        }
        // 自建异常文案是固定原因串；未知异常只留类型，避免把外部载荷写进日志
        if (cause instanceof IllegalStateException && cause.getMessage() != null && cause.getMessage().length() <= 80) {
            return cause.getClass().getSimpleName() + ": " + cause.getMessage();
        }
        return cause.getClass().getSimpleName();
    }

    /** 仅自建异常保留文案：其消息为固定原因串；其余运行时异常只留类型，避免把载荷带进日志。 */
    private static String safeMessage(RuntimeException e) {
        if ((e instanceof IllegalStateException || e instanceof IllegalArgumentException)
                && e.getMessage() != null && e.getMessage().length() <= 80) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        return e.getClass().getSimpleName();
    }

    private Map<String, Object> startPayload(RunnerInstanceService.DispatchResult dispatch, Session session,
                                             UUID submitterId, Map<String, Object> frozen) {
        if (!(frozen.get("frozen") instanceof Map<?, ?> snapshot)
                || !(snapshot.get("environment") instanceof Map<?, ?> environment)
                || !(snapshot.get("cases") instanceof List<?> cases) || cases.isEmpty()) {
            throw new IllegalArgumentException("Incomplete frozen Runner input");
        }
        var params = new LinkedHashMap<String, Object>();
        Object configured = environment.get("execParams");
        if (configured instanceof Map<?, ?> config) {
            if (config.get("viewport") != null) {
                params.put("viewport", config.get("viewport"));
            }
            if (config.get("actionTimeoutMs") instanceof Number timeout) {
                params.put("actionTimeout", timeout.intValue());
            }
            params.put("readOnly", !Boolean.FALSE.equals(config.get("readOnly")));
            params.put("allowEvaluate", Boolean.TRUE.equals(config.get("allowEvaluate")));
        } else if (configured instanceof FtEnvironment.ExecParams config) {
            if (config.getViewport() != null) {
                params.put("viewport", config.getViewport());
            }
            if (config.getActionTimeoutMs() != null) {
                params.put("actionTimeout", config.getActionTimeoutMs());
            }
            params.put("readOnly", !Boolean.FALSE.equals(config.getReadOnly()));
            params.put("allowEvaluate", Boolean.TRUE.equals(config.getAllowEvaluate()));
        }
        boolean readOnly = !Boolean.FALSE.equals(params.get("readOnly"));
        params.put("readOnly", readOnly);
        if (readOnly) {
            params.put("allowEvaluate", false);
        }
        return Map.of("sessionId", session.id, "taskId", session.taskId,
                "batchToken", tokens.issue(session.runnerId, session.socket.getId(), session.taskId, session.id, submitterId),
                "leaseTtlSec", properties.getLeaseTtlSeconds(), "caseCount", cases.size(),
                "execParams", params, "budgetSeq", 0);
    }

    /**
     * 按用例最小化授予凭据；credentials 为空表示清除当前用例映射。帧不落日志、不等回执，
     * Runner 在下一用例授权或批次结束时立即清零（Runner 详设 4.6）。
     */
    public void grantCaseCredentials(RunnerInstanceService.DispatchResult dispatch, UUID taskId, String caseId,
                                     Instant expiresAt, Map<String, String> credentials) throws IOException {
        if (caseId == null || caseId.isBlank() || expiresAt == null || credentials == null) {
            throw new IllegalArgumentException("Invalid credential grant");
        }
        Session session = requireSession(dispatch, taskId);
        synchronized (session.socket) {
            requireRunnable(session);
            session.socket.sendMessage(new TextMessage(RunnerProtocol.frame("credential.grant",
                    Map.of("sessionId", session.id, "caseId", caseId,
                            "expiresAt", expiresAt.toString(), "credentials", credentials))));
        }
    }

    public RunnerPresetResult executePresets(RunnerInstanceService.DispatchResult dispatch, UUID taskId,
                                             String source, List<Map<String, Object>> steps, Duration timeout)
            throws IOException, ExecutionException, InterruptedException {
        return executePresets(dispatch, taskId, source, steps, timeout, Map::of);
    }

    public RunnerPresetResult executePresets(RunnerInstanceService.DispatchResult dispatch, UUID taskId,
                                             String source, List<Map<String, Object>> steps, Duration timeout,
                                             Supplier<Map<String, Object>> grantSupplier)
            throws IOException, ExecutionException, InterruptedException {
        if (steps.isEmpty() || steps.size() > 20 || !("project".equals(source) || "environment".equals(source))) {
            throw new IllegalArgumentException("Invalid preset request");
        }
        var session = sessions.get(dispatch.connectionId());
        if (session == null || !session.taskId.equals(taskId) || !session.runnerId.equals(dispatch.runnerId())) {
            throw new IllegalStateException("Runner session unavailable");
        }
        CompletableFuture<RunnerProtocol.Envelope> wait;
        synchronized (session.socket) {
            if (!session.ready || session.presetsSent || !isCurrent(session) || !ownsLease(session)) {
                throw new IllegalStateException("Runner session unavailable for presets");
            }
            wait = replies.expect(session.runnerId, taskId,
                    new RunnerReplyKey(dispatch.connectionId(), session.id, "initial_actions.result", null, null), timeout);
            if (!wait.isDone()) {
                session.presetsSent = true;
                try {
                    Map<String, Object> payload = new LinkedHashMap<>(Map.of("sessionId", session.id,
                            "presetSource", source, "steps", steps));
                    var grant = grantSupplier.get();
                    if (!grant.isEmpty()) {
                        payload.put("credentialGrant", grant);
                    }
                    if (wait.isDone() || !isCurrent(session) || !ownsLease(session)) {
                        throw new IllegalStateException("Runner session lost before preset dispatch");
                    }
                    session.socket.sendMessage(new TextMessage(RunnerProtocol.frame("initial_actions.execute", payload)));
                } catch (IOException | RuntimeException e) {
                    wait.cancel(false);
                    throw e;
                }
            }
        }
        RunnerProtocol.Envelope result;
        try {
            result = wait.get();
        } catch (InterruptedException e) {
            wait.cancel(false);
            throw e;
        }
        if (!isCurrent(session) || !ownsLease(session)) {
            throw new IllegalStateException("Runner session lost during presets");
        }
        return RunnerPresetResult.parse(result.payload(), steps.size());
    }

    /** 单步动作：仅向当前连接与租约发送，回执按 budgetSeq 一一关联。 */
    public RunnerActionResult executeAction(RunnerInstanceService.DispatchResult dispatch, UUID taskId,
                                            long budgetSeq, String action, Map<String, Object> params, Duration timeout)
            throws IOException, ExecutionException, InterruptedException {
        if (budgetSeq < 1 || action == null || action.isBlank() || params == null || params.size() > 16) {
            throw new IllegalArgumentException("Invalid Runner action request");
        }
        Session session = requireSession(dispatch, taskId);
        CompletableFuture<RunnerProtocol.Envelope> wait;
        synchronized (session.socket) {
            requireRunnable(session);
            if (budgetSeq <= session.lastBudgetSeq) {
                throw new IllegalArgumentException("Budget sequence must increase");
            }
            wait = replies.expect(session.runnerId, taskId,
                    new RunnerReplyKey(session.socket.getId(), session.id, "action.result", null, budgetSeq), timeout);
            if (!wait.isDone()) {
                try {
                    session.lastBudgetSeq = budgetSeq;
                    session.socket.sendMessage(new TextMessage(RunnerProtocol.frame("action.execute",
                            Map.of("sessionId", session.id, "action", action, "params", params, "budgetSeq", budgetSeq))));
                } catch (IOException | RuntimeException e) {
                    wait.cancel(false);
                    throw e;
                }
            }
        }
        return RunnerActionResult.parse(await(session, wait).payload(), budgetSeq);
    }

    /** 观察取证：verify 理由才允许截图授权关联；requestId 每次唯一。 */
    public RunnerObserveResult observe(RunnerInstanceService.DispatchResult dispatch, UUID taskId, UUID requestId,
                                       String reason, Duration timeout)
            throws IOException, ExecutionException, InterruptedException {
        if (requestId == null || !("stale".equals(reason) || "verify".equals(reason) || "manual".equals(reason))) {
            throw new IllegalArgumentException("Invalid Runner observe request");
        }
        Session session = requireSession(dispatch, taskId);
        CompletableFuture<RunnerProtocol.Envelope> wait;
        synchronized (session.socket) {
            requireRunnable(session);
            if (!session.requestIds.add(requestId)) {
                throw new IllegalArgumentException("Observe request replay");
            }
            wait = replies.expect(session.runnerId, taskId,
                    new RunnerReplyKey(session.socket.getId(), session.id, "observe.result", requestId, null), timeout);
            if (!wait.isDone()) {
                try {
                    session.socket.sendMessage(new TextMessage(RunnerProtocol.frame("observe",
                            Map.of("sessionId", session.id, "requestId", requestId, "reason", reason))));
                } catch (IOException | RuntimeException e) {
                    wait.cancel(false);
                    throw e;
                }
            }
        }
        return RunnerObserveResult.parse(await(session, wait).payload(), requestId);
    }

    private Session requireSession(RunnerInstanceService.DispatchResult dispatch, UUID taskId) {
        Session session = sessions.get(dispatch.connectionId());
        if (session == null || !session.taskId.equals(taskId) || !session.runnerId.equals(dispatch.runnerId())) {
            throw new IllegalStateException("Runner session unavailable");
        }
        return session;
    }

    private void requireRunnable(Session session) {
        if (!session.ready || !isCurrent(session) || !ownsLease(session)) {
            throw new IllegalStateException("Runner session unavailable for batch step");
        }
    }

    private RunnerProtocol.Envelope await(Session session, CompletableFuture<RunnerProtocol.Envelope> wait)
            throws InterruptedException, ExecutionException {
        RunnerProtocol.Envelope result = wait.get();
        if (!isCurrent(session) || !ownsLease(session)) {
            throw new IllegalStateException("Runner session lost during batch step");
        }
        return result;
    }

    private boolean ownsLease(Session session) {
        var lease = instances.selectByRunnerId(session.runnerId);
        return lease != null && RunnerConstants.STATUS_ONLINE.equals(lease.getStatus())
                && session.taskId.equals(lease.getCurrentTaskId()) && lease.getLeaseExpiresAt() != null
                && lease.getLeaseExpiresAt().isAfter(LocalDateTime.now());
    }

    void heartbeat(String runnerId, String connectionId, JsonNode sessionId) {
        Session session = sessions.get(connectionId);
        if (session == null || !session.ready || !session.runnerId.equals(runnerId)
                || !RunnerReplyKey.matchesUuid(sessionId, session.id) || !isCurrent(session)) {
            return;
        }
        synchronized (session.socket) {
            if (isCurrent(session)) {
                LocalDateTime now = LocalDateTime.now();
                instances.renewLease(runnerId, session.taskId, now, now.plusSeconds(properties.getLeaseTtlSeconds()));
            }
        }
    }

    void disconnected(String connectionId) {
        sessions.remove(connectionId);
    }

    public void end(UUID taskId, String reason) {
        sessions.values().stream().filter(session -> session.taskId.equals(taskId))
                .forEach(session -> end(session, reason));
    }

    private boolean end(Session session, String reason) {
        String connectionId = session.socket.getId();
        synchronized (session.socket) {
            if (!sessions.remove(connectionId, session)) {
                return false;
            }
            replies.connectionClosed(connectionId);
            if (reason != null && connections.isCurrentBatchConnection(session.runnerId, connectionId)) {
                try {
                    session.socket.sendMessage(new TextMessage(RunnerProtocol.frame("session.end",
                            Map.of("sessionId", session.id, "reason", reason))));
                } catch (IOException | RuntimeException ignored) {
                    // Transport cleanup does not replace the task's terminal update.
                }
            }
            return true;
        }
    }

    private boolean isCurrent(Session session) {
        String connectionId = session.socket.getId();
        return sessions.get(connectionId) == session && connections.isCurrentBatchConnection(session.runnerId, connectionId);
    }

    private static final class Session {
        final String runnerId;
        final UUID taskId;
        final UUID id;
        final WebSocketSession socket;
        volatile boolean ready;
        boolean presetsSent;
        long lastBudgetSeq;
        final Set<UUID> requestIds = new HashSet<>();

        Session(String runnerId, UUID taskId, UUID id, WebSocketSession socket) {
            this.runnerId = runnerId;
            this.taskId = taskId;
            this.id = id;
            this.socket = socket;
        }
    }
}
