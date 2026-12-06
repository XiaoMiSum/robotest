package io.github.xiaomisum.robotest.service.websocket.runner;

import org.junit.jupiter.api.Test;
import xyz.migoo.framework.common.util.JsonUtils;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RunnerActionResultTest {

    @Test
    void actionResultBindsBudgetSeqAndKeepsObservation() {
        var payload = JsonUtils.valueToTree(Map.of("budgetSeq", 4, "ok", true, "stale", false,
                "observation", Map.of("title", "登录页", "seq", 2)));
        var result = RunnerActionResult.parse(payload, 4);
        assertTrue(result.ok());
        assertFalse(result.stale());
        assertEquals(4L, result.budgetSeq());
        assertEquals("登录页", result.observation().get("title"));
    }

    @Test
    void actionResultRejectsMismatchedSeqOrUnknownReason() {
        var payload = JsonUtils.valueToTree(Map.of("budgetSeq", 4, "ok", true, "stale", false,
                "observation", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> RunnerActionResult.parse(payload, 5));
        var bad = JsonUtils.valueToTree(Map.of("budgetSeq", 4, "ok", false, "stale", false,
                "reasonCode", "unknown_code", "observation", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> RunnerActionResult.parse(bad, 4));
    }

    @Test
    void observeResultRequiresMatchingRequestId() {
        UUID requestId = UUID.randomUUID();
        var payload = JsonUtils.valueToTree(Map.of("requestId", requestId.toString(),
                "observation", Map.of("title", "验证页"), "screenshotRef", "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"));
        var result = RunnerObserveResult.parse(payload, requestId);
        assertEquals(requestId, result.requestId());
        assertEquals("b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3", result.screenshotRef());
        assertThrows(IllegalArgumentException.class,
                () -> RunnerObserveResult.parse(payload, UUID.randomUUID()));
    }
}
