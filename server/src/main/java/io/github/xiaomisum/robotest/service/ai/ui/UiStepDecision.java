package io.github.xiaomisum.robotest.service.ai.ui;

import xyz.migoo.framework.common.util.JsonUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/** 单步决策的 JSON 输出契约（详设 4.5）：只接受 stepDone 或一个受支持原语。 */
public record UiStepDecision(boolean stepDone, String action, Map<String, Object> params) {

    public static final int MAX_CONTENT = 32 * 1024;

    public static UiStepDecision parse(String content) {
        if (content == null || content.isBlank() || content.length() > MAX_CONTENT) {
            throw invalid();
        }
        Map<String, Object> parsed;
        try {
            parsed = JsonUtils.parseObject(content, LinkedHashMap.class);
        } catch (RuntimeException e) {
            throw invalid();
        }
        if (parsed == null) {
            throw invalid();
        }
        if (Boolean.TRUE.equals(parsed.get("stepDone"))) {
            if (parsed.containsKey("action") || parsed.containsKey("params")) {
                throw invalid();
            }
            return new UiStepDecision(true, null, Map.of());
        }
        if (parsed.containsKey("stepDone") || !(parsed.get("action") instanceof String action)
                || !(parsed.get("params") instanceof Map<?, ?> raw)) {
            throw invalid();
        }
        Map<String, Object> params = new LinkedHashMap<>();
        raw.forEach((key, value) -> params.put(String.valueOf(key), value));
        return new UiStepDecision(false, action, Map.copyOf(params));
    }

    static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid UI step decision");
    }
}
