package io.github.xiaomisum.robotest.service.ai.ui;

import java.util.List;
import java.util.Map;

/**
 * 轨迹可读化文本（详设 4.5）：动作行与观察摘要供人直接阅读，不落哈希也不落密码值。
 * 动作文案优先按 ref / refHint 在动作前观察的元素表解析元素文案与角色，解析不到才退化元素引用。
 */
final class UiTraceText {

    private static final int ACTION_MAX = 500;
    private static final int NAME_MAX = 60;
    private static final Map<String, String> ROLE_LABEL = Map.ofEntries(
            Map.entry("button", "按钮"),
            Map.entry("link", "链接"),
            Map.entry("input", "输入框"),
            Map.entry("textbox", "输入框"),
            Map.entry("searchbox", "搜索框"),
            Map.entry("textarea", "文本框"),
            Map.entry("checkbox", "复选框"),
            Map.entry("radio", "单选框"),
            Map.entry("combobox", "下拉框"),
            Map.entry("select", "下拉框"),
            Map.entry("listbox", "下拉框"),
            Map.entry("option", "选项"),
            Map.entry("tab", "标签页"),
            Map.entry("menuitem", "菜单项"),
            Map.entry("switch", "开关"),
            Map.entry("alert", "提示"),
            Map.entry("cell", "单元格"));

    private UiTraceText() {
    }

    /** 动作的自然语言描述；observation 为动作发生前的观察，用于把元素引用解析成文案。 */
    static String describe(String action, Map<String, Object> params, Map<String, Object> observation) {
        Map<String, Object> safe = params == null ? Map.of() : params;
        Target target = target(safe, observation);
        String text = switch (action == null ? "" : action) {
            case "navigate" -> "打开地址 " + dash(str(safe.get("url")));
            case "back" -> "返回上一页";
            case "switch_tab" -> "切换到标签页 " + dash(str(safe.get("handle")));
            case "close_tab" -> "关闭标签页 " + dash(str(safe.get("handle")));
            case "click" -> "点击" + phrase(target, "按钮");
            case "fill" -> "在" + phrase(target, "输入框") + "填写「" + dash(str(safe.get("value"))) + "」";
            case "press" -> "在" + phrase(target, "元素") + "按键 " + dash(str(safe.get("key")));
            case "select" -> "在" + phrase(target, "下拉框") + "选择「" + dash(str(safe.get("value"))) + "」";
            case "hover" -> "悬停在" + phrase(target, "元素");
            case "scroll" -> scroll(safe, target);
            case "find_text" -> "查找文本「" + dash(str(safe.get("value"))) + "」";
            case "wait" -> "等待 " + dash(str(safe.get("seconds"))) + " 秒";
            case "screenshot" -> "截图取证";
            case "dialog" -> ("dismiss".equals(str(safe.get("mode"))) ? "关闭" : "接受") + "弹窗";
            case "evaluate" -> "执行脚本";
            default -> "执行动作 " + dash(action);
        };
        return clip(text, ACTION_MAX);
    }

    /** 人类可读观察摘要：页面标题 / 地址 / 弹窗与提示条 / 元素数 / 截断标记。 */
    static String digest(Map<String, Object> observation) {
        if (observation == null || observation.isEmpty()) {
            return null;
        }
        Map<?, ?> semantic = observation.get("semantic") instanceof Map<?, ?> map ? map : Map.of();
        List<?> dialogs = semantic.get("dialogs") instanceof List<?> list ? list : List.of();
        List<?> toasts = semantic.get("toasts") instanceof List<?> list ? list : List.of();
        List<?> elements = observation.get("elements") instanceof List<?> list ? list : List.of();
        StringBuilder text = new StringBuilder("页面「").append(dash(str(observation.get("title"))))
                .append("」").append(dash(str(observation.get("url"))))
                .append(" · ").append(dialogs.isEmpty() ? "无弹窗" : "弹窗 " + dialogs.size() + " 个")
                .append(" · ").append(toasts.isEmpty() ? "无提示条" : "提示条「" + join(toasts) + "」")
                .append(" · 元素 ").append(elements.size()).append(" 个");
        if (Boolean.TRUE.equals(observation.get("truncated"))) {
            text.append(" · 已截断");
        }
        return clip(text.toString(), 500);
    }

    private static String scroll(Map<String, Object> params, Target target) {
        String direction = str(params.get("direction"));
        String anchor = str(params.get("anchor"));
        if (anchor != null) {
            return "滚动到" + phrase(target, "元素");
        }
        return "滚动".concat(direction == null ? "页面" : " " + dash(direction));
    }

    private static String phrase(Target target, String defaultRole) {
        if (target.name() != null) {
            String role = target.role() == null ? defaultRole : ROLE_LABEL.getOrDefault(target.role(), target.role());
            return "「" + target.name() + "」" + (role == null ? "" : role);
        }
        return target.ref() == null ? "目标元素" : "元素 " + target.ref();
    }

    /** refHint 是模型自述，ref 才在动作前观察内可校验；两者都缺失时退化为无目标文案。 */
    private static Target target(Map<String, Object> params, Map<String, Object> observation) {
        String ref = str(params.get("ref"));
        Map<?, ?> element = element(observation, ref);
        Map<?, ?> hint = params.get("refHint") instanceof Map<?, ?> map ? map : null;
        String hintText = params.get("refHint") instanceof String text ? hintText(text) : null;
        String name = firstNonBlank(
                name(element),
                hint == null ? null : firstNonBlank(str(hint.get("text")), str(hint.get("placeholder")),
                        str(hint.get("selector"))),
                hintText);
        String role = element == null ? null : str(element.get("role"));
        return new Target(name, role, ref);
    }

    private static Map<?, ?> element(Map<String, Object> observation, String ref) {
        if (observation == null || ref == null || !(observation.get("elements") instanceof List<?> elements)) {
            return null;
        }
        for (Object value : elements) {
            if (value instanceof Map<?, ?> element && ref.equals(str(element.get("ref")))) {
                return element;
            }
        }
        return null;
    }

    private static String name(Map<?, ?> element) {
        if (element == null) {
            return null;
        }
        // 占位文案比控件 name 更贴近使用者看到的那句话，优先取它
        return firstNonBlank(str(element.get("text")), str(element.get("placeholder")), str(element.get("name")));
    }

    /** refHint 允许字符串简写（如 placeholder=用户名），按首个等号取值作为元素文案。 */
    private static String hintText(String selector) {
        int split = selector.indexOf('=');
        return split >= 0 && split < selector.length() - 1 ? selector.substring(split + 1).trim() : selector.trim();
    }

    private static String join(List<?> values) {
        return values.stream().map(String::valueOf)
                .map(value -> clip(value, NAME_MAX))
                .reduce((left, right) -> left + " | " + right)
                .orElse("");
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return clip(value.trim(), NAME_MAX);
            }
        }
        return null;
    }

    private static String str(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static String dash(String value) {
        return value == null ? "—" : value;
    }

    private static String clip(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max - 1) + "…";
    }

    private record Target(String name, String role, String ref) {
    }
}
