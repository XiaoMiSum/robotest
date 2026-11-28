package io.github.xiaomisum.robotest.model.entity.plan;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.Jackson3TypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;
import xyz.migoo.framework.mybatis.core.dataobject.BaseUuidDO;
import xyz.migoo.framework.mybatis.core.handler.UUIDTypeHandler;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ft_plan", autoResultMap = true)
public class TestPlan extends BaseUuidDO<TestPlan> {

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID projectId;
    private String name;
    private String description;
    private String status;
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID executorId;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    /** 历史自由文本，只读保留、不接收写入 */
    private String environment;
    /** 新绑定环境（逻辑外键 → ft_environment.id） */
    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID environmentId;
    @TableField(typeHandler = Jackson3TypeHandler.class)
    private List<UUID> requirementIds;
    private LocalDateTime snapshotSyncedAt;
}
