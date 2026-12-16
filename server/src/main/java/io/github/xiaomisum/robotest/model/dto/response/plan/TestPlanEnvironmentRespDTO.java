package io.github.xiaomisum.robotest.model.dto.response.plan;

import lombok.Data;

import java.util.UUID;

/** 计划执行环境展示：绑定 ft_environment，不再回显历史自由文本 */
@Data
public class TestPlanEnvironmentRespDTO {

    private UUID environmentId;

    /** 关联不上（环境已删除）时为 null，由前端展示「已删除环境」 */
    private String environmentName;
}
