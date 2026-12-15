package io.github.xiaomisum.robotest.model.entity.ai;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.Jackson3TypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;
import xyz.migoo.framework.mybatis.core.dataobject.BaseUuidDO;
import xyz.migoo.framework.mybatis.core.handler.UUIDTypeHandler;

import java.util.Map;
import java.util.UUID;

/** UI 执行动作明细（详设 2.5）：追加式事实源，轨迹与判定证据均引用这里的 seq。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ui_action_log", autoResultMap = true)
public class UiActionLog extends BaseUuidDO<UiActionLog> {

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID projectId;
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID taskId;
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID executionId;
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID planId;
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID snapshotNodeId;

    private Integer caseSort;
    private String phase;
    private Integer seq;
    private String kind;
    private String action;
    private String targetRef;

    @TableField(typeHandler = Jackson3TypeHandler.class)
    private Map<String, Object> params;
    private String actionText;
    private String reasonCode;
    private String observationDigest;
    @TableField(typeHandler = Jackson3TypeHandler.class)
    private Map<String, Object> observation;
    private String screenshotRef;
    private Integer tokensIn;
    private Integer tokensOut;
}
