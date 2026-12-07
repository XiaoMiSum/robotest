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
 * AI 判定人工抽样复核（详设 2.1.6、3.10.1、4.3）：批次进入 closed / aborted 时按 ≥10% 抽样登记待复核行；
 * 复核结论只留痕并计入评测，不覆盖 AI 判定、执行记录与快照状态。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ui_verdict_review", autoResultMap = true)
public class UiVerdictReview extends BaseUuidDO<UiVerdictReview> {

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID projectId;
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID taskId;
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID executionId;
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID recordId;
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID snapshotNodeId;

    private Integer caseSort;
    private String aiResult;
    private String aiNote;
    private String screenshotRef;

    /** consistent / inconsistent；为空表示待复核 */
    private String reviewResult;
    private String reviewNote;
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID reviewerId;
    private LocalDateTime reviewedAt;
}
