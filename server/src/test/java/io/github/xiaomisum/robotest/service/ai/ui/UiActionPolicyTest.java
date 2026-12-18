package io.github.xiaomisum.robotest.service.ai.ui;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class UiActionPolicyTest {

    private static final UiActionPolicy.Config CONFIG = new UiActionPolicy.Config(false, false, 30_000);

    @Test
    void navigateRequiresAbsoluteUrl() {
        var allowed = UiActionPolicy.check(new UiStepDecision(false, "navigate",
                Map.of("url", "http://127.0.0.1:5173/login")), CONFIG);
        assertEquals("http://127.0.0.1:5173/login", allowed.get("url"));

        assertThrows(IllegalArgumentException.class,
                () -> UiActionPolicy.check(new UiStepDecision(false, "navigate",
                        Map.of("url", "/relative/login")), CONFIG));
    }

    @Test
    void evaluateRejectedWhenNotAllowed() {
        assertThrows(IllegalArgumentException.class,
                () -> UiActionPolicy.check(new UiStepDecision(false, "evaluate",
                        Map.of("source", "return 1")), CONFIG));
        var permitted = new UiActionPolicy.Config(false, true, 30_000);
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
    void evaluateSourceTouchingBrowserStorageIsForbidden() {
        var permitted = new UiActionPolicy.Config(false, true, 30_000);
        for (String source : new String[]{
                "localStorage.clear()",
                "window.localStorage.setItem('token','x')",
                "sessionStorage.removeItem('login')",
                "document.cookie = 'token=; max-age=0'",
                "indexedDB.deleteDatabase('db')",
                "caches.keys()",
                "LOCALSTORAGE.clear()"}) {
            assertThrows(UiActionPolicy.ForbiddenSource.class,
                    () -> UiActionPolicy.check(new UiStepDecision(false, "evaluate",
                            Map.of("source", source)), permitted), source);
        }
    }

    @Test
    void evaluateSourceForUiInspectionStillAllowed() {
        var permitted = new UiActionPolicy.Config(false, true, 30_000);
        assertDoesNotThrow(() -> UiActionPolicy.check(new UiStepDecision(false, "evaluate",
                Map.of("source", "document.querySelector('#submit').click()")), permitted));
        assertThrows(IllegalArgumentException.class,
                () -> UiActionPolicy.check(new UiStepDecision(false, "evaluate", Map.of()), permitted));
    }

    @Test
    void configDefaultsReadOnlyAndClampsTimeout() {
        var config = UiActionPolicy.config(Map.of("environment", Map.of(
                "execParams", Map.of("actionTimeoutMs", 999_999))));
        assertTrue(config.readOnly());
        assertFalse(config.allowEvaluate());
        assertEquals(120_000, config.actionTimeoutMs());
    }
}
