package io.github.xiaomisum.robotest.service.websocket.runner;

import tools.jackson.databind.JsonNode;
import xyz.migoo.framework.common.util.JsonUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/** Runner 观察载荷的限长转换：只保留契约字段，拒绝超大观察进入审计表。 */
final class RunnerObservations {

    private static final int MAX_JSON_LENGTH = 64 * 1024;

    private RunnerObservations() {
    }

    static Map<String, Object> parse(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw RunnerActionResult.invalid();
        }
        String json = JsonUtils.toJsonString(node);
        if (json.length() > MAX_JSON_LENGTH) {
            throw RunnerActionResult.invalid();
        }
        Map<String, Object> parsed = JsonUtils.parseObject(json, LinkedHashMap.class);
        return parsed == null ? Map.of() : new LinkedHashMap<>(parsed);
    }
}
