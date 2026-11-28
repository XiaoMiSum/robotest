package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import xyz.migoo.framework.common.exception.ErrorCode;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * ui_execution 输入的类型化解析（详设 3.8）：服务端只认显式 scope，
 * all 不接受 caseIds，selected 必须有非空 caseIds。
 */
public record UiExecutionInput(UUID planId, String scope, String snapshotRevision,
                               List<UUID> caseIds, UUID environmentId, UUID modelId,
                               int stepActionLimit, int batchActionLimit,
                               int batchTokenLimit, int batchCostLimit) {

    public static final int STEP_ACTION_MAX = 200;
    public static final int BATCH_ACTION_MAX = 500;
    public static final int TOKEN_MAX = 3_000_000;
    public static final int COST_MAX = 50;

    public static UiExecutionInput parse(Map<String, Object> input) {
        Map<String, Object> source = input == null ? Map.of() : input;
        UUID planId = uuid(source.get("planId"), ErrorCodeConstants.TEST_PLAN_NOT_FOUND);
        String scope = text(source.get("scope"));
        boolean hasCaseIds = source.containsKey("caseIds") && source.get("caseIds") != null;
        if (!"all".equals(scope) && !"selected".equals(scope)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_SCOPE_INVALID);
        }
        if ("all".equals(scope) && hasCaseIds) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_SCOPE_INVALID);
        }
        List<UUID> caseIds = List.of();
        if ("selected".equals(scope)) {
            if (!hasCaseIds || !(source.get("caseIds") instanceof List<?> raw) || raw.isEmpty()) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_NO_CASE_TO_EXECUTE);
            }
            Set<UUID> distinct = new LinkedHashSet<>();
            for (Object element : raw) {
                distinct.add(uuid(element, ErrorCodeConstants.FT_CASE_NOT_IN_PLAN));
            }
            caseIds = new ArrayList<>(distinct);
        }
        String revision = text(source.get("snapshotRevision"));
        if (revision == null || revision.isBlank()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_SNAPSHOT_REVISION_MISMATCH);
        }
        UUID environmentId = uuid(source.get("environmentId"), ErrorCodeConstants.FT_ENV_NOT_IN_PROJECT);
        UUID modelId = source.get("modelId") == null ? null
                : uuid(source.get("modelId"), ErrorCodeConstants.FT_MODEL_UNAVAILABLE);
        return new UiExecutionInput(planId, scope, revision, caseIds, environmentId, modelId,
                boundedInt(source.get("stepActionLimit"), 50, STEP_ACTION_MAX),
                boundedInt(source.get("batchActionLimit"), BATCH_ACTION_MAX, BATCH_ACTION_MAX),
                boundedInt(source.get("batchTokenLimit"), TOKEN_MAX, TOKEN_MAX),
                boundedInt(source.get("batchCostLimit"), COST_MAX, COST_MAX));
    }

    /** 默认值与请求值都写入 input：执行期只从冻结值读取，不再依赖请求默认值。 */
    public Map<String, Object> toInputMap() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("planId", planId == null ? null : planId.toString());
        result.put("scope", scope);
        result.put("snapshotRevision", snapshotRevision);
        result.put("environmentId", environmentId == null ? null : environmentId.toString());
        result.put("modelId", modelId == null ? null : modelId.toString());
        result.put("stepActionLimit", stepActionLimit);
        result.put("batchActionLimit", batchActionLimit);
        result.put("batchTokenLimit", batchTokenLimit);
        result.put("batchCostLimit", batchCostLimit);
        if ("selected".equals(scope)) {
            result.put("caseIds", caseIds.stream().map(UUID::toString).toList());
        }
        return result;
    }

    /** 专用预算 profile（详设 3.8）：步级 / 批次上限按冻结用例数放大，通用三维不低于批次上限。 */
    public Map<String, Object> budgetDefaults(int caseCount) {
        Map<String, Object> budget = new LinkedHashMap<>();
        budget.put("maxSteps", batchActionLimit + caseCount * 10 + 50);
        budget.put("maxTokens", Math.max(batchTokenLimit, 200_000));
        budget.put("maxCost", Math.max(batchCostLimit, 5));
        return budget;
    }

    private static String text(Object raw) {
        return raw == null ? null : String.valueOf(raw).trim();
    }

    private static UUID uuid(Object raw, ErrorCode code) {
        if (raw == null) {
            throw ServiceExceptionUtil.get(code);
        }
        try {
            return UUID.fromString(String.valueOf(raw).trim());
        } catch (IllegalArgumentException e) {
            throw ServiceExceptionUtil.get(code);
        }
    }

    private static int boundedInt(Object raw, int defaultValue, int max) {
        if (raw == null) {
            return defaultValue;
        }
        int value;
        try {
            value = Integer.parseInt(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_BUDGET_LIMIT_INVALID);
        }
        if (value <= 0 || value > max) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_BUDGET_LIMIT_INVALID);
        }
        return value;
    }
}
