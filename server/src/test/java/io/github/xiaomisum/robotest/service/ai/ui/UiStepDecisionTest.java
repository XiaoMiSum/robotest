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

    @Test
    void parseBlockCarriesReasonAndStaysExclusive() {
        UiStepDecision block = UiStepDecision.parse("""
                {"block":true,"reason":"  需要接口返回 500 才能复现  "}
                """);
        assertTrue(block.block());
        assertFalse(block.stepDone());
        assertEquals("需要接口返回 500 才能复现", block.blockReason());
        assertNull(block.action());
        assertTrue(UiStepDecision.parse("{\"block\":true}").block());

        assertThrows(IllegalArgumentException.class,
                () -> UiStepDecision.parse("{\"block\":true,\"action\":\"click\",\"params\":{}}"));
        assertThrows(IllegalArgumentException.class,
                () -> UiStepDecision.parse("{\"block\":true,\"stepDone\":true}"));
        assertThrows(IllegalArgumentException.class,
                () -> UiStepDecision.parse("{\"block\":true,\"reason\":123}"));
        assertThrows(IllegalArgumentException.class,
                () -> UiStepDecision.parse("{\"block\":true,\"reason\":\"" + "x".repeat(201) + "\"}"));
    }
}
