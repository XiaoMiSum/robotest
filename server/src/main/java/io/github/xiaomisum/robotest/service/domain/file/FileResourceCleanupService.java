package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.file.FileResource;
import io.github.xiaomisum.robotest.repository.file.FileResourceMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.exception.ServiceException;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 文件资源清理闭环（文件管理详设 5.3）：每日回收超时未确认的 pending / uploading 行。
 * <p>客户端中断（页面关闭、Runner 容器被销毁等）会留下未确认的上传意向，其对象可能根本未落盘；
 * 这类行既不满足下载条件也无业务引用，按 pending-ttl-hours 超时后中止分片、删除对象并逻辑删行。
 */
@Slf4j
@Component
public class FileResourceCleanupService {

    private static final int BATCH_LIMIT = 500;

    @Resource
    private FileResourceMapper fileResourceMapper;
    @Resource
    private FileResourceService fileResourceService;

    @Value("${robotest.file.pending-ttl-hours:24}")
    private long pendingTtlHours;

    @Scheduled(cron = "0 30 4 * * ?")
    public void cleanExpiredUploads() {
        int removed = reapExpired(LocalDateTime.now());
        if (removed > 0) {
            log.info("文件待上传超时清理完成：回收 {} 个未确认文件资源", removed);
        }
    }

    /** 回收创建时间早于 now - pending-ttl-hours 的 pending / uploading 行；返回成功处理数（包级可见便于单测）。 */
    int reapExpired(LocalDateTime now) {
        LocalDateTime cutoff = now.minusHours(pendingTtlHours);
        List<FileResource> candidates = fileResourceMapper.listExpiredUnfinished(cutoff, BATCH_LIMIT);
        int removed = 0;
        for (FileResource row : candidates) {
            try {
                fileResourceService.delete(row.getId());
                removed++;
            } catch (ServiceException e) {
                // 已被并发删除视为回收成功，避免同一批反复重试
                if (ErrorCodeConstants.FILE_NOT_FOUND.code().equals(e.getCode())) {
                    removed++;
                } else {
                    log.warn("文件待上传超时清理失败 id={} status={}", row.getId(), row.getStatus(), e);
                }
            } catch (RuntimeException e) {
                log.warn("文件待上传超时清理失败 id={} status={}", row.getId(), row.getStatus(), e);
            }
        }
        return removed;
    }
}
