package io.github.xiaomisum.robotest.service.runner;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerPrecheckSnapshotDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerJob;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerJobMapper;
import io.github.xiaomisum.robotest.service.ai.config.AiFailureReason;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionSessionStarter;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerBatchSessions;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerSessionRef;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 执行端按需编排服务（AI UI 详设 4.1）：提交事务后异步拉起一次性 Runner、等待 {@code session.ready}、
 * 建立租约并驱动批次主循环；终态销毁资源。V1 不重排、不重连续跑。
 */
@Slf4j
@Component
public class RunnerOrchestrationService {

    private static final long HEALTH_CACHE_TTL_MILLIS = 10_000L;

    private final AiRunnerConfigService configService;
    private final RunnerJobLifecycle lifecycle;
    private final RunnerCredentialIssuer credentials;
    private final AiRunnerJobMapper jobMapper;
    private final RunnerBatchSessions sessions;
    private final UiExecutionSessionStarter starter;
    private final ExecutionLifecycle executionLifecycle;

    private volatile HealthCache healthCache;
    private volatile long lastSweepAt = 0L;

    public RunnerOrchestrationService(AiRunnerConfigService configService, RunnerJobLifecycle lifecycle,
                                      RunnerCredentialIssuer credentials, AiRunnerJobMapper jobMapper,
                                      RunnerBatchSessions sessions, UiExecutionSessionStarter starter,
                                      ExecutionLifecycle executionLifecycle) {
        this.configService = configService;
        this.lifecycle = lifecycle;
        this.credentials = credentials;
        this.jobMapper = jobMapper;
        this.sessions = sessions;
        this.starter = starter;
        this.executionLifecycle = executionLifecycle;
    }

    /**
     * 提交前编排可用性与并发容量校验（预检只提示）：未配置 / 不可达抛 1000011042，并发已满抛 1000011045。
     */
    public void ensureSubmittable() {
        RunnerRuntimeConfig config = configService.current();
        if (lifecycle.orchestratorOf(config.orchestrator()) == null || !isAvailable(config)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.RUNNER_NOT_AVAILABLE);
        }
        if (jobMapper.countNonTerminal() >= config.maxConcurrent()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.RUNNER_BUSY);
        }
    }

    /** 事务内再次校验并发容量并返回当前生效编排器类型。 */
    public String ensureCapacityForJob() {
        RunnerRuntimeConfig config = configService.current();
        if (jobMapper.countNonTerminal() >= config.maxConcurrent()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.RUNNER_BUSY);
        }
        return config.orchestrator();
    }

    public RunnerPrecheckSnapshotDTO precheckSnapshot() {
        RunnerPrecheckSnapshotDTO dto = new RunnerPrecheckSnapshotDTO();
        RunnerRuntimeConfig config = configService.currentOrNull();
        if (config == null) {
            dto.setOrchestrator("");
            return dto;
        }
        boolean healthOk = isAvailable(config);
        long running = jobMapper.countNonTerminal();
        dto.setOrchestrator(config.orchestrator());
        dto.setRunning((int) running);
        dto.setMaxConcurrent(config.maxConcurrent());
        dto.setAvailable(healthOk && running < config.maxConcurrent());
        dto.setBusy(healthOk && running >= config.maxConcurrent());
        return dto;
    }

    /** 提交事务后异步拉起一次性 Runner 并驱动执行；装配失败即终止批次并销毁资源。 */
    @Async
    public void start(AiTask task, UUID executionId, UUID jobId) {
        RunnerRuntimeConfig config;
        try {
            config = configService.current();
        } catch (RuntimeException e) {
            failBeforeRun(task.getId(), executionId, jobId, "orchestration_failed", "执行端编排服务不可用");
            return;
        }
        RunnerOrchestrator orchestrator = lifecycle.orchestratorOf(config.orchestrator());
        if (orchestrator == null) {
            failBeforeRun(task.getId(), executionId, jobId, "orchestration_failed", "编排器实现不可用");
            return;
        }
        String token;
        try {
            token = credentials.issueTaskToken(config, task.getId(), executionId, jobId, task.getSubmittedBy());
        } catch (RuntimeException e) {
            failBeforeRun(task.getId(), executionId, jobId, "orchestration_failed", "任务令牌签发失败");
            return;
        }
        CompletableFuture<Void> ready = sessions.prepare(jobId, task.getId(), executionId, task.getSubmittedBy(),
                task.getInput(), config);
        String resourceRef;
        try {
            resourceRef = orchestrator.provision(config, new RunnerOrchestrator.ProvisionSpec(
                    jobId, task.getId(), executionId, token));
        } catch (RunnerOrchestrationException e) {
            failBeforeRun(task.getId(), executionId, jobId, "orchestration_failed", e.getMessage());
            return;
        } catch (RuntimeException e) {
            failBeforeRun(task.getId(), executionId, jobId, "orchestration_failed", "创建执行端资源失败");
            return;
        }
        lifecycle.markProvisioning(jobId, resourceRef);
        try {
            ready.get(config.readyTimeoutSeconds(), TimeUnit.SECONDS);
        } catch (Exception e) {
            failAfterProvision(task.getId(), executionId, jobId, "handshake_failed", "执行端未在时限内就绪");
            return;
        }
        if (!lifecycle.markRunning(jobId, config.leaseSeconds())) {
            // 等待期间已被取消或判失败：不再进入主循环，资源由终态销毁兜底
            sessions.endByJob(jobId, "cancelled");
            lifecycle.destroy(jobId);
            sessions.forget(jobId);
            return;
        }
        try {
            starter.run(task, executionId, new RunnerSessionRef(jobId, task.getId(), executionId));
        } catch (RuntimeException e) {
            log.warn("[RunnerOrchestration][主循环异常][jobId={}, type={}]", jobId, e.getClass().getSimpleName());
            // 兜底也要保留真实原因（脱敏后落 terminate_msg varchar(500)），不以笼统文案代替。
            terminateTask(task.getId(), executionId, ErrorCodeConstants.RUNNER_ORCHESTRATION_FAILED.code(),
                    "execution_error", AiFailureReason.of(e, 500));
            sessions.endByJob(jobId, "aborted");
            lifecycle.fail(jobId, "执行处理器异常");
            sessions.forget(jobId);
        }
    }

    /** 用户终止：停止会话并取消编排任务、销毁资源（任务状态已由调用方置 aborted）。 */
    public void cancel(UUID executionId) {
        AiRunnerJob job = jobMapper.selectByExecutionId(executionId);
        if (job == null) {
            return;
        }
        sessions.endByJob(job.getId(), "cancelled");
        lifecycle.cancel(job.getId());
        sessions.forget(job.getId());
    }

    /** 通道断连：非终态批次判失败并销毁资源（终态批次仅清理遗留资源）。 */
    public void onConnectionLost(UUID jobId) {
        terminateOnConnectionFailure(jobId, "heartbeat_lost", "执行端会话连接中断");
    }

    public void onFrameTooLarge(UUID jobId) {
        terminateOnConnectionFailure(jobId, "frame_too_large", "执行端单帧超过上限");
    }

    /**
     * 固定短周期轮询数据库 {@code sweep_interval_seconds}，按到期判定执行兜底清扫
     * （AI UI 详设 3.8 / 4.1）：终态未销毁资源重试、租约过期、长时间 pending / provisioning。
     */
    public void sweepTick() {
        RunnerRuntimeConfig config;
        try {
            config = configService.currentOrNull();
        } catch (RuntimeException e) {
            return;
        }
        if (config == null) {
            return;
        }
        long now = System.currentTimeMillis();
        int interval = Math.max(config.sweepIntervalSeconds(), 1);
        if (now - lastSweepAt < interval * 1000L) {
            return;
        }
        lastSweepAt = now;
        sweep(config);
    }

    private void sweep(RunnerRuntimeConfig config) {
        for (AiRunnerJob job : jobMapper.listTerminalUndestroyed(50)) {
            try {
                lifecycle.destroy(job.getId());
            } catch (RuntimeException ignored) {
                // 单个销毁失败保留 error_msg 由下轮重试
            }
        }
        for (AiRunnerJob job : jobMapper.listLeaseExpired()) {
            onLeaseExpired(job);
        }
        for (AiRunnerJob job : jobMapper.listStaleProvisioning(config.readyTimeoutSeconds(), 50)) {
            onStale(job, "执行端未在时限内就绪");
        }
        for (AiRunnerJob job : jobMapper.listStalePending(config.orphanGraceSeconds(), 50)) {
            onStale(job, "编排任务未启动");
        }
    }

    private void onLeaseExpired(AiRunnerJob job) {
        if (job == null) {
            return;
        }
        sessions.endByJob(job.getId(), "heartbeat_lost");
        lifecycle.fail(job.getId(), "执行端心跳超时");
        terminateTask(job.getTaskId(), job.getExecutionId(),
                ErrorCodeConstants.RUNNER_ORCHESTRATION_FAILED.code(), "heartbeat_lost", "执行端心跳超时");
        sessions.forget(job.getId());
    }

    private void onStale(AiRunnerJob job, String message) {
        if (job == null) {
            return;
        }
        sessions.endByJob(job.getId(), "timeout");
        lifecycle.fail(job.getId(), message);
        terminateTask(job.getTaskId(), job.getExecutionId(),
                ErrorCodeConstants.RUNNER_ORCHESTRATION_FAILED.code(), "orchestration_failed", message);
        sessions.forget(job.getId());
    }

    private void terminateOnConnectionFailure(UUID jobId, String reason, String message) {
        AiRunnerJob job = jobMapper.selectById(jobId);
        if (job == null) {
            return;
        }
        if (lifecycle.isTerminal(job)) {
            lifecycle.destroy(jobId);
            sessions.forget(jobId);
            return;
        }
        lifecycle.fail(jobId, message);
        terminateTask(job.getTaskId(), job.getExecutionId(),
                ErrorCodeConstants.RUNNER_ORCHESTRATION_FAILED.code(), reason, message);
        sessions.endByJob(jobId, "aborted");
        sessions.forget(jobId);
    }

    private void failBeforeRun(UUID taskId, UUID executionId, UUID jobId, String reason, String message) {
        lifecycle.fail(jobId, message);
        terminateTask(taskId, executionId, ErrorCodeConstants.RUNNER_ORCHESTRATION_FAILED.code(), reason, message);
        sessions.forget(jobId);
    }

    private void failAfterProvision(UUID taskId, UUID executionId, UUID jobId, String reason, String message) {
        sessions.endByJob(jobId, "timeout");
        lifecycle.fail(jobId, message);
        terminateTask(taskId, executionId, ErrorCodeConstants.RUNNER_ORCHESTRATION_FAILED.code(), reason, message);
        sessions.forget(jobId);
    }

    private void terminateTask(UUID taskId, UUID executionId, int code, String reason, String message) {
        Map<String, Object> abortMeta = new LinkedHashMap<>();
        abortMeta.put("reason", reason);
        abortMeta.put("unknownCaseIds", java.util.List.of());
        try {
            executionLifecycle.terminateWithAbortMeta(taskId, executionId, code, message, abortMeta);
        } catch (RuntimeException e) {
            log.warn("[RunnerOrchestration][终止批次失败][taskId={}, type={}]", taskId, e.getClass().getSimpleName());
        }
    }

    private boolean isAvailable(RunnerRuntimeConfig config) {
        long now = System.currentTimeMillis();
        String fingerprint = config.orchestrator();
        HealthCache cache = healthCache;
        if (cache != null && cache.expiresAt() > now && cache.fingerprint().equals(fingerprint)) {
            return cache.available();
        }
        RunnerOrchestrator orchestrator = lifecycle.orchestratorOf(config.orchestrator());
        if (orchestrator == null) {
            return false;
        }
        boolean ok;
        try {
            ok = orchestrator.health(config).ok();
        } catch (RuntimeException e) {
            ok = false;
        }
        healthCache = new HealthCache(now + HEALTH_CACHE_TTL_MILLIS, fingerprint, ok);
        return ok;
    }

    private record HealthCache(long expiresAt, String fingerprint, boolean available) {
    }
}
