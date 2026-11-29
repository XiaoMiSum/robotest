package io.github.xiaomisum.robotest.service.websocket.runner;

import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.Set;

/** 已按当前连接与预算序号关联的动作回执；帧内容不进日志。 */
public record RunnerActionResult(long budgetSeq, boolean ok, String reasonCode, boolean stale,
                                 Map<String, Object> observation, String screenshotRef) {

    private static final Set<String> REASONS = Set.of("not_visible", "covered", "no_response", "not_found", "timeout",
            "evaluate_error", "whitelist_violation", "allowlist_violation", "allow_evaluate_disabled",
            "readonly_violation", "budget_seq_mismatch");

    static RunnerActionResult parse(JsonNode payload, long expectedSeq) {
        JsonNode seq = payload.path("budgetSeq");
        if (!seq.isIntegralNumber() || !seq.canConvertToLong() || seq.asLong() != expectedSeq
                || !payload.path("ok").isBoolean() || !payload.path("stale").isBoolean()) {
            throw invalid();
        }
        boolean ok = payload.path("ok").asBoolean();
        String reason = ok ? null : reason(payload.path("reasonCode"));
        String screenshot = text(payload.get("screenshotRef"), 500);
        if (ok && (reason != null || (payload.has("reasonCode") && !payload.path("reasonCode").isNull()))) {
            throw invalid();
        }
        return new RunnerActionResult(expectedSeq, ok, reason, payload.path("stale").asBoolean(),
                RunnerObservations.parse(payload.get("observation")), screenshot);
    }

    private static String reason(JsonNode value) {
        if (!value.isString() || !REASONS.contains(value.asString())) {
            throw invalid();
        }
        return value.asString();
    }

    private static String text(JsonNode value, int max) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString() || value.asString().length() > max) {
            throw invalid();
        }
        return value.asString();
    }

    static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid Runner action result");
    }
}
