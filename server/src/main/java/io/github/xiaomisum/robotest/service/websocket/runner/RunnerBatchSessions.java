package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerJobMapper;
import io.github.xiaomisum.robotest.service.runner.AiRunnerConfigService;
import io.github.xiaomisum.robotest.service.runner.RunnerCredentialIssuer;
import io.github.xiaomisum.robotest.service.runner.RunnerRuntimeConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 一次性 Runner 会话编排（AI UI 详设 4.1、4.2）：按 {@code jobId} 注册单一会话，
 * 握手成功后由 {@link RunnerHandler} 触发 {@link #onConnected} 生成 {@code sessionId} 并下发
 * {@code session.start}；批次帧只能交给对应的单次等待，不在通道线程修改任务状态。
 * <p>V1 单节点内存态；租约有效性统一以数据库时钟判定（{@code ai_runner_job}）。
 */
@Slf4j
@Component
public class RunnerBatchSessions {

    private final RunnerCredentialIssuer credentials;
    private final AiRunnerConfigService configService;
    private final AiRunnerJobMapper jobs;

    private final ConcurrentHashMap<String, Session> byConnection = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, String> connectionByJob = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Assembly> assemblies = new ConcurrentHashMap<>();

    public RunnerBatchSessions(RunnerCredentialIssuer credentials, AiRunnerConfigService configService,
                               AiRunnerJobMapper jobs) {
        this.credentials = credentials;
        this.configService = configService;
        this.jobs = jobs;
    }

    /**
     * 编排前登记会话装配信息并返回就绪等待句柄；Runner 连接后由 {@link #onConnected} 下发 session.start，
     * 回 {@code session.ready} 时完成该句柄。
     */
    public CompletableFuture<Void> prepare(UUID jobId, UUID taskId, UUID executionId, UUID submitterId,
                                           Map<String, Object> frozen, RunnerRuntimeConfig config) {
        Assembly assembly = new Assembly(taskId, executionId, submitterId, frozen, config,
                new CompletableFuture<>());
        assemblies.put(jobId, assembly);
        return assembly.ready;
    }

    public CompletableFuture<Void> ready(UUID jobId) {
        Assembly assembly = assemblies.get(jobId);
        return assembly == null ? CompletableFuture.failedFuture(new IllegalStateException("session not prepared"))
                : assembly.ready;
    }

    /** Runner 建连后调用：生成 sessionId 并下发 session.start；装配信息缺失或发送失败返回 false。 */
    public boolean onConnected(UUID jobId, String connectionId, WebSocketSession socket) {
        Assembly assembly = assemblies.get(jobId);
        if (assembly == null) {
            log.warn("[RunnerBatch][连接无对应编排装配][jobId={}]", jobId);
            return false;
        }
        UUID sessionId = UUID.randomUUID();
        RunnerCredentialIssuer.UploadCredential upload = credentials.issueUploadCredential(
                assembly.config, assembly.taskId, assembly.executionId, jobId, sessionId);
        Session session = new Session(jobId, assembly.taskId, assembly.executionId, sessionId, connectionId, socket,
                upload.expiresAt());
        byConnection.put(connectionId, session);
        connectionByJob.put(jobId, connectionId);
        try {
            synchronized (socket) {
                socket.sendMessage(new TextMessage(RunnerProtocol.sessionStart(
                        new RunnerProtocol.SessionStartPayload(session.sessionId, session.taskId.toString(),
                                RunnerConstants.PROTOCOL_VERSION, assembly.config.leaseSeconds(),
                                caseCount(assembly.frozen), execParams(assembly.frozen), 0,
                                upload.token(), Instant.ofEpochSecond(upload.expiresAt()).toString()))));
            }
            return true;
        } catch (IOException e) {
            log.warn("[RunnerBatch][session.start 发送失败][jobId={}]", jobId);
            byConnection.remove(connectionId);
            connectionByJob.remove(jobId, connectionId);
            return false;
        }
    }

    /** 通道帧路由：返回 true 表示已被会话消费，false 表示不认识的帧。 */
    public boolean handleFrame(String connectionId, RunnerProtocol.Envelope envelope) {
        Session session = byConnection.get(connectionId);
        if (session == null) {
            return false;
        }
        String type = envelope.type();
        if (RunnerConstants.FRAME_SESSION_READY.equals(type)) {
            return ready(session, envelope.payload());
        }
        if (RunnerConstants.FRAME_HEARTBEAT.equals(type)) {
            heartbeat(session, envelope.payload());
            return true;
        }
        if (RunnerConstants.FRAME_ERROR.equals(type)) {
            return rejectPending(session, envelope);
        }
        if (RunnerConstants.FRAME_ACTION_RESULT.equals(type)
                || RunnerConstants.FRAME_OBSERVE_RESULT.equals(type)
                || RunnerConstants.FRAME_INITIAL_ACTIONS_RESULT.equals(type)) {
            return accept(session, envelope);
        }
        return RunnerConstants.FRAME_SESSION_CLOSED.equals(type);
    }

    private boolean ready(Session session, JsonNode payload) {
        if (session.ready) {
            return true;
        }
        if (!RunnerProtocol.uuidMatches(payload.get("sessionId"), session.sessionId)
                || !RunnerProtocol.hasValidResolved(payload)) {
            return true;
        }
        synchronized (session.socket) {
            session.ready = true;
        }
        Assembly assembly = assemblies.get(session.jobId);
        if (assembly != null) {
            assembly.ready.complete(null);
        }
        return true;
    }

    private void heartbeat(Session session, JsonNode payload) {
        if (!session.ready || !RunnerProtocol.uuidMatches(payload.get("sessionId"), session.sessionId)) {
            return;
        }
        RunnerRuntimeConfig config = configService.currentOrNull();
        if (config != null) {
            jobs.renewLease(session.jobId, config.leaseSeconds());
            refreshUploadIfNeeded(session, config);
        }
    }

    /** 剩余有效期不足一半时经 {@code upload.credential} 刷新，旧凭据随之失效。 */
    private void refreshUploadIfNeeded(Session session, RunnerRuntimeConfig config) {
        long now = Instant.now().getEpochSecond();
        int ttl = Math.min(Math.max(config.uploadCredentialTtlSeconds(), 1), 600);
        if (session.uploadExpiresAt - now > ttl / 2) {
            return;
        }
        RunnerCredentialIssuer.UploadCredential upload = credentials.issueUploadCredential(
                config, session.taskId, session.executionId, session.jobId, session.sessionId);
        synchronized (session.socket) {
            if (!isCurrent(session)) {
                return;
            }
            session.uploadExpiresAt = upload.expiresAt();
            send(session, RunnerProtocol.uploadCredential(new RunnerProtocol.UploadCredentialRefreshPayload(
                    session.sessionId, upload.token(), Instant.ofEpochSecond(upload.expiresAt()).toString())));
        }
    }

    private boolean rejectPending(Session session, RunnerProtocol.Envelope envelope) {
        Pending pending;
        synchronized (session.socket) {
            pending = session.pending;
        }
        if (pending == null) {
            return false;
        }
        String code = RunnerProtocol.text(envelope.payload(), "code");
        if (!"OWNER_MISMATCH".equals(code) && !"PROTOCOL".equals(code)) {
            return false;
        }
        completeExceptionally(session, pending, "Runner rejected session");
        return true;
    }

    private boolean accept(Session session, RunnerProtocol.Envelope envelope) {
        Pending pending;
        synchronized (session.socket) {
            pending = session.pending;
        }
        if (pending == null || !pending.matches(envelope) || !ownsLease(session)) {
            return false;
        }
        synchronized (session.socket) {
            if (session.pending != pending) {
                return false;
            }
            session.pending = null;
        }
        return pending.future.complete(envelope);
    }

    // ---------- 批次执行原语 ----------

    public void grantCaseCredentials(RunnerSessionRef ref, String caseId, Instant expiresAt,
                                     Map<String, String> credentials) throws IOException {
        if (caseId == null || caseId.isBlank() || expiresAt == null || credentials == null) {
            throw new IllegalArgumentException("Invalid credential grant");
        }
        Session session = requireSession(ref);
        synchronized (session.socket) {
            requireRunnable(session);
            send(session, RunnerProtocol.credentialGrant(new RunnerProtocol.CredentialGrantPayload(
                    session.sessionId, caseId, expiresAt.toString(), credentials)));
        }
    }

    public RunnerPresetResult executePresets(RunnerSessionRef ref, String source, List<Map<String, Object>> steps,
                                             Duration timeout)
            throws IOException, ExecutionException, InterruptedException {
        return executePresets(ref, source, steps, timeout, Map::of);
    }

    public RunnerPresetResult executePresets(RunnerSessionRef ref, String source, List<Map<String, Object>> steps,
                                             Duration timeout, Supplier<Map<String, Object>> grantSupplier)
            throws IOException, ExecutionException, InterruptedException {
        if (steps.isEmpty() || steps.size() > 20 || !("project".equals(source) || "environment".equals(source))) {
            throw new IllegalArgumentException("Invalid preset request");
        }
        Session session = requireSession(ref);
        CompletableFuture<RunnerProtocol.Envelope> wait;
        synchronized (session.socket) {
            if (!session.ready || session.presetsSent || !isCurrent(session) || !ownsLease(session)) {
                throw new IllegalStateException("Runner session unavailable for presets");
            }
            wait = expect(session, RunnerConstants.FRAME_INITIAL_ACTIONS_RESULT, null, null, timeout);
            if (!wait.isDone()) {
                session.presetsSent = true;
                Map<String, Object> grant = grantSupplier.get();
                if (wait.isDone() || !isCurrent(session) || !ownsLease(session)) {
                    throw new IllegalStateException("Runner session lost before preset dispatch");
                }
                send(session, RunnerProtocol.initialActionsExecute(session.sessionId, source, steps,
                        grant.isEmpty() ? null : grant));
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

    public RunnerActionResult executeAction(RunnerSessionRef ref, long budgetSeq, String action,
                                            Map<String, Object> params, Duration timeout)
            throws IOException, ExecutionException, InterruptedException {
        if (budgetSeq < 1 || action == null || action.isBlank() || params == null || params.size() > 16) {
            throw new IllegalArgumentException("Invalid Runner action request");
        }
        Session session = requireSession(ref);
        CompletableFuture<RunnerProtocol.Envelope> wait;
        synchronized (session.socket) {
            requireRunnable(session);
            if (budgetSeq <= session.lastBudgetSeq) {
                throw new IllegalArgumentException("Budget sequence must increase");
            }
            wait = expect(session, RunnerConstants.FRAME_ACTION_RESULT, null, budgetSeq, timeout);
            if (!wait.isDone()) {
                session.lastBudgetSeq = budgetSeq;
                send(session, RunnerProtocol.actionExecute(session.sessionId, action, params, budgetSeq));
            }
        }
        return RunnerActionResult.parse(await(session, wait).payload(), budgetSeq);
    }

    public RunnerObserveResult observe(RunnerSessionRef ref, UUID requestId, String reason, Duration timeout)
            throws IOException, ExecutionException, InterruptedException {
        if (requestId == null || !("stale".equals(reason) || "verify".equals(reason) || "manual".equals(reason))) {
            throw new IllegalArgumentException("Invalid Runner observe request");
        }
        Session session = requireSession(ref);
        CompletableFuture<RunnerProtocol.Envelope> wait;
        synchronized (session.socket) {
            requireRunnable(session);
            if (!session.requestIds.add(requestId)) {
                throw new IllegalArgumentException("Observe request replay");
            }
            wait = expect(session, RunnerConstants.FRAME_OBSERVE_RESULT, requestId, null, timeout);
            if (!wait.isDone()) {
                send(session, RunnerProtocol.observe(new RunnerProtocol.ObservePayload(
                        session.sessionId, requestId, reason)));
            }
        }
        return RunnerObserveResult.parse(await(session, wait).payload(), requestId);
    }

    // ---------- 生命周期 ----------

    /** 断连摘除；返回对应 jobId 供上层判定是否置失败（终态批次返回已移除的 jobId 但不重复处理）。 */
    public UUID disconnected(String connectionId) {
        Session session = byConnection.remove(connectionId);
        if (session == null) {
            return null;
        }
        connectionByJob.remove(session.jobId, connectionId);
        synchronized (session.socket) {
            completeExceptionally(session, session.pending, "Runner connection closed");
            session.pending = null;
        }
        return session.jobId;
    }

    public boolean isReady(UUID jobId) {
        String connectionId = connectionByJob.get(jobId);
        Session session = connectionId == null ? null : byConnection.get(connectionId);
        return session != null && session.ready;
    }

    public boolean isConnected(UUID jobId) {
        String connectionId = connectionByJob.get(jobId);
        return connectionId != null && byConnection.containsKey(connectionId);
    }

    public void end(UUID taskId, String reason) {
        for (Session session : new ArrayList<>(byConnection.values())) {
            if (session.taskId.equals(taskId)) {
                end(session, reason);
            }
        }
    }

    public void endByJob(UUID jobId, String reason) {
        String connectionId = connectionByJob.get(jobId);
        Session session = connectionId == null ? null : byConnection.get(connectionId);
        if (session != null) {
            end(session, reason);
        }
    }

    /** 装配信息在会话结束后清除；编排服务在批次终态调用。 */
    public void forget(UUID jobId) {
        assemblies.remove(jobId);
    }

    /** 应用关闭时主动关闭全部连接，先于 Web 容器销毁发出关闭帧。 */
    public void closeAll(org.springframework.web.socket.CloseStatus status) {
        for (Session session : new ArrayList<>(byConnection.values())) {
            if (!session.socket.isOpen()) {
                continue;
            }
            try {
                session.socket.close(status);
            } catch (Exception ignored) {
                // 单个连接关闭失败不影响其余连接与停机流程
            }
        }
    }

    private void end(Session session, String reason) {
        synchronized (session.socket) {
            if (!byConnection.remove(session.connectionId, session)) {
                return;
            }
            connectionByJob.remove(session.jobId, session.connectionId);
            completeExceptionally(session, session.pending, "Runner session ended");
            session.pending = null;
            if (reason != null && isCurrentSocketOpen(session)) {
                send(session, RunnerProtocol.sessionEnd(new RunnerProtocol.SessionEndPayload(
                        session.sessionId, reason)));
            }
        }
    }

    // ---------- 校验与载荷 ----------

    private Session requireSession(RunnerSessionRef ref) {
        String connectionId = connectionByJob.get(ref.jobId());
        Session session = connectionId == null ? null : byConnection.get(connectionId);
        if (session == null || !session.taskId.equals(ref.taskId())) {
            throw new IllegalStateException("Runner session unavailable");
        }
        return session;
    }

    private void requireRunnable(Session session) {
        if (!session.ready || !isCurrent(session) || !ownsLease(session)) {
            throw new IllegalStateException("Runner session unavailable for batch step");
        }
    }

    private boolean ownsLease(Session session) {
        return jobs.hasActiveLease(session.jobId, session.taskId);
    }

    private boolean isCurrent(Session session) {
        return byConnection.get(session.connectionId) == session && session.socket.isOpen();
    }

    private boolean isCurrentSocketOpen(Session session) {
        return session.socket.isOpen();
    }

    private CompletableFuture<RunnerProtocol.Envelope> expect(Session session, String type, UUID requestId,
                                                              Long budgetSeq, Duration timeout) {
        long timeoutMillis = timeout.toMillis();
        if (timeoutMillis <= 0) {
            throw new IllegalArgumentException("invalid Runner reply timeout");
        }
        if (session.pending != null && !session.pending.future.isDone()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Runner reply already pending"));
        }
        var future = new CompletableFuture<RunnerProtocol.Envelope>();
        var pending = new Pending(type, session.sessionId, requestId, budgetSeq, future);
        session.pending = pending;
        future.whenComplete((reply, error) -> {
            synchronized (session.socket) {
                if (session.pending == pending) {
                    session.pending = null;
                }
            }
        });
        return future.orTimeout(timeoutMillis, TimeUnit.MILLISECONDS);
    }

    private RunnerProtocol.Envelope await(Session session, CompletableFuture<RunnerProtocol.Envelope> wait)
            throws InterruptedException, ExecutionException {
        RunnerProtocol.Envelope result = wait.get();
        if (!isCurrent(session) || !ownsLease(session)) {
            throw new IllegalStateException("Runner session lost during batch step");
        }
        return result;
    }

    private void completeExceptionally(Session session, Pending pending, String message) {
        if (pending != null && !pending.future.isDone()) {
            pending.future.completeExceptionally(new IllegalStateException(message));
        }
    }

    private void send(Session session, String text) {
        if (!session.socket.isOpen()) {
            return;
        }
        try {
            session.socket.sendMessage(new TextMessage(text));
        } catch (IOException ignored) {
            // 发送失败由连接关闭回调统一处理
        }
    }

    // ---------- session.start 载荷组装 ----------

    private static int caseCount(Map<String, Object> frozen) {
        if (frozen.get("frozen") instanceof Map<?, ?> snapshot
                && snapshot.get("cases") instanceof List<?> cases) {
            return cases.size();
        }
        return 0;
    }

    /** 环境 execParams 取冻结快照；readOnly 缺省 false，readOnly=true 强制关闭 evaluate（Runner 详设 3.1）。 */
    private static Map<String, Object> execParams(Map<String, Object> frozen) {
        if (!(frozen.get("frozen") instanceof Map<?, ?> snapshot)
                || !(snapshot.get("environment") instanceof Map<?, ?> environment)) {
            return Map.of("readOnly", false, "allowEvaluate", false);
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
        return params;
    }

    private record Assembly(UUID taskId, UUID executionId, UUID submitterId, Map<String, Object> frozen,
                            RunnerRuntimeConfig config, CompletableFuture<Void> ready) {
    }

    static final class Pending {
        private final String type;
        private final UUID sessionId;
        private final UUID requestId;
        private final Long budgetSeq;
        private final CompletableFuture<RunnerProtocol.Envelope> future;

        Pending(String type, UUID sessionId, UUID requestId, Long budgetSeq,
                CompletableFuture<RunnerProtocol.Envelope> future) {
            this.type = type;
            this.sessionId = sessionId;
            this.requestId = requestId;
            this.budgetSeq = budgetSeq;
            this.future = future;
        }

        boolean matches(RunnerProtocol.Envelope reply) {
            if (reply == null || !type.equals(reply.type())) {
                return false;
            }
            JsonNode payload = reply.payload();
            if (payload == null || !RunnerProtocol.uuidMatches(payload.get("sessionId"), sessionId)) {
                return false;
            }
            if (requestId != null && !RunnerProtocol.uuidMatches(payload.get("requestId"), requestId)) {
                return false;
            }
            if ("session.ready".equals(type) && !RunnerProtocol.hasValidResolved(payload)) {
                return false;
            }
            if (budgetSeq != null) {
                Long seq = RunnerProtocol.longValue(payload, "budgetSeq");
                return seq != null && seq.equals(budgetSeq);
            }
            return true;
        }
    }

    static final class Session {
        final UUID jobId;
        final UUID taskId;
        final UUID executionId;
        final UUID sessionId;
        final String connectionId;
        final WebSocketSession socket;
        volatile long uploadExpiresAt;
        volatile boolean ready;
        boolean presetsSent;
        long lastBudgetSeq;
        Pending pending;
        final Set<UUID> requestIds = new HashSet<>();

        Session(UUID jobId, UUID taskId, UUID executionId, UUID sessionId, String connectionId,
                WebSocketSession socket, long uploadExpiresAt) {
            this.jobId = jobId;
            this.taskId = taskId;
            this.executionId = executionId;
            this.sessionId = sessionId;
            this.connectionId = connectionId;
            this.socket = socket;
            this.uploadExpiresAt = uploadExpiresAt;
        }
    }
}
