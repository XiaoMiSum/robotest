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
 * AI 执行端实例注册表（AI UI 详设 2.3）：部署级资源，不归属工作空间。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_runner_instance")
public class AiRunnerInstance extends BaseUuidDO<AiRunnerInstance> {

    private String runnerId;

    /** desktop-hosted / cli */
    private String mode;

    /** 用户绑定实例的 owner；cli 为 null */
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID ownerId;

    /** online / offline；忙闲由 currentTaskId 与租约派生 */
    private String status;

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID currentTaskId;

    private LocalDateTime leaseExpiresAt;

    private Integer capacity;

    private String protocolVersion;

    private LocalDateTime lastHeartbeatAt;
}
