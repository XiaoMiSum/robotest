package io.github.xiaomisum.robotest.service.runner;

import java.util.UUID;

/**
 * 执行端统一编排抽象（AI UI 详设 4.1）：业务层只依赖本接口，按数据库配置 orchestrator 切换实现。
 */
public interface RunnerOrchestrator {

    /** docker / kubernetes */
    String type();

    /**
     * 创建一次性 Runner 资源并返回资源引用（docker:&lt;containerId&gt; / kubernetes:&lt;namespace&gt;/&lt;jobName&gt;）。
     * 创建失败抛出 {@link RunnerOrchestrationException}，已创建的资源由调用方通过引用回收。
     */
    String provision(RunnerRuntimeConfig config, ProvisionSpec spec);

    /**
     * 幂等销毁资源：资源不存在视为成功；失败抛 {@link RunnerOrchestrationException} 由清扫重试。
     */
    void destroy(RunnerRuntimeConfig config, String resourceRef);

    /** 只读连接探测（连接测试与预检可用性判定），不创建/修改资源。 */
    HealthResult health(RunnerRuntimeConfig config);

    /** 编排侧容量信息（运行数由服务端按 ai_runner_job 汇总）。 */
    Capacity capacity(RunnerRuntimeConfig config);

    record ProvisionSpec(UUID jobId, UUID taskId, UUID executionId, String taskToken) {
    }

    record HealthResult(boolean ok, String message, long latencyMs) {
    }

    record Capacity(int maxConcurrent, int running, int available) {
    }
}
