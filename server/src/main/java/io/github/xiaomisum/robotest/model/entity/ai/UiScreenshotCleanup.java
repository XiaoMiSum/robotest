package io.github.xiaomisum.robotest.model.entity.ai;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import xyz.migoo.framework.mybatis.core.dataobject.BaseUuidDO;
import xyz.migoo.framework.mybatis.core.handler.UUIDTypeHandler;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * UI 执行截图清理任务（详设 2.1.5、2.4）：批次终态登记，按保留期删除对象；
 * 失败按指数退避重试，超过上限转 failed 等待人工介入。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ui_screenshot_cleanup", autoResultMap = true)
public class UiScreenshotCleanup extends BaseUuidDO<UiScreenshotCleanup> {

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID projectId;
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID executionId;

    private String screenshotRef;
    private Integer retentionDays;
    private LocalDateTime dueAt;

    /** pending / succeeded / failed */
    private String status;
    private Integer attempts;
    private String lastError;
    private LocalDateTime nextRetryAt;
}
