package io.github.xiaomisum.robotest.service.ai.ui;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 服务端动作二次校验：与 Runner 同一原语集合，并在下发前拒绝非法导航 / 被禁用的 evaluate / 触碰浏览器存储的脚本。 */
final class UiActionPolicy {

    static final Set<String> ACTIONS = Set.of("navigate", "back", "switch_tab", "close_tab", "click", "fill",
            "press", "select", "hover", "scroll", "find_text", "wait", "screenshot", "dialog", "evaluate");

    private static final Set<String> KEYS = Set.of("ref", "refHint", "value", "key", "seconds", "direction",
            "anchor", "handle", "mode", "source", "url");

    /**
     * evaluate 源码的内容护栏（详设 4.2）：浏览器存储与登录态一律不许脚本触碰，
     * 清空 localStorage 这类动作会让后续用例丢掉会话并连锁阻塞。
     * 这是文本级误用拦截、不是沙箱，无法对抗蓄意混淆的等价写法。
     */
    private static final List<String> FORBIDDEN_SOURCE_TOKENS = List.of("localstorage", "sessionstorage",
            "document.cookie", "indexeddb", "caches.");

    private UiActionPolicy() {
    }

    /** 与参数非法区分开：调用方据此给出 evaluate_forbidden 而非 invalid_action_params。 */
    static final class ForbiddenSource extends IllegalArgumentException {
        ForbiddenSource() {
            super("Evaluate source touches browser storage or login state");
        }
    }

    record Config(boolean readOnly, boolean allowEvaluate, int actionTimeoutMs) {
    }

    static Map<String, Object> check(UiStepDecision decision, Config config) {
        if (decision == null || decision.stepDone() || decision.action() == null
                || !ACTIONS.contains(decision.action())) {
            throw UiStepDecision.invalid();
        }
        if ("evaluate".equals(decision.action()) && (config.readOnly() || !config.allowEvaluate())) {
            throw UiStepDecision.invalid();
        }
        Map<String, Object> params = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : decision.params().entrySet()) {
            if (!KEYS.contains(entry.getKey())) {
                throw UiStepDecision.invalid();
            }
            params.put(entry.getKey(), sanitize(entry.getKey(), entry.getValue()));
        }
        if ("navigate".equals(decision.action())) {
            requireUrl((String) params.get("url"));
        }
        if ("evaluate".equals(decision.action())) {
            requireSafeSource((String) params.get("source"));
        }
        return Map.copyOf(params);
    }

    private static void requireSafeSource(String source) {
        if (source == null || source.isBlank()) {
            throw UiStepDecision.invalid();
        }
        String lower = source.toLowerCase(java.util.Locale.ROOT);
        for (String token : FORBIDDEN_SOURCE_TOKENS) {
            if (lower.contains(token)) {
                throw new ForbiddenSource();
            }
        }
    }

    private static Object sanitize(String key, Object raw) {
        if ("seconds".equals(key)) {
            if (!(raw instanceof Number number) || number.intValue() != number.doubleValue()
                    || number.intValue() < 1 || number.intValue() > 10) {
                throw UiStepDecision.invalid();
            }
            return number.intValue();
        }
        if ("refHint".equals(key)) {
            return sanitizeHint(raw);
        }
        if (!(raw instanceof String value)) {
            throw UiStepDecision.invalid();
        }
        int max = switch (key) {
            case "source" -> 4000;
            case "value" -> 2000;
            case "url" -> 2000;
            default -> 200;
        };
        if (value.length() > max) {
            throw UiStepDecision.invalid();
        }
        if ("mode".equals(key) && !("accept".equals(value) || "dismiss".equals(value))) {
            throw UiStepDecision.invalid();
        }
        return value;
    }

    private static Object sanitizeHint(Object raw) {
        if (raw instanceof String text) {
            if (text.isBlank() || text.length() > 200) {
                throw UiStepDecision.invalid();
            }
            return text;
        }
        if (!(raw instanceof Map<?, ?> map) || map.isEmpty() || map.size() > 3) {
            throw UiStepDecision.invalid();
        }
        Map<String, Object> hint = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !Set.of("text", "placeholder", "selector").contains(key)
                    || !(entry.getValue() instanceof String value) || value.isBlank() || value.length() > 200) {
                throw UiStepDecision.invalid();
            }
            hint.put(key, value);
        }
        return Map.copyOf(hint);
    }

    private static void requireUrl(String url) {
        if (url == null || url.isBlank()) {
            throw UiStepDecision.invalid();
        }
        try {
            URI uri = URI.create(url);
            if (uri.getScheme() == null || uri.getHost() == null) {
                throw UiStepDecision.invalid();
            }
        } catch (IllegalArgumentException e) {
            throw UiStepDecision.invalid();
        }
    }

    static Config config(Map<?, ?> snapshot) {
        Map<?, ?> environment = snapshot instanceof Map<?, ?> root && root.get("environment") instanceof Map<?, ?> env
                ? env : Map.of();
        boolean readOnly = true;
        boolean allowEvaluate = false;
        int timeoutMs = 30_000;
        if (environment.get("execParams") instanceof Map<?, ?> params) {
            readOnly = !Boolean.FALSE.equals(params.get("readOnly"));
            allowEvaluate = Boolean.TRUE.equals(params.get("allowEvaluate")) && !readOnly;
            if (params.get("actionTimeoutMs") instanceof Number number) {
                timeoutMs = number.intValue();
            }
        }
        return new Config(readOnly, allowEvaluate, Math.min(Math.max(timeoutMs, 1000), 120_000));
    }
}
