package io.github.xiaomisum.robotest.service.ai.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.UUID;

import static io.github.xiaomisum.robotest.service.ai.ui.UiVerdictValidator.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiVerdictValidatorTest {

    private static final CaseScope SCOPE = new CaseScope(UUID.randomUUID(), UUID.randomUUID());
    private static final String STATUS = "状态为已保存";
    private static final String TOTAL = "总金额为 100 元";
    private static final Evidence SCREENSHOT = new Evidence(1, "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3");
    private static final RecordedObservation OBSERVATION = new RecordedObservation(SCOPE, Phase.VERIFY, SCREENSHOT);

    @Test
    void passesWhenEveryExpectationHasMatchingEvidence() {
        List<Item> items = List.of(new Item(TOTAL, true, SCREENSHOT), new Item(STATUS, true, SCREENSHOT));

        Result result = validate(SCOPE, List.of(STATUS, TOTAL), new ModelVerdict(Verdict.PASS, items),
                List.of(OBSERVATION), null);

        assertEquals(Verdict.PASS, result.verdict());
        assertEquals(items, result.verifiedItems());
    }

    @Test
    void blocksWhenAnExpectationHasNoEvidence() {
        var model = new ModelVerdict(Verdict.PASS,
                List.of(new Item(STATUS, true, SCREENSHOT), new Item(TOTAL, true, null)));

        Result result = validate(SCOPE, List.of(STATUS, TOTAL), model, List.of(OBSERVATION), null);

        assertEquals(Verdict.BLOCK, result.verdict());
        assertEquals(Reason.INSUFFICIENT_EVIDENCE, result.reason());
    }

    @Test
    void confirmedCounterevidenceOverridesPassAndMissingEvidence() {
        Item counterevidence = new Item(STATUS, false, SCREENSHOT);
        var model = new ModelVerdict(Verdict.PASS, List.of(counterevidence));

        Result result = validate(SCOPE, List.of(STATUS, TOTAL), model, List.of(OBSERVATION), null);

        assertEquals(Verdict.FAIL, result.verdict());
        assertEquals(Reason.COUNTEREVIDENCE, result.reason());
        assertEquals(List.of(counterevidence), result.verifiedItems());
    }

    @Test
    void rejectsEvidenceFromAnotherExecutionCaseOrPhase() {
        var model = new ModelVerdict(Verdict.FAIL, List.of(new Item(STATUS, false, SCREENSHOT)));
        var outOfScope = List.of(
                new RecordedObservation(new CaseScope(UUID.randomUUID(), SCOPE.caseId()), Phase.VERIFY, SCREENSHOT),
                new RecordedObservation(new CaseScope(SCOPE.executionId(), UUID.randomUUID()), Phase.VERIFY, SCREENSHOT),
                new RecordedObservation(SCOPE, Phase.OTHER, SCREENSHOT));

        Result result = validate(SCOPE, List.of(STATUS), model, outOfScope, null);

        assertEquals(Verdict.BLOCK, result.verdict());
        assertEquals(Reason.INVALID_EVIDENCE, result.reason());
        assertTrue(result.verifiedItems().isEmpty());
    }

    @Test
    void rejectsMismatchedReferenceAndAmbiguousSequence() {
        var model = new ModelVerdict(Verdict.PASS, List.of(new Item(STATUS, true, SCREENSHOT)));
        var wrongKey = new RecordedObservation(SCOPE, Phase.VERIFY, new Evidence(1, "0f1e2d3c-4b5a-4968-8776-655443322110"));
        var wrongSeq = new RecordedObservation(SCOPE, Phase.VERIFY, new Evidence(2, SCREENSHOT.screenshotRef()));

        for (var observations : List.of(List.of(wrongKey), List.of(wrongSeq), List.of(OBSERVATION, wrongKey))) {
            Result result = validate(SCOPE, List.of(STATUS), model, observations, null);
            assertEquals(Reason.INVALID_EVIDENCE, result.reason());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://example.test/verify.png", "file:///tmp/verify.png", "/verify.png",
            "ai-ui/../verify.png", "ai-ui/verify.png?signature=secret", "", "b6e0f7e556b44fd096356a0a785b72a3",
            "B6E0F7E5-56B4-4FD0-9635-6A0A785B72A3"})
    void rejectsNonFileResourceRefsEvenWhenTheyMatch(String key) {
        Evidence invalid = new Evidence(1, key);
        var model = new ModelVerdict(Verdict.PASS, List.of(new Item(STATUS, true, invalid)));

        Result result = validate(SCOPE, List.of(STATUS), model,
                List.of(new RecordedObservation(SCOPE, Phase.VERIFY, invalid)), null);

        assertEquals(Reason.INVALID_EVIDENCE, result.reason());
        assertTrue(result.verifiedItems().isEmpty());
    }

    @Test
    void duplicateModelItemsCannotManufactureACounterexample() {
        var model = new ModelVerdict(Verdict.PASS,
                List.of(new Item(STATUS, false, SCREENSHOT), new Item(STATUS, true, SCREENSHOT)));

        Result result = validate(SCOPE, List.of(STATUS), model, List.of(OBSERVATION), null);

        assertEquals(Verdict.BLOCK, result.verdict());
        assertEquals(Reason.INVALID_EVIDENCE, result.reason());
    }

    @Test
    void modelConclusionAloneCannotPassFailOrSkip() {
        for (Verdict verdict : Verdict.values()) {
            Result result = validate(SCOPE, List.of(STATUS), new ModelVerdict(verdict, List.of()),
                    List.of(OBSERVATION), null);
            assertEquals(Verdict.BLOCK, result.verdict());
        }
        Result skipped = validate(SCOPE, List.of(STATUS),
                new ModelVerdict(Verdict.SKIPPED, "unsupported_file_upload", List.of()),
                List.of(OBSERVATION), UnsupportedCapability.FILE_UPLOAD);
        assertEquals(Verdict.SKIPPED, skipped.verdict());
        assertEquals(Reason.UNSUPPORTED_FILE_UPLOAD, skipped.reason());
    }

    @Test
    void skipsOnlyWithKnownUnsupportedCapability() {
        Result result = validate(SCOPE, List.of(STATUS), null, List.of(), UnsupportedCapability.FILE_UPLOAD);

        assertEquals(Verdict.SKIPPED, result.verdict());
        assertEquals(Reason.UNSUPPORTED_FILE_UPLOAD, result.reason());
    }
}
