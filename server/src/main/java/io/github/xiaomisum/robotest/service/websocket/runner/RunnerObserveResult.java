package io.github.xiaomisum.robotest.service.websocket.runner;

import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.UUID;

/** 已按 requestId 关联的观察回执；截图 key 仅来自上传成功响应。 */
public record RunnerObserveResult(UUID requestId, Map<String, Object> observation, String screenshotRef) {

    static RunnerObserveResult parse(JsonNode payload, UUID expectedRequestId) {
        JsonNode id = payload.path("requestId");
        if (!RunnerReplyKey.matchesUuid(id, expectedRequestId)) {
            throw RunnerActionResult.invalid();
        }
        JsonNode ref = payload.get("screenshotRef");
        String screenshot = null;
        if (ref != null && !ref.isNull()) {
            if (!ref.isString() || ref.asString().isBlank() || ref.asString().length() > 500) {
                throw RunnerActionResult.invalid();
            }
            screenshot = ref.asString();
        }
        return new RunnerObserveResult(expectedRequestId, RunnerObservations.parse(payload.get("observation")), screenshot);
    }
}
