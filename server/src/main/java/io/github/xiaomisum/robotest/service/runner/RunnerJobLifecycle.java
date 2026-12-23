package io.github.xiaomisum.robotest.service.runner;

import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerJob;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerJobMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * 编排任务状态推进与资源销毁（AI UI 详设 2.3、4.1）。
 * <p>终态与销毁解耦：状态条件写以先到者为准，销毁按 {@code destroyed_at} 幂等，失败记 {@code error_msg}
 * 由定时清扫重试。资源销毁按 {@code ai_runner_job.orchestrator} 固化的类型选择实现，保存或切换配置
 * 不终止进行中批次。
 */
@Slf4j
@Component
public class RunnerJobLifecycle {

    private final AiRunnerJobMapper jobMapper;
    private final AiRunnerConfigService configService;
    private final List<RunnerOrchestrator> orchestrators;

    public RunnerJobLifecycle(AiRunnerJobMapper jobMapper, AiRunnerConfigService configService,
                              List<RunnerOrchestrator> orchestrators) {
        this.jobMapper = jobMapper;
        this.configService = configService;
        this.orchestrators = orchestrators == null ? List.of() : orchestrators;
    }

    public boolean markProvisioning(UUID jobId, String resourceRef) {
        return jobMapper.markProvisioning(jobId, resourceRef);
    }

    public boolean markRunning(UUID jobId, int leaseSeconds) {
        return jobMapper.markRunning(jobId, leaseSeconds);
    }

    public boolean isTerminal(AiRunnerJob job) {
        return job.getStatus() != null && !RunnerConstantsHolder.NON_TERMINAL.contains(job.getStatus());
    }

    public void finish(UUID jobId) {
        jobMapper.markFinished(jobId);
        destroy(jobId);
    }

    public void fail(UUID jobId, String errorMsg) {
        jobMapper.markFailed(jobId, errorMsg);
        destroy(jobId);
    }

    public void cancel(UUID jobId) {
        jobMapper.markCancelled(jobId);
        destroy(jobId);
    }

    /** 幂等销毁资源；无资源引用或已销毁直接返回，配置缺失或销毁失败记 error_msg 待清扫重试。 */
    public void destroy(UUID jobId) {
        AiRunnerJob job = jobMapper.selectById(jobId);
        if (job == null || job.getResourceRef() == null || job.getResourceRef().isBlank()
                || job.getDestroyedAt() != null) {
            return;
        }
        RunnerOrchestrator orchestrator = orchestratorOf(job.getOrchestrator());
        RunnerRuntimeConfig config = configService.currentOrNull();
        if (orchestrator == null || config == null) {
            jobMapper.updateErrorMsg(jobId, "编排配置不可用，销毁待重试");
            return;
        }
        try {
            orchestrator.destroy(config, job.getResourceRef());
            jobMapper.markDestroyed(jobId);
        } catch (RunnerOrchestrationException e) {
            log.warn("[RunnerJobLifecycle][销毁失败][jobId={}, reason={}]", jobId, e.getMessage());
            jobMapper.updateErrorMsg(jobId, e.getMessage());
        } catch (RuntimeException e) {
            jobMapper.updateErrorMsg(jobId, "销毁异常：" + e.getClass().getSimpleName());
        }
    }

    public RunnerOrchestrator orchestratorOf(String type) {
        for (RunnerOrchestrator orchestrator : orchestrators) {
            if (orchestrator.type().equals(type)) {
                return orchestrator;
            }
        }
        return null;
    }

    private static final class RunnerConstantsHolder {
        private static final java.util.Set<String> NON_TERMINAL = java.util.Set.of("pending", "provisioning", "running");
    }
}
