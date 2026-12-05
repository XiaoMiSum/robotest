package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.model.entity.ai.UiActionLog;
import io.github.xiaomisum.robotest.model.entity.ai.UiScreenshotCleanup;
import io.github.xiaomisum.robotest.repository.ai.UiActionLogMapper;
import io.github.xiaomisum.robotest.repository.ai.UiScreenshotCleanupMapper;
import io.github.xiaomisum.robotest.service.domain.file.S3StorageService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * UI 执行截图生命周期（详设 2.4）：批次终态登记清理任务，verdict 截图保留 30 天、其他动作 7 天；
 * 每日扫描删除到期对象与 24h 前无引用孤儿，删除失败按指数退避重试 3 次后转 failed 等待人工介入。
 */
@Component
public class UiScreenshotCleanupService {

    private static final Logger log = LoggerFactory.getLogger(UiScreenshotCleanupService.class);

    private static final String SCREENSHOT_PREFIX = "ai-ui/";
    private static final int VERDICT_RETENTION_DAYS = 30;
    private static final int ACTION_RETENTION_DAYS = 7;
    private static final int ORPHAN_GRACE_HOURS = 24;
    private static final int MAX_ATTEMPTS = 3;
    private static final int BATCH_LIMIT = 500;

    @Resource
    private UiScreenshotCleanupMapper cleanupMapper;
    @Resource
    private UiActionLogMapper actionLogMapper;
    @Resource
    private S3StorageService storageService;

    /** 批次进入 closed / aborted 后登记，不立即删除证据对象。 */
    public void scheduleForExecution(UUID projectId, UUID executionId) {
        if (executionId == null) {
            return;
        }
        Map<String, Boolean> refs = new LinkedHashMap<>();
        for (UiActionLog row : actionLogMapper.selectScreenshotsByExecution(executionId)) {
            String ref = row.getScreenshotRef();
            if (ref == null || ref.isBlank()) {
                continue;
            }
            refs.merge(ref, "verdict".equals(row.getKind()), Boolean::logicalOr);
        }
        LocalDateTime now = LocalDateTime.now();
        for (Map.Entry<String, Boolean> entry : refs.entrySet()) {
            if (cleanupMapper.existsByRef(entry.getKey())) {
                continue;
            }
            int retentionDays = Boolean.TRUE.equals(entry.getValue())
                    ? VERDICT_RETENTION_DAYS : ACTION_RETENTION_DAYS;
            UiScreenshotCleanup cleanup = new UiScreenshotCleanup();
            cleanup.setProjectId(projectId);
            cleanup.setExecutionId(executionId);
            cleanup.setScreenshotRef(entry.getKey());
            cleanup.setRetentionDays(retentionDays);
            cleanup.setDueAt(now.plusDays(retentionDays));
            cleanup.setStatus("pending");
            cleanup.setAttempts(0);
            cleanupMapper.insert(cleanup);
        }
    }

    @Scheduled(cron = "0 0 4 * * ?")
    public void clean() {
        cleanDue();
        cleanOrphans();
    }

    private void cleanDue() {
        List<UiScreenshotCleanup> due = cleanupMapper.selectDue(LocalDateTime.now(), BATCH_LIMIT);
        for (UiScreenshotCleanup task : due) {
            try {
                storageService.remove(task.getScreenshotRef());
                markSucceeded(task);
            } catch (RuntimeException e) {
                markFailed(task, e);
            }
        }
    }

    private void markSucceeded(UiScreenshotCleanup task) {
        UiScreenshotCleanup update = new UiScreenshotCleanup();
        update.setId(task.getId());
        update.setStatus("succeeded");
        update.setLastError(null);
        update.setNextRetryAt(null);
        cleanupMapper.updateById(update);
    }

    private void markFailed(UiScreenshotCleanup task, RuntimeException error) {
        int attempts = (task.getAttempts() == null ? 0 : task.getAttempts()) + 1;
        String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        UiScreenshotCleanup update = new UiScreenshotCleanup();
        update.setId(task.getId());
        update.setAttempts(attempts);
        update.setLastError(message.length() > 500 ? message.substring(0, 500) : message);
        if (attempts >= MAX_ATTEMPTS) {
            update.setStatus("failed");
            update.setNextRetryAt(null);
            log.error("UI 截图清理连续失败 {} 次，转人工介入 ref={}", attempts, task.getScreenshotRef(), error);
        } else {
            update.setStatus("pending");
            update.setNextRetryAt(LocalDateTime.now().plusHours(1L << (attempts - 1)));
        }
        cleanupMapper.updateById(update);
    }

    private void cleanOrphans() {
        Instant cutoff = Instant.now().minusSeconds(ORPHAN_GRACE_HOURS * 3600L);
        LocalDateTime cutoffTime = LocalDateTime.ofInstant(cutoff, ZoneId.systemDefault());
        int removed = 0;
        try {
            for (S3StorageService.StoredObject object : storageService.list(SCREENSHOT_PREFIX)) {
                if (object.lastModified() == null || object.lastModified().isAfter(cutoff)
                        || cleanupMapper.existsByRef(object.key())
                        || actionLogMapper.existsByScreenshotRef(object.key())) {
                    continue;
                }
                try {
                    storageService.remove(object.key());
                    removed++;
                } catch (RuntimeException e) {
                    log.warn("UI 截图孤儿清理失败 key={}", object.key(), e);
                }
            }
        } catch (RuntimeException e) {
            log.warn("UI 截图孤儿扫描失败，等待下次调度", e);
        }
        if (removed > 0) {
            log.info("UI 截图孤儿清理完成：删除 {} 个对象（早于 {}）", removed, cutoffTime);
        }
    }
}
