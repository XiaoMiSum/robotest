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
 * AI 执行端一次性编排任务（AI UI 详设 2.3）：执行级内部记录，不归属工作空间，
 * 仅由任务处理器与编排/清扫链路按 task_id / execution_id 读写，不提供直接查询接口。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_runner_job")
public class AiRunnerJob extends BaseUuidDO<AiRunnerJob> {

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID taskId;

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID executionId;

    /** docker / kubernetes：提交事务内固化，终态按该类型销毁资源 */
    private String orchestrator;

    /** docker:<containerId> / kubernetes:<namespace>/<jobName> */
    private String resourceRef;

    /** pending / provisioning / running / finished / failed / cancelled */
    private String status;

    private LocalDateTime leaseExpiresAt;

    private LocalDateTime lastHeartbeatAt;

    private LocalDateTime destroyedAt;

    private String errorMsg;
}
