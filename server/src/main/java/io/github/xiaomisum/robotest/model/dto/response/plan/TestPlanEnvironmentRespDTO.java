package io.github.xiaomisum.robotest.model.dto.response.plan;

import lombok.Data;

import java.util.UUID;

/** 计划执行环境展示：新绑定 + 历史自由文本只读回显，不自动匹配环境实体 */
@Data
public class TestPlanEnvironmentRespDTO {

    private UUID environmentId;

    /** 关联不上（环境已删除）时为 null，由前端展示「已删除环境」 */
    private String environmentName;

    private String legacyEnvironmentText;
}
