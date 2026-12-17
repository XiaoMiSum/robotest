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
    /** 批次上限的基础保障与安全阀：动作数按用例数线性放大，最高 2000（约等于 4 小时可执行量）。 */
    public static final int BATCH_ACTION_MIN = 500;
    public static final int BATCH_ACTION_PER_CASE = 100;
    public static final int BATCH_ACTION_MAX = 2000;
    public static final int TOKEN_MIN = 3_000_000;
    public static final int TOKEN_PER_CASE = 600_000;
    public static final int TOKEN_MAX = 12_000_000;
    public static final int COST_MIN = 50;
    public static final int COST_PER_CASE = 10;
    public static final int COST_MAX = 200;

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
                boundedInt(source.get("stepActionLimit"), STEP_ACTION_MAX / 4, STEP_ACTION_MAX),
                boundedInt(source.get("batchActionLimit"), 0, BATCH_ACTION_MAX),
                boundedInt(source.get("batchTokenLimit"), 0, TOKEN_MAX),
                boundedInt(source.get("batchCostLimit"), 0, COST_MAX));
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

    /**
     * 按实际执行用例数把请求值解析为最终批次上限：留空取计算值，显式值只允许下调。
     * 解析在用例范围确定后调用，保证 scope=all / selected 都按真实用例数计算。
     */
    public UiExecutionInput resolve(int caseCount) {
        return new UiExecutionInput(planId, scope, snapshotRevision, caseIds, environmentId, modelId,
                stepActionLimit,
                resolveLimit(batchActionLimit, batchActionLimitFor(caseCount)),
                resolveLimit(batchTokenLimit, batchTokenLimitFor(caseCount)),
                resolveLimit(batchCostLimit, batchCostLimitFor(caseCount)));
    }

    public static int batchActionLimitFor(int caseCount) {
        return scaledLimit(caseCount, BATCH_ACTION_MIN, BATCH_ACTION_PER_CASE, BATCH_ACTION_MAX);
    }

    public static int batchTokenLimitFor(int caseCount) {
        return scaledLimit(caseCount, TOKEN_MIN, TOKEN_PER_CASE, TOKEN_MAX);
    }

    public static int batchCostLimitFor(int caseCount) {
        return scaledLimit(caseCount, COST_MIN, COST_PER_CASE, COST_MAX);
    }

    /** 专用预算 profile（详设 3.8）：步级 / 批次上限按冻结用例数放大，通用三维不低于批次上限。 */
    public Map<String, Object> budgetDefaults(int caseCount) {
        UiExecutionInput effective = resolve(caseCount);
        Map<String, Object> budget = new LinkedHashMap<>();
        budget.put("maxSteps", effective.batchActionLimit() + caseCount * 10 + 50);
        budget.put("maxTokens", Math.max(effective.batchTokenLimit(), 200_000));
        budget.put("maxCost", Math.max(effective.batchCostLimit(), 5));
        return budget;
    }

    private static int resolveLimit(int requested, int upper) {
        if (requested == 0) {
            return upper;
        }
        if (requested > upper) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_BUDGET_LIMIT_INVALID);
        }
        return requested;
    }

    private static int scaledLimit(int caseCount, int base, int perCase, int max) {
        long scaled = Math.max((long) base, (long) caseCount * perCase);
        return (int) Math.min((long) max, scaled);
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

    /** 上限类输入允许留空（取 defaultValue，批次三维为 0 表示交由 resolve 按用例数计算），非正数或超安全阀一律非法。 */
    private static int boundedInt(Object raw, int defaultValue, int max) {
        if (raw == null || String.valueOf(raw).isBlank()) {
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
