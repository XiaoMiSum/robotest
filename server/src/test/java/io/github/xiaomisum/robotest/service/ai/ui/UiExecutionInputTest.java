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
        Map<String, Object> frozen = parsed.toInputMap();

        assertEquals(List.of(caseId.toString()), frozen.get("caseIds"));
        assertEquals(50, frozen.get("stepActionLimit"));
        assertEquals(500, frozen.get("batchActionLimit"));
        assertEquals(3_000_000, frozen.get("batchTokenLimit"));
        assertEquals(50, frozen.get("batchCostLimit"));
        assertFalse(frozen.containsKey("frozen"));
    }

    @Test
    void budget_above_limit_is_rejected() {
        Map<String, Object> input = validInput();
        input.put("batchActionLimit", 501);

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
