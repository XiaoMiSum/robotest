package io.github.xiaomisum.robotest.service.ai.ui;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class UiActionPolicyTest {

    private static final UiActionPolicy.Config CONFIG = new UiActionPolicy.Config(false, false,
            Set.of("http://127.0.0.1:5173"), 30_000);

    @Test
    void navigateAllowedOnlyForFrozenOrigins() {
        var allowed = UiActionPolicy.check(new UiStepDecision(false, "navigate",
                Map.of("url", "http://127.0.0.1:5173/login")), CONFIG);
        assertEquals("http://127.0.0.1:5173/login", allowed.get("url"));

        assertThrows(IllegalArgumentException.class,
                () -> UiActionPolicy.check(new UiStepDecision(false, "navigate",
                        Map.of("url", "https://evil.example/login")), CONFIG));
    }

    @Test
    void evaluateRejectedWhenNotAllowed() {
        assertThrows(IllegalArgumentException.class,
                () -> UiActionPolicy.check(new UiStepDecision(false, "evaluate",
                        Map.of("source", "return 1")), CONFIG));
        var permitted = new UiActionPolicy.Config(false, true, Set.of(), 30_000);
        assertDoesNotThrow(() -> UiActionPolicy.check(new UiStepDecision(false, "evaluate",
                Map.of("source", "return 1")), permitted));
    }

    @Test
    void unknownKeyAndOversizedHintRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> UiActionPolicy.check(new UiStepDecision(false, "click", Map.of("script", "x")), CONFIG));
        assertThrows(IllegalArgumentException.class,
                () -> UiActionPolicy.check(new UiStepDecision(false, "click",
                        Map.of("refHint", Map.of("text", "  "))), CONFIG));
    }

    @Test
    void configDefaultsReadOnlyAndClampsTimeout() {
        var config = UiActionPolicy.config(Map.of("environment", Map.of(
                "entryOrigins", List.of("http://127.0.0.1:5173"),
                "execParams", Map.of("actionTimeoutMs", 999_999))));
        assertTrue(config.readOnly());
        assertFalse(config.allowEvaluate());
        assertEquals(120_000, config.actionTimeoutMs());
        assertEquals(Set.of("http://127.0.0.1:5173"), config.origins());
    }
}
