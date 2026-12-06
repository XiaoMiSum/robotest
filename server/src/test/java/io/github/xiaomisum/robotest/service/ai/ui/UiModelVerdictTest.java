package io.github.xiaomisum.robotest.service.ai.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class UiModelVerdictTest {

    @Test
    void parseMapsVerdictAndEvidence() {
        var verdict = UiModelVerdict.parse("""
                {"verdict":"pass","reason":"ok","items":[
                  {"expectation":"提示已发送","met":true,
                   "evidence":{"observationSeq":3,"screenshotRef":"b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"}}]}
                """);
        assertEquals(UiVerdictValidator.Verdict.PASS, verdict.verdict());
        assertEquals(1, verdict.items().size());
        assertEquals(3L, verdict.items().get(0).evidence().observationSeq());
        assertEquals("b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3", verdict.items().get(0).evidence().screenshotRef());
    }

    @Test
    void parseRejectsUnknownVerdictButAllowsEmptyItemsForSkipped() {
        assertThrows(IllegalArgumentException.class,
                () -> UiModelVerdict.parse("{\"verdict\":\"maybe\",\"items\":[]}"));
        var skipped = UiModelVerdict.parse("""
                {"verdict":"skipped","reason":"unsupported_file_upload","items":[]}
                """);
        assertEquals(UiVerdictValidator.Verdict.SKIPPED, skipped.verdict());
        assertEquals("unsupported_file_upload", skipped.reason());
        assertTrue(skipped.items().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> UiModelVerdict.parse("{"));
    }

    @Test
    void validatorBlocksWhenEvidenceSeqDoesNotMatchVerifiedObservation() {
        var scope = new UiVerdictValidator.CaseScope(java.util.UUID.randomUUID(), java.util.UUID.randomUUID());
        var model = new UiVerdictValidator.ModelVerdict(UiVerdictValidator.Verdict.PASS, List.of(
                new UiVerdictValidator.Item("提示已发送", true,
                        new UiVerdictValidator.Evidence(9, "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"))));
        var recorded = List.of(new UiVerdictValidator.RecordedObservation(scope,
                UiVerdictValidator.Phase.VERIFY, new UiVerdictValidator.Evidence(3, "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3")));

        var result = UiVerdictValidator.validate(scope, List.of("提示已发送"), model, recorded, null);

        assertEquals(UiVerdictValidator.Verdict.BLOCK, result.verdict());
        assertEquals(UiVerdictValidator.Reason.INVALID_EVIDENCE, result.reason());
    }
}
