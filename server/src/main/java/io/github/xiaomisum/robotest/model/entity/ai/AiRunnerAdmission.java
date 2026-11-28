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
 * 共享执行端只读准入登记（AI UI 详设 2.1.4）：共享分派前校验的唯一配置事实源。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_runner_admission")
public class AiRunnerAdmission extends BaseUuidDO<AiRunnerAdmission> {

    private String runnerId;

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID environmentId;

    private String credentialAlias;

    private String trustDomain;

    private Boolean readOnlyVerified;

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID verifiedBy;

    private LocalDateTime verifiedAt;

    private LocalDateTime expiresAt;

    private Boolean enabled;
}
