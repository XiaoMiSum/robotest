package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.service.runner.RunnerOrchestrationService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 编排任务定时清扫驱动（AI UI 详设 3.8、4.1）。
 * <p>按固定短周期轮询数据库 {@code sweep_interval_seconds} 判定到期再执行兜底清扫（终态未销毁资源、
 * 租约过期、长时间未启动），不读取部署配置文件里的周期。
 */
@Component
public class RunnerSweeper {

    private static final Logger log = LoggerFactory.getLogger(RunnerSweeper.class);

    @Resource
    private RunnerOrchestrationService orchestration;
    @Resource
    private RunnerShutdownGuard shutdownGuard;

    @Scheduled(fixedDelay = 5000)
    public void sweep() {
        if (shutdownGuard.isShuttingDown()) {
            // 关闭窗口内数据源可能已关闭，清扫与 Web 容器销毁存在竞态
            return;
        }
        try {
            orchestration.sweepTick();
        } catch (RuntimeException ex) {
            log.error("[RunnerSweeper][清扫失败]", ex);
        }
    }
}
