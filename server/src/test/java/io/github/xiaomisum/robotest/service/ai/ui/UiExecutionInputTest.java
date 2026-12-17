package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import org.junit.jupiter.api.Test;
import xyz.migoo.framework.common.exception.ServiceException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ui_execution 输入的显式 scope、冻结默认值与预算上限（详设 3.8）。 */
class UiExecutionInputTest {

    @Test
    void all_scope_rejects_caseIds() {
        Map<String, Object> input = validInput();
        input.put("caseIds", List.of(UUID.randomUUID().toString()));

        ServiceException error = assertThrows(ServiceException.class, () -> UiExecutionInput.parse(input));

        assertEquals(ErrorCodeConstants.FT_SCOPE_INVALID.code(), error.getCode());
    }

    @Test
    void selected_scope_requires_nonEmpty_caseIds() {
        Map<String, Object> input = validInput();
        input.put("scope", "selected");

        ServiceException error = assertThrows(ServiceException.class, () -> UiExecutionInput.parse(input));

        assertEquals(ErrorCodeConstants.FT_NO_CASE_TO_EXECUTE.code(), error.getCode());
    }

    @Test
    void selected_scope_deduplicates_caseIds_and_freezes_defaults() {
        UUID caseId = UUID.randomUUID();
        Map<String, Object> input = validInput();
        input.put("scope", "selected");
        input.put("caseIds", List.of(caseId.toString(), caseId.toString()));

        UiExecutionInput parsed = UiExecutionInput.parse(input);
        Map<String, Object> frozen = parsed.resolve(1).toInputMap();

        assertEquals(List.of(caseId.toString()), frozen.get("caseIds"));
        assertEquals(50, frozen.get("stepActionLimit"));
        assertEquals(500, frozen.get("batchActionLimit"));
        assertEquals(3_000_000, frozen.get("batchTokenLimit"));
        assertEquals(50, frozen.get("batchCostLimit"));
        assertFalse(frozen.containsKey("frozen"));
    }

    @Test
    void batch_limits_scale_with_case_count_and_cap_at_absolute_max() {
        // 500 是最低保障，超过 5 条后按每用例 100 / 600,000 / 10 线性放大，20 条以上触顶
        assertEquals(500, UiExecutionInput.batchActionLimitFor(1));
        assertEquals(500, UiExecutionInput.batchActionLimitFor(5));
        assertEquals(1_200, UiExecutionInput.batchActionLimitFor(12));
        assertEquals(2_000, UiExecutionInput.batchActionLimitFor(20));
        assertEquals(2_000, UiExecutionInput.batchActionLimitFor(30));
        assertEquals(3_000_000, UiExecutionInput.batchTokenLimitFor(1));
        assertEquals(7_200_000, UiExecutionInput.batchTokenLimitFor(12));
        assertEquals(12_000_000, UiExecutionInput.batchTokenLimitFor(20));
        assertEquals(50, UiExecutionInput.batchCostLimitFor(1));
        assertEquals(120, UiExecutionInput.batchCostLimitFor(12));
        assertEquals(200, UiExecutionInput.batchCostLimitFor(30));
    }

    @Test
    void blank_batch_limits_take_computed_values() {
        Map<String, Object> input = validInput();
        input.put("batchActionLimit", "");
        input.put("batchTokenLimit", null);
        // 未提供 batchCostLimit

        UiExecutionInput resolved = UiExecutionInput.parse(input).resolve(12);

        assertEquals(1_200, resolved.batchActionLimit());
        assertEquals(7_200_000, resolved.batchTokenLimit());
        assertEquals(120, resolved.batchCostLimit());
    }

    @Test
    void explicit_batch_limits_allow_only_lowering() {
        Map<String, Object> input = validInput();
        input.put("batchActionLimit", 800);
        input.put("batchTokenLimit", 4_000_000);
        input.put("batchCostLimit", 100);

        UiExecutionInput resolved = UiExecutionInput.parse(input).resolve(12);

        assertEquals(800, resolved.batchActionLimit());
        assertEquals(4_000_000, resolved.batchTokenLimit());
        assertEquals(100, resolved.batchCostLimit());
    }

    @Test
    void batch_limit_above_case_count_upper_bound_is_rejected() {
        Map<String, Object> input = validInput();
        input.put("batchActionLimit", 501);

        UiExecutionInput parsed = UiExecutionInput.parse(input);
        ServiceException error = assertThrows(ServiceException.class, () -> parsed.resolve(1));

        assertEquals(ErrorCodeConstants.FT_BUDGET_LIMIT_INVALID.code(), error.getCode());
    }

    @Test
    void batch_limit_above_absolute_max_is_rejected() {
        Map<String, Object> input = validInput();
        input.put("batchActionLimit", 2001);

        ServiceException error = assertThrows(ServiceException.class, () -> UiExecutionInput.parse(input));

        assertEquals(ErrorCodeConstants.FT_BUDGET_LIMIT_INVALID.code(), error.getCode());
    }

    @Test
    void budget_defaults_scaleWith_caseCount() {
        Map<String, Object> budget = UiExecutionInput.parse(validInput()).budgetDefaults(3);

        assertEquals(580, budget.get("maxSteps"));
        assertEquals(3_000_000, budget.get("maxTokens"));
        assertEquals(50, budget.get("maxCost"));
        assertTrue(((Number) budget.get("maxSteps")).intValue() > 500);

        // maxSteps 按最终（已解析）批次上限推导，不再固定加 500
        Map<String, Object> large = UiExecutionInput.parse(validInput()).budgetDefaults(12);
        assertEquals(1_200 + 12 * 10 + 50, large.get("maxSteps"));
        assertEquals(7_200_000, large.get("maxTokens"));
        assertEquals(120, large.get("maxCost"));
    }

    private static Map<String, Object> validInput() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("planId", UUID.randomUUID().toString());
        input.put("scope", "all");
        input.put("snapshotRevision", "s-test");
        input.put("environmentId", UUID.randomUUID().toString());
        return input;
    }
}
