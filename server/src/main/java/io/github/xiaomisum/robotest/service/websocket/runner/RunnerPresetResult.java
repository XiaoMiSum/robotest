package io.github.xiaomisum.robotest.service.websocket.runner;

import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public record RunnerPresetResult(boolean ok, Integer failedStep, String reasonCode, List<Step> steps) {
    private static final Set<String> REASONS = Set.of("not_visible", "covered", "no_response", "not_found", "timeout",
            "evaluate_error", "whitelist_violation", "allowlist_violation", "allow_evaluate_disabled",
            "readonly_violation", "budget_seq_mismatch");

    public record Step(int index, boolean ok, String reasonCode, Summary summary) {}
    public record Summary(String frameId, String title, boolean truncated) {}

    static RunnerPresetResult parse(JsonNode payload, int count) {
        var values = payload.path("stepResults");
        if (count < 1 || count > 20 || !payload.path("ok").isBoolean()
                || !values.isArray() || values.size() > count) {
            throw invalid();
        }
        boolean ok = payload.path("ok").asBoolean();
        Integer failed = null;
        String reason = null;
        if (ok) {
            if (values.size() != count || payload.has("failedStep") || payload.has("reasonCode")) {
                throw invalid();
            }
        } else {
            failed = index(payload.path("failedStep"));
            reason = reason(payload.path("reasonCode"));
            boolean expiryBeforeDispatch = "timeout".equals(reason) && values.size() == failed;
            if (failed < 0 || failed >= count || (!values.isEmpty() && values.size() != failed + 1 && !expiryBeforeDispatch)) {
                throw invalid();
            }
        }
        List<Step> steps = new ArrayList<>(values.size());
        for (JsonNode value : values) {
            int position = steps.size();
            boolean expectedOk = ok || position < failed;
            if (index(value.path("stepIndex")) != position || !value.path("ok").isBoolean()
                    || value.path("ok").asBoolean() != expectedOk
                    || (expectedOk ? value.has("reasonCode") : !reason.equals(reason(value.path("reasonCode"))))) {
                throw invalid();
            }
            steps.add(new Step(position, expectedOk, expectedOk ? null : reason, summary(value.get("observationSummary"))));
        }
        return new RunnerPresetResult(ok, failed, reason, List.copyOf(steps));
    }

    private static int index(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw invalid();
        }
        return value.asInt();
    }

    private static String reason(JsonNode value) {
        if (!value.isString() || !REASONS.contains(value.asString())) {
            throw invalid();
        }
        return value.asString();
    }

    private static Summary summary(JsonNode value) {
        if (value == null) {
            return null;
        }
        var id = value.path("frameId");
        var title = value.path("title");
        var truncated = value.path("truncated");
        if (!id.isString() || id.asString().length() > 256 || !title.isString() || title.asString().length() > 256
                || !truncated.isBoolean()) {
            throw invalid();
        }
        return new Summary(id.asString(), title.asString(), truncated.asBoolean());
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid Runner preset result");
    }
}
