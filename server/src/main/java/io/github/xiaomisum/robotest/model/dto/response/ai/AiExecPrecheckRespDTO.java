package io.github.xiaomisum.robotest.model.dto.response.ai;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;
import java.util.UUID;

/**
 * UI 执行发起前只读预检（详设 3.7）。仅提示，不写库、不抢占执行端。
 */
@Data
@Schema(description = "UI 执行发起预检结果")
public class AiExecPrecheckRespDTO {

    @Schema(description = "当前是否可发起；false 时按 blockType 区分硬阻断与可修正阻断")
    private boolean runnable;

    @Schema(description = "阻断原因码：ai_disabled / plan_not_allowed / duplicate_running / no_runner / runner_busy / environment_required / no_plan_cases",
            allowableValues = {"ai_disabled", "plan_not_allowed", "duplicate_running",
                    "no_runner", "runner_busy", "environment_required", "no_plan_cases"})
    private String blockReason;

    @Schema(description = "hard 为弹窗内不可纠正，correctable 为可修正后重检",
            allowableValues = {"hard", "correctable"})
    private String blockType;

    @Schema(description = "可修正动作提示")
    private List<String> correctableActions;

    @Schema(description = "当前计划结构版本，提交时原样回传")
    private String snapshotRevision;

    @Schema(description = "可用发起范围")
    private List<String> scopes;

    private List<ModelOption> models;

    private List<EnvironmentOption> environments;

    private UUID boundEnvironmentId;

    private String boundEnvironmentName;


    private int totalAssociated;

    private int candidateCount;

    private List<CaseItem> cases;

    private Params params;

    private RunnerPrecheckSnapshotDTO runner;

    private Progress progress;

    @Data
    @Schema(description = "可选模型；imageInput 由 capabilities.vision 映射，仅作兼容信息字段，不影响发起与模型调用")
    public static class ModelOption {
        private UUID id;
        private String name;
        // 用包装类型保证线上字段名为 isDefault（原始 boolean 会被序列化成 default，与契约不符）
        private Boolean isDefault;
        private boolean imageInput;
    }

    @Data
    @Schema(description = "项目内可选执行环境（只回名称与标识，不回账号凭据）")
    public static class EnvironmentOption {
        private UUID id;
        private String name;
        // 同上：isDefault 是前端回显默认环境的契约字段名
        private Boolean isDefault;
    }

    @Data
    @Schema(description = "计划关联用例及默认重发候选判定")
    public static class CaseItem {
        private UUID id;
        private String title;
        private String priority;
        private UUID documentId;
        private String lastResult;
        private boolean actionOutcomeUnknown;
    }

    @Data
    @Schema(description = "提交允许的范围与默认参数上限")
    public static class Params {
        private int stepActionLimit;
        private int stepActionLimitMax;
        private int batchActionLimit;
        private int batchActionLimitMax;
        private int batchTokenLimit;
        private int batchTokenLimitMax;
        private int batchCostLimit;
        private int batchCostLimitMax;
        private BudgetFormula budgetFormula;
    }

    @Data
    @Schema(description = "批次上限按用例数计算规则；scope=selected 时前端按实际勾选数重算")
    public static class BudgetFormula {
        private int caseCount;
        private int actionBase;
        private int actionPerCase;
        private int actionAbsoluteMax;
        private int tokenBase;
        private int tokenPerCase;
        private int tokenAbsoluteMax;
        private int costBase;
        private int costPerCase;
        private int costAbsoluteMax;
    }

    @Data
    @Schema(description = "同计划进行中批次提示")
    public static class Progress {
        private UUID runningTaskId;
    }
}
