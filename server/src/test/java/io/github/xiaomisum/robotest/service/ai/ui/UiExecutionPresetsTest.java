package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.model.entity.plan.FtPresetActions;
import io.github.xiaomisum.robotest.repository.plan.FtPresetActionsMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UiExecutionPresetsTest {
    private final FtPresetActionsMapper projects = mock(FtPresetActionsMapper.class);
    private final UiExecutionPresets presets = new UiExecutionPresets(projects);

    @Test
    void overridePreservesExactValueAndDisabledDoesNotLookUpProjectPreset() {
        var environment = new FtEnvironment();
        environment.setPresetMode("override");
        environment.setInitialActions(List.of(step("select", Map.of("hint", "placeholder=地区", "value", " cn-east "))));

        assertEquals(Map.of("source", "environment", "steps", List.of(Map.of("action", "select", "params",
                Map.of("refHint", Map.of("placeholder", "地区"), "value", " cn-east ")))), presets.freeze(environment));
        environment.setPresetMode("disabled");
        assertEquals(Map.of(), presets.freeze(environment));
        verifyNoInteractions(projects);
    }

    @Test
    void overrideSupportsStructuredHintFields() {
        var environment = new FtEnvironment();
        environment.setPresetMode("override");
        environment.setInitialActions(List.of(
                step("fill", Map.of("hintType", "placeholder", "hintValue", "用户名", "mode", "text", "text", "admin")),
                step("find_text", Map.of("hintValue", "欢迎回来"))));

        assertEquals(Map.of("source", "environment", "steps", List.of(
                Map.of("action", "fill", "params",
                        Map.of("refHint", Map.of("placeholder", "用户名"), "value", "admin")),
                Map.of("action", "find_text", "params", Map.of("value", "欢迎回来")))), presets.freeze(environment));
    }

    @Test
    void inheritedLegacySelectProducesFailureWithoutPartialSteps() {
        var environment = new FtEnvironment();
        environment.setProjectId(UUID.randomUUID());
        environment.setPresetMode("inherit");
        var project = new FtPresetActions();
        project.setSteps(List.of(step("wait", Map.of("seconds", 1)), step("select", Map.of("hint", "地区"))));
        when(projects.findByProjectId(environment.getProjectId())).thenReturn(project);

        assertEquals(Map.of("failedStep", 1, "reason", "preset_failed", "message", "预置参数不完整"),
                presets.freeze(environment));
    }

    @Test
    void navigateUsesSingleEnvironmentEntryAndIgnoresLegacyEntryName() {
        var environment = new FtEnvironment();
        environment.setPresetMode("override");
        environment.setEntryUrl("https://staging.example.com/login");
        environment.setInitialActions(List.of(step("navigate", Map.of("entryName", "已废弃入口"))));

        assertEquals(Map.of("source", "environment", "steps", List.of(
                        Map.of("action", "navigate", "params", Map.of("url", "https://staging.example.com/login")))),
                presets.freeze(environment));
    }

    @Test
    void accountFillBindsSingleEnvironmentAccountAsInternalDefaultAlias() {
        var account = new FtEnvironment.Account();
        account.setUsername("admin");
        account.setPassword("cipher");
        var environment = new FtEnvironment();
        environment.setPresetMode("override");
        environment.setEntryUrl("https://staging.example.com");
        environment.setAccount(account);
        environment.setInitialActions(List.of(step("fill",
                Map.of("hintType", "placeholder", "hintValue", "密码", "mode", "account",
                        "credentialAlias", "已废弃别名"))));

        assertEquals(Map.of("source", "environment", "steps", List.of(
                        Map.of("action", "fill", "credentialAlias", "default", "params",
                                Map.of("refHint", Map.of("placeholder", "密码"), "value", "{{default}}")))),
                presets.freeze(environment));
    }

    @Test
    void accountFillWithoutConfiguredAccountFails() {
        var environment = new FtEnvironment();
        environment.setPresetMode("override");
        environment.setEntryUrl("https://staging.example.com");
        environment.setInitialActions(List.of(step("fill",
                Map.of("hintType", "placeholder", "hintValue", "密码", "mode", "account"))));

        var result = presets.freeze(environment);
        assertEquals("preset_unresolved", result.get("reason"));
        assertTrue(String.valueOf(result.get("message")).contains("未配置测试账号"));
    }

    private FtEnvironment.PresetAction step(String action, Map<String, Object> params) {
        var step = new FtEnvironment.PresetAction();
        step.setAction(action);
        step.setParams(params);
        return step;
    }
}
