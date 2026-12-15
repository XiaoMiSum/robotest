package io.github.xiaomisum.robotest.service.websocket.runner;

import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Runner 心跳失活与租约过期清扫（AI UI 详设 3.8、4.1）。
 * <p>只回收实例占用并返回被释放的 taskId；批次终态落存属于 WP-5，本包不改写任务表。
 */
@Component
public class RunnerSweeper {

    private static final Logger log = LoggerFactory.getLogger(RunnerSweeper.class);

    @Resource
    private RunnerInstanceService service;
    @Resource
    private RunnerShutdownGuard shutdownGuard;

    @Scheduled(fixedDelayString = "${robotest.runner.sweep-interval-ms:15000}")
    public void sweep() {
        if (shutdownGuard.isShuttingDown()) {
            // 关闭窗口内连接池可能已关闭，定时清扫与 Web 容器销毁存在竞态
            return;
        }
        try {
            List<UUID> released = service.sweep();
            if (!released.isEmpty()) {
                log.warn("[RunnerSweeper][回收过期租约][tasks={}]", released.size());
            }
        } catch (RuntimeException ex) {
            log.error("[RunnerSweeper][清扫失败]", ex);
        }
    }
}
