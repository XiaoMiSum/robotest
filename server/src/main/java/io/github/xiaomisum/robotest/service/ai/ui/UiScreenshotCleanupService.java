package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.UiActionLog;
import io.github.xiaomisum.robotest.model.entity.ai.UiScreenshotCleanup;
import io.github.xiaomisum.robotest.model.entity.file.FileResource;
import io.github.xiaomisum.robotest.repository.ai.UiActionLogMapper;
import io.github.xiaomisum.robotest.repository.ai.UiScreenshotCleanupMapper;
import io.github.xiaomisum.robotest.repository.file.FileResourceMapper;
import io.github.xiaomisum.robotest.service.domain.file.FileResourceService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.time.LocalDateTime;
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

    /** Runner 上传截图使用固定文件名，使通用文件域中的截图可被孤儿扫描识别（详设 3.3.2）。 */
    private static final String SCREENSHOT_FILE_NAME = "ai-ui-screenshot.png";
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
    private FileResourceMapper fileResourceMapper;
    @Resource
    private FileResourceService fileResourceService;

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
            UUID fileId = parseFileId(task.getScreenshotRef());
            if (fileId == null) {
                // 历史对象 key 引用无法映射到文件资源，直接终结，避免无限重试。
                markSucceeded(task);
                continue;
            }
            try {
                fileResourceService.delete(fileId);
                markSucceeded(task);
            } catch (ServiceException e) {
                // 已被删除视为清理成功，避免历史任务反复重试。
                if (ErrorCodeConstants.FILE_NOT_FOUND.code().equals(e.getCode())) {
                    markSucceeded(task);
                } else {
                    markFailed(task, e);
                }
            } catch (RuntimeException e) {
                markFailed(task, e);
            }
        }
    }

    private static UUID parseFileId(String ref) {
        try {
            return UUID.fromString(ref);
        } catch (RuntimeException e) {
            return null;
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
        LocalDateTime cutoff = LocalDateTime.now().minusHours(ORPHAN_GRACE_HOURS);
        int removed = 0;
        try {
            List<FileResource> candidates = fileResourceMapper.selectList(new LambdaQueryWrapperX<FileResource>()
                    .eq(FileResource::getFileName, SCREENSHOT_FILE_NAME)
                    .lt(FileResource::getCreatedAt, cutoff)
                    .last("LIMIT " + BATCH_LIMIT));
            for (FileResource file : candidates) {
                String ref = file.getId().toString();
                if (cleanupMapper.existsByRef(ref) || actionLogMapper.existsByScreenshotRef(ref)) {
                    continue;
                }
                try {
                    fileResourceService.delete(file.getId());
                    removed++;
                } catch (ServiceException e) {
                    if (!ErrorCodeConstants.FILE_NOT_FOUND.code().equals(e.getCode())) {
                        log.warn("UI 截图孤儿清理失败 ref={}", ref, e);
                    }
                } catch (RuntimeException e) {
                    log.warn("UI 截图孤儿清理失败 ref={}", ref, e);
                }
            }
        } catch (RuntimeException e) {
            log.warn("UI 截图孤儿扫描失败，等待下次调度", e);
        }
        if (removed > 0) {
            log.info("UI 截图孤儿清理完成：删除 {} 个文件资源（早于 {}）", removed, cutoff);
        }
    }
}
