package io.github.xiaomisum.robotest.service.websocket.runner;

import tools.jackson.databind.JsonNode;

import java.util.Objects;
import java.util.UUID;

/** Correlates a single expected reply; the caller must still verify the live connection and lease. */
record RunnerReplyKey(String connectionId, UUID sessionId, String type, UUID requestId, Long budgetSeq) {

    RunnerReplyKey {
        Objects.requireNonNull(connectionId);
        Objects.requireNonNull(sessionId);
        Objects.requireNonNull(type);
        if ("observe.result".equals(type) != (requestId != null)
                || "action.result".equals(type) != (budgetSeq != null)
                || (budgetSeq != null && budgetSeq < 0)) {
            throw new IllegalArgumentException("invalid Runner reply correlation key");
        }
    }

    boolean matches(String actualConnectionId, RunnerProtocol.Envelope reply) {
        if (reply == null || !connectionId.equals(actualConnectionId) || !type.equals(reply.type())) {
            return false;
        }
        JsonNode payload = reply.payload();
        if (payload == null || !matchesUuid(payload.get("sessionId"), sessionId)) {
            return false;
        }
        if (requestId != null && !matchesUuid(payload.get("requestId"), requestId)) {
            return false;
        }
        if ("session.ready".equals(type)) {
            JsonNode resolved = payload.get("resolved");
            if (resolved == null || !resolved.isObject() || !resolved.path("accountAliases").isArray()) {
                return false;
            }
            for (JsonNode alias : resolved.path("accountAliases")) {
                if (!alias.isString()) {
                    return false;
                }
            }
        }
        JsonNode seq = payload.get("budgetSeq");
        return budgetSeq == null || (seq != null && seq.isIntegralNumber()
                && seq.canConvertToLong() && seq.asLong() == budgetSeq);
    }

    private static boolean matchesUuid(JsonNode field, UUID expected) {
        return field != null && field.isString() && expected.toString().equals(field.asString());
    }
}
