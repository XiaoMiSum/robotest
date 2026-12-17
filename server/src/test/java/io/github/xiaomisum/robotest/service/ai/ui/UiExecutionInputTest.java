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

/** ui_execution 输入的显式 scope 与步级上限（详设 3.8）；批次不设总量上限。 */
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

        Map<String, Object> frozen = UiExecutionInput.parse(input).toInputMap();

        assertEquals(List.of(caseId.toString()), frozen.get("caseIds"));
        assertEquals(50, frozen.get("stepActionLimit"));
        assertFalse(frozen.containsKey("batchActionLimit"));
        assertFalse(frozen.containsKey("frozen"));
    }

    @Test
    void historical_batch_limits_are_ignored() {
        Map<String, Object> input = validInput();
        input.put("batchActionLimit", 800);
        input.put("batchTokenLimit", 4_000_000);
        input.put("batchCostLimit", 100);

        Map<String, Object> frozen = UiExecutionInput.parse(input).toInputMap();

        assertFalse(frozen.containsKey("batchActionLimit"));
        assertFalse(frozen.containsKey("batchTokenLimit"));
        assertFalse(frozen.containsKey("batchCostLimit"));
    }

    @Test
    void step_limit_above_max_is_rejected() {
        Map<String, Object> input = validInput();
        input.put("stepActionLimit", UiExecutionInput.STEP_ACTION_MAX + 1);

        ServiceException error = assertThrows(ServiceException.class, () -> UiExecutionInput.parse(input));

        assertEquals(ErrorCodeConstants.FT_BUDGET_LIMIT_INVALID.code(), error.getCode());
    }

    @Test
    void non_numeric_step_limit_is_rejected() {
        Map<String, Object> input = validInput();
        input.put("stepActionLimit", "abc");

        ServiceException error = assertThrows(ServiceException.class, () -> UiExecutionInput.parse(input));

        assertEquals(ErrorCodeConstants.FT_BUDGET_LIMIT_INVALID.code(), error.getCode());
    }

    @Test
    void blank_step_limit_takes_default() {
        Map<String, Object> input = validInput();
        input.put("stepActionLimit", "");

        assertEquals(50, UiExecutionInput.parse(input).stepActionLimit());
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
