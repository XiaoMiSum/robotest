package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.repository.plan.FtPresetActionsMapper;
import io.github.xiaomisum.robotest.service.project.FtPresetActionValidator;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
class UiExecutionPresets {
    private final FtPresetActionsMapper projectPresets;

    UiExecutionPresets(FtPresetActionsMapper projectPresets) {
        this.projectPresets = projectPresets;
    }

    Map<String, Object> freeze(FtEnvironment environment) {
        String mode = environment.getPresetMode();
        if ("disabled".equals(mode)) {
            return Map.of();
        }
        boolean override = "override".equals(mode);
        var project = override ? null : projectPresets.findByProjectId(environment.getProjectId());
        var actions = override ? environment.getInitialActions() : project == null ? null : project.getSteps();
        if (actions == null || actions.isEmpty()) {
            return Map.of();
        }
        if (actions.size() > 20) {
            return failure(20, "preset_failed", "预置步骤超出上限");
        }
        List<Map<String, Object>> steps = new ArrayList<>();
        for (var action : actions) {
            try {
                steps.add(resolve(action, environment));
            } catch (Unresolved e) {
                return failure(steps.size(), "preset_unresolved", e.getMessage());
            } catch (IllegalArgumentException e) {
                return failure(steps.size(), "preset_failed", "预置参数不完整");
            }
        }
        return Map.of("source", override ? "environment" : "project", "steps", List.copyOf(steps));
    }

    private Map<String, Object> resolve(FtEnvironment.PresetAction action, FtEnvironment environment) {
        if (action == null || action.getAction() == null || action.getParams() == null) {
            throw new IllegalArgumentException();
        }
        var params = action.getParams();
        if ("fill".equals(action.getAction())
                && (params.containsKey("credentialAlias") || "account".equals(params.get("mode")))) {
            String alias = required(params, "credentialAlias");
            if (!FtPresetActionValidator.aliases(environment.getAccounts()).contains(alias)) {
                throw new Unresolved("预置账号引用不存在");
            }
            return Map.of("action", "fill", "credentialAlias", alias, "params",
                    Map.of("refHint", hint(locatorHint(params)), "value", "{{" + alias + "}}"));
        }
        var wire = switch (action.getAction()) {
            case "navigate" -> {
                String name = required(params, "entryName");
                var entry = environment.getEntryUrls().stream().filter(item -> name.equals(item.getName())).findFirst()
                        .orElseThrow(() -> new Unresolved("入口引用不存在"));
                yield Map.of("url", entry.getUrl());
            }
            case "click" -> Map.of("refHint", hint(locatorHint(params)));
            case "select" -> {
                if (!FtPresetActionValidator.hasSelectParams(params)) {
                    throw new IllegalArgumentException();
                }
                yield Map.of("refHint", hint(locatorHint(params)), "value", required(params, "value"));
            }
            case "find_text" -> {
                String text = FtPresetActionValidator.rawTextOf(params);
                if (text == null) {
                    throw new IllegalArgumentException();
                }
                yield Map.of("value", text);
            }
            case "press" -> Map.of("key", required(params, "key"));
            case "wait" -> {
                if (!(params.get("seconds") instanceof Number seconds)
                        || !(seconds.doubleValue() >= 1 && seconds.doubleValue() <= 10)) {
                    throw new IllegalArgumentException();
                }
                yield Map.of("seconds", seconds);
            }
            case "fill" -> Map.of("refHint", hint(locatorHint(params)), "value", required(params, "text"));
            default -> throw new IllegalArgumentException();
        };
        return Map.of("action", action.getAction(), "params", wire);
    }

    private static String locatorHint(Map<String, Object> params) {
        String value = FtPresetActionValidator.hintOf(params);
        if (value == null) {
            throw new IllegalArgumentException();
        }
        return value;
    }

    private static Map<String, String> hint(String input) {
        String value = input.strip();
        String key = "text";
        if (value.startsWith("placeholder=")) {
            key = "placeholder";
            value = value.substring("placeholder=".length());
        } else if (value.startsWith("text=")) {
            value = value.substring("text=".length());
        }
        if (value.isBlank()) {
            throw new IllegalArgumentException();
        }
        return Map.of(key, value);
    }

    private static String required(Map<String, Object> params, String key) {
        if (params.get(key) instanceof String value && !value.isBlank()) {
            return value;
        }
        throw new IllegalArgumentException();
    }

    private static Map<String, Object> failure(int index, String reason, String message) {
        return Map.of("failedStep", index, "reason", reason, "message", message);
    }

    private static class Unresolved extends RuntimeException {
        Unresolved(String message) {
            super(message);
        }
    }
}
