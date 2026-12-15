package io.github.xiaomisum.robotest.service.ai.ui;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 轨迹可读化：动作文案按动作前观察解析元素，观察摘要不落哈希也不落密码值（详设 4.5）。 */
class UiTraceTextTest {

    @Test
    void clickResolvesElementTextAndRoleFromPreActionObservation() {
        Map<String, Object> observation = observation(List.of(
                Map.of("ref", "e36", "role", "button", "text", "新建工作空间")));

        assertEquals("点击「新建工作空间」按钮",
                UiTraceText.describe("click", Map.of("ref", "e36"), observation));
    }

    @Test
    void fillResolvesPlaceholderAndKeepsCredentialPlaceholder() {
        Map<String, Object> observation = observation(List.of(
                Map.of("ref", "e52", "role", "input", "name", "workspace-name", "placeholder", "请输入名称")));

        assertEquals("在「请输入名称」输入框填写「测试工作空间」",
                UiTraceText.describe("fill", Map.of("ref", "e52", "value", "测试工作空间"), observation));
        assertEquals("在「请输入名称」输入框填写「{{admin}}」",
                UiTraceText.describe("fill", Map.of("ref", "e52", "value", "{{admin}}"), observation));
    }

    @Test
    void refHintIsUsedWhenRefCannotBeResolved() {
        assertEquals("在「用户名」输入框填写「admin」",
                UiTraceText.describe("fill", Map.of("refHint", "placeholder=用户名", "value", "admin"), Map.of()));
        assertEquals("点击「确定」按钮",
                UiTraceText.describe("click", Map.of("refHint", Map.of("text", "确定")), Map.of()));
    }

    @Test
    void unresolvedTargetFallsBackToElementRef() {
        assertEquals("点击元素 e99", UiTraceText.describe("click", Map.of("ref", "e99"), Map.of()));
        assertEquals("点击目标元素", UiTraceText.describe("click", Map.of(), null));
    }

    @Test
    void nonElementActionsProduceReadableText() {
        assertEquals("打开地址 https://example.test/login",
                UiTraceText.describe("navigate", Map.of("url", "https://example.test/login"), Map.of()));
        assertEquals("返回上一页", UiTraceText.describe("back", Map.of(), Map.of()));
        assertEquals("等待 3 秒", UiTraceText.describe("wait", Map.of("seconds", 3), Map.of()));
        assertEquals("关闭弹窗", UiTraceText.describe("dialog", Map.of("mode", "dismiss"), Map.of()));
        assertEquals("接受弹窗", UiTraceText.describe("dialog", Map.of("mode", "accept"), Map.of()));
        assertEquals("执行脚本", UiTraceText.describe("evaluate", Map.of("source", "return 1"), Map.of()));
        assertEquals("滚动页面", UiTraceText.describe("scroll", Map.of(), Map.of()));
        assertEquals("关闭标签页 —", UiTraceText.describe("close_tab", Map.of(), Map.of()));
        assertEquals("执行动作 unknown", UiTraceText.describe("unknown", Map.of(), Map.of()));
    }

    @Test
    void digestSummarizesPageStateWithoutHashOrValues() {
        Map<String, Object> observation = new LinkedHashMap<>();
        observation.put("title", "我的空间");
        observation.put("url", "/workspaces");
        observation.put("semantic", Map.of("dialogs", List.of("新建 确定 取消"), "toasts", List.of()));
        observation.put("elements", List.of(Map.of("ref", "e1"), Map.of("ref", "e2")));
        observation.put("truncated", true);

        String digest = UiTraceText.digest(observation);

        assertEquals("页面「我的空间」/workspaces · 弹窗 1 个 · 无提示条 · 元素 2 个 · 已截断", digest);
        assertFalse(digest.contains("{{"));
        assertNull(UiTraceText.digest(null));
        assertNull(UiTraceText.digest(Map.of()));
        assertEquals("页面「—」— · 无弹窗 · 无提示条 · 元素 0 个", UiTraceText.digest(Map.of("title", "")));
    }

    @Test
    void digestKeepsToastTextForFailureRows() {
        Map<String, Object> observation = Map.of("title", "订单", "semantic",
                Map.of("dialogs", List.of(), "toasts", List.of("库存不足")));

        String digest = UiTraceText.digest(observation);

        assertTrue(digest.contains("提示条「库存不足」"));
    }

    private static Map<String, Object> observation(List<Map<String, Object>> elements) {
        return Map.of("title", "列表", "url", "/list", "semantic",
                Map.of("dialogs", List.of(), "toasts", List.of()), "elements", elements);
    }
}
