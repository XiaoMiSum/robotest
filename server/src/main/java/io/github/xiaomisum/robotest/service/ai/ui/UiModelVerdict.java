package io.github.xiaomisum.robotest.service.ai.ui;

import xyz.migoo.framework.common.util.JsonUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 判定场景 JSON 输出契约（详设 4.5）；只映射为校验器可消费的值对象，不在此处下结论。 */
final class UiModelVerdict {

    private UiModelVerdict() {
    }

    static UiVerdictValidator.ModelVerdict parse(String content) {
        if (content == null || content.isBlank() || content.length() > 32 * 1024) {
            throw invalid();
        }
        Map<String, Object> root;
        try {
            root = JsonUtils.parseObject(content, LinkedHashMap.class);
        } catch (RuntimeException e) {
            throw invalid();
        }
        if (root == null || !(root.get("verdict") instanceof String rawVerdict)) {
            throw invalid();
        }
        UiVerdictValidator.Verdict verdict = switch (rawVerdict.trim().toLowerCase()) {
            case "pass" -> UiVerdictValidator.Verdict.PASS;
            case "fail" -> UiVerdictValidator.Verdict.FAIL;
            case "block" -> UiVerdictValidator.Verdict.BLOCK;
            case "skipped" -> UiVerdictValidator.Verdict.SKIPPED;
            default -> throw invalid();
        };
        String reason = root.get("reason") instanceof String rawReason ? rawReason.trim().toLowerCase() : "";
        if (!(root.get("items") instanceof List<?> rawItems) || rawItems.size() > 50) {
            throw invalid();
        }
        List<UiVerdictValidator.Item> items = new ArrayList<>(rawItems.size());
        for (Object raw : rawItems) {
            if (!(raw instanceof Map<?, ?> map) || !(map.get("expectation") instanceof String expectation)
                    || expectation.isBlank() || !(map.get("met") instanceof Boolean met)) {
                throw invalid();
            }
            UiVerdictValidator.Evidence evidence = null;
            if (map.get("evidence") != null) {
                if (!(map.get("evidence") instanceof Map<?, ?> evidenceMap)
                        || !(evidenceMap.get("observationSeq") instanceof Number seq)
                        || seq.longValue() < 1 || seq.longValue() > Integer.MAX_VALUE) {
                    throw invalid();
                }
                Object ref = evidenceMap.get("screenshotRef");
                if (ref != null && !(ref instanceof String)) {
                    throw invalid();
                }
                evidence = new UiVerdictValidator.Evidence(seq.longValue(), (String) ref);
            }
            items.add(new UiVerdictValidator.Item(expectation, met, evidence));
        }
        return new UiVerdictValidator.ModelVerdict(verdict, reason, List.copyOf(items));
    }

    static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid UI verdict output");
    }
}
