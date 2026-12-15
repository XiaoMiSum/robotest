package io.github.xiaomisum.robotest.model.dto.response.ai;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * UI 执行动作明细行（功能测试分册 09 3.10）：ui_action_log 为唯一事实源，
 * observation 仅失败动作与判定行展开，其余行为 null。
 */
@Data
public class AiActionLogRespDTO {

    private UUID id;
    private UUID executionId;
    private UUID snapshotNodeId;
    private Integer caseSort;
    /** 用例标题取执行冻结快照，供轨迹按用例分组展示；快照缺失时为 null */
    private String caseTitle;
    private String phase;
    private Integer seq;
    private String kind;
    private String action;
    private String targetRef;

    /** 占位符原文；evaluate 为 JS 源码逐字 */
    private Map<String, Object> params;
    /** 动作的自然语言描述；存量行为 null，前端按 action + params 降级推导 */
    private String actionText;
    private String reasonCode;
    private String observationDigest;
    private Map<String, Object> observation;
    private String screenshotRef;
    private Integer tokensIn;
    private Integer tokensOut;
    private LocalDateTime createdAt;
}
