package io.github.xiaomisum.robotest.repository.ai;

import io.github.xiaomisum.robotest.model.entity.ai.UiScreenshotCleanup;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public interface UiScreenshotCleanupMapper extends BaseMapperX<UiScreenshotCleanup> {

    default boolean existsByRef(String screenshotRef) {
        return selectCount(new LambdaQueryWrapperX<UiScreenshotCleanup>()
                .eq(UiScreenshotCleanup::getScreenshotRef, screenshotRef)) > 0;
    }

    /** 每日扫描到期任务：待清理且已过保留期，并且未被退避窗口挡住。 */
    default List<UiScreenshotCleanup> selectDue(LocalDateTime now, int limit) {
        return selectList(new LambdaQueryWrapperX<UiScreenshotCleanup>()
                .in(UiScreenshotCleanup::getStatus, List.of("pending", "failed"))
                .le(UiScreenshotCleanup::getDueAt, now)
                .and(wrapper -> wrapper.isNull(UiScreenshotCleanup::getNextRetryAt)
                        .or().le(UiScreenshotCleanup::getNextRetryAt, now))
                .orderByAsc(UiScreenshotCleanup::getDueAt)
                .last("LIMIT " + limit));
    }

    default List<UiScreenshotCleanup> selectByExecution(UUID executionId) {
        return selectList(new LambdaQueryWrapperX<UiScreenshotCleanup>()
                .eq(UiScreenshotCleanup::getExecutionId, executionId));
    }
}
