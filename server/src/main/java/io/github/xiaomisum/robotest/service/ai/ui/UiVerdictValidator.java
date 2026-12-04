package io.github.xiaomisum.robotest.service.ai.ui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

final class UiVerdictValidator {

    private static final Pattern OBJECT_KEY = Pattern.compile("[A-Za-z0-9._-]+(?:/[A-Za-z0-9._-]+)*");

    enum Verdict { PASS, FAIL, BLOCK, SKIPPED }

    enum Reason { EXPECTATIONS_MET, COUNTEREVIDENCE, INSUFFICIENT_EVIDENCE, INVALID_EVIDENCE, UNSUPPORTED_FILE_UPLOAD }

    enum Phase { VERIFY, OTHER }

    enum UnsupportedCapability { FILE_UPLOAD }

    record CaseScope(UUID executionId, UUID caseId) {}

    record Evidence(long observationSeq, String screenshotRef) {}

    record RecordedObservation(CaseScope scope, Phase phase, Evidence evidence) {}

    record Item(String expectation, Boolean met, Evidence evidence) {}

    record ModelVerdict(Verdict verdict, String reason, List<Item> items) {
        ModelVerdict {
            items = items == null ? List.of() : List.copyOf(items);
            reason = reason == null ? "" : reason.trim().toLowerCase();
        }

        ModelVerdict(Verdict verdict, List<Item> items) {
            this(verdict, "", items);
        }
    }

    record Result(Verdict verdict, Reason reason, List<Item> verifiedItems) {
        Result {
            verifiedItems = List.copyOf(verifiedItems);
        }
    }

    private UiVerdictValidator() {}

    static Result validate(CaseScope scope, List<String> expectations, ModelVerdict model,
                           List<RecordedObservation> recordedObservations, UnsupportedCapability unsupported) {
        if (scope == null || scope.executionId() == null || scope.caseId() == null) {
            return new Result(Verdict.BLOCK, Reason.INVALID_EVIDENCE, List.of());
        }

        Set<String> required = new HashSet<>();
        boolean ambiguousExpectations = false;
        for (String expectation : expectations == null ? List.<String>of() : expectations) {
            if (expectation == null || expectation.isBlank() || !required.add(expectation)) {
                ambiguousExpectations = true;
            }
        }
        Map<Long, Evidence> observations = verificationEvidence(scope, recordedObservations);
        List<Item> verified = new ArrayList<>();
        Set<String> satisfied = new HashSet<>();
        boolean invalidEvidence = false;
        List<Item> items = model == null || model.items() == null ? List.of() : model.items();
        Set<String> seen = new HashSet<>();
        Set<String> duplicates = new HashSet<>();
        for (Item item : items) {
            if (item != null && !seen.add(item.expectation())) {
                duplicates.add(item.expectation());
            }
        }
        for (Item item : items) {
            if (item == null || !required.contains(item.expectation()) || duplicates.contains(item.expectation())
                    || (item.evidence() != null && !matchesObservation(item.evidence(), observations))) {
                invalidEvidence = true;
                continue;
            }
            if (item.met() != null && item.evidence() != null) {
                verified.add(item);
                if (Boolean.TRUE.equals(item.met())) {
                    satisfied.add(item.expectation());
                }
            }
        }

        if (verified.stream().anyMatch(item -> Boolean.FALSE.equals(item.met()))) {
            return new Result(Verdict.FAIL, Reason.COUNTEREVIDENCE, verified);
        }
        if (invalidEvidence) {
            return new Result(Verdict.BLOCK, Reason.INVALID_EVIDENCE, verified);
        }
        if (model != null && model.verdict() == Verdict.SKIPPED) {
            if (unsupported == UnsupportedCapability.FILE_UPLOAD
                    && "unsupported_file_upload".equals(model.reason())) {
                return new Result(Verdict.SKIPPED, Reason.UNSUPPORTED_FILE_UPLOAD, verified);
            }
            return new Result(Verdict.BLOCK, Reason.INSUFFICIENT_EVIDENCE, verified);
        }
        if (unsupported == UnsupportedCapability.FILE_UPLOAD) {
            return new Result(Verdict.SKIPPED, Reason.UNSUPPORTED_FILE_UPLOAD, verified);
        }
        if (!ambiguousExpectations && !required.isEmpty() && satisfied.equals(required)
                && model != null && model.verdict() == Verdict.PASS) {
            return new Result(Verdict.PASS, Reason.EXPECTATIONS_MET, verified);
        }
        return new Result(Verdict.BLOCK, Reason.INSUFFICIENT_EVIDENCE, verified);
    }

    private static Map<Long, Evidence> verificationEvidence(CaseScope scope, List<RecordedObservation> observations) {
        Map<Long, Evidence> evidenceBySeq = new HashMap<>();
        Set<Long> repeated = new HashSet<>();
        for (RecordedObservation observation : observations == null ? List.<RecordedObservation>of() : observations) {
            if (observation == null || !scope.equals(observation.scope()) || observation.evidence() == null) {
                continue;
            }
            Evidence evidence = observation.evidence();
            if (!repeated.add(evidence.observationSeq())) {
                evidenceBySeq.remove(evidence.observationSeq());
            } else if (observation.phase() == Phase.VERIFY && validKey(evidence.screenshotRef())) {
                evidenceBySeq.put(evidence.observationSeq(), evidence);
            }
        }
        return evidenceBySeq;
    }

    private static boolean matchesObservation(Evidence evidence, Map<Long, Evidence> observations) {
        return evidence != null && evidence.observationSeq() > 0
                && evidence.equals(observations.get(evidence.observationSeq()));
    }

    private static boolean validKey(String key) {
        if (key == null || key.length() > 500 || !OBJECT_KEY.matcher(key).matches()) {
            return false;
        }
        for (String segment : key.split("/")) {
            if (".".equals(segment) || "..".equals(segment)) {
                return false;
            }
        }
        return true;
    }
}
