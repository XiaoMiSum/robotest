package io.github.xiaomisum.robotest.service.ai.ui;

import xyz.migoo.framework.common.util.JsonUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/** 单步决策的 JSON 输出契约（详设 4.5）：stepDone、主动阻塞与受支持原语三者互斥。 */
public record UiStepDecision(boolean stepDone, boolean block, String blockReason, String action,
                             Map<String, Object> params) {

    public static final int MAX_CONTENT = 32 * 1024;

    /** 阻塞原因只作复盘线索，超长即视为契约不符，避免把整段推理塞进状态摘要。 */
    private static final int MAX_REASON = 200;

    public UiStepDecision(boolean stepDone, String action, Map<String, Object> params) {
        this(stepDone, false, null, action, params);
    }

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
        boolean stepDone = Boolean.TRUE.equals(parsed.get("stepDone"));
        boolean block = Boolean.TRUE.equals(parsed.get("block"));
        if (stepDone && block) {
            throw invalid();
        }
        if (stepDone) {
            if (parsed.containsKey("action") || parsed.containsKey("params") || parsed.containsKey("block")
                    || parsed.containsKey("reason")) {
                throw invalid();
            }
            return new UiStepDecision(true, false, null, null, Map.of());
        }
        if (block) {
            if (parsed.containsKey("stepDone") || parsed.containsKey("action") || parsed.containsKey("params")) {
                throw invalid();
            }
            return new UiStepDecision(false, true, parseReason(parsed.get("reason")), null, Map.of());
        }
        if (parsed.containsKey("stepDone") || parsed.containsKey("block")
                || !(parsed.get("action") instanceof String action)
                || !(parsed.get("params") instanceof Map<?, ?> raw)) {
            throw invalid();
        }
        Map<String, Object> params = new LinkedHashMap<>();
        raw.forEach((key, value) -> params.put(String.valueOf(key), value));
        return new UiStepDecision(false, false, null, action, Map.copyOf(params));
    }

    private static String parseReason(Object raw) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String text)) {
            throw invalid();
        }
        String reason = text.strip();
        if (reason.isEmpty()) {
            return null;
        }
        if (reason.length() > MAX_REASON) {
            throw invalid();
        }
        return reason;
    }

    static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid UI step decision");
    }
}
