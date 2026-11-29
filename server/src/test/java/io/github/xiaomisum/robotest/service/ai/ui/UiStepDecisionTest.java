package io.github.xiaomisum.robotest.service.ai.ui;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class UiStepDecisionTest {

    @Test
    void parseStepDoneRejectsMixedFields() {
        assertTrue(UiStepDecision.parse("{\"stepDone\":true}").stepDone());
        assertThrows(IllegalArgumentException.class,
                () -> UiStepDecision.parse("{\"stepDone\":true,\"action\":\"click\"}"));
    }

    @Test
    void parseActionKeepsOriginalParameterValues() {
        UiStepDecision decision = UiStepDecision.parse("""
                {"action":"fill","params":{"refHint":"placeholder=用户名","value":" admin "}}
                """);
        assertFalse(decision.stepDone());
        assertEquals("fill", decision.action());
        assertEquals(Map.of("refHint", "placeholder=用户名", "value", " admin "), decision.params());
    }

    @Test
    void parseRejectsNonJsonAndOversizedContent() {
        assertThrows(IllegalArgumentException.class, () -> UiStepDecision.parse("not json"));
        assertThrows(IllegalArgumentException.class, () -> UiStepDecision.parse(null));
        assertThrows(IllegalArgumentException.class,
                () -> UiStepDecision.parse("{\"stepDone\":true}".repeat(4000)));
    }
}
