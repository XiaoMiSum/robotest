package io.github.xiaomisum.robotest.controller.plan;

import io.github.xiaomisum.robotest.model.dto.response.ai.AiExecPrecheckRespDTO;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 隔离 SpringDoc 模型生成与端点路由校验；不启动应用上下文、不导出 runtime spec。 */
class AiExecPrecheckSpringDocTest {

    @Test
    void precheckDto_isResolvedBySpringDocWithContractFieldsAndReasons() {
        Map<String, Schema> schemas = ModelConverters.getInstance().readAll(AiExecPrecheckRespDTO.class);

        Schema schema = schemas.get("AiExecPrecheckRespDTO");
        assertNotNull(schema);
        assertTrue(schemas.values().stream()
                .anyMatch(item -> item.getProperties() != null
                        && item.getProperties().containsKey("actionOutcomeUnknown")));
        assertTrue(schemas.values().stream()
                .anyMatch(item -> item.getProperties() != null
                        && item.getProperties().containsKey("imageInput")));
        // 默认模型 / 默认环境的线上字段名必须是 isDefault（详设 3.7 响应样例）
        assertTrue(schemas.values().stream()
                .anyMatch(item -> item.getProperties() != null
                        && item.getProperties().containsKey("isDefault")));
        assertFalse(schemas.get("ModelOption").getProperties().containsKey("default"));
        assertFalse(schemas.get("EnvironmentOption").getProperties().containsKey("default"));

        List<String> properties = List.copyOf(schema.getProperties().keySet());
        assertTrue(properties.containsAll(List.of("runnable", "blockReason", "blockType",
                "correctableActions", "snapshotRevision", "scopes", "models", "environments",
                "boundEnvironmentId", "boundEnvironmentName",
                "totalAssociated", "candidateCount", "cases", "params", "runner", "progress")));
        assertEquals("UI 执行发起预检结果", schema.getDescription());

        Schema<?> reason = (Schema<?>) schema.getProperties().get("blockReason");
        assertNotNull(reason);
        assertTrue(reason.getEnum().containsAll(List.of("ai_disabled", "plan_not_allowed",
                "duplicate_running", "no_runner", "runner_busy",
                "environment_required", "no_plan_cases")));
        assertFalse(reason.getEnum().contains("image_capability_required"));
        assertTrue(reason.getDescription().contains("no_runner"));

        Schema<?> type = (Schema<?>) schema.getProperties().get("blockType");
        assertNotNull(type);
        assertTrue(type.getEnum().containsAll(List.of("hard", "correctable")));
    }

    @Test
    void controllerExposesDocumentedReadOnlyGetEndpoint() throws Exception {
        assertEquals("/api/project/plans",
                AiExecPrecheckController.class.getAnnotation(RequestMapping.class).value()[0]);
        assertNotNull(AiExecPrecheckController.class.getAnnotation(
                io.swagger.v3.oas.annotations.tags.Tag.class));

        Method method = AiExecPrecheckController.class.getMethod("precheck",
                io.github.xiaomisum.robotest.framework.security.LoginUser.class, java.util.UUID.class);
        GetMapping mapping = method.getAnnotation(GetMapping.class);
        assertNotNull(mapping);
        assertEquals("/{id}/ai-exec/precheck", mapping.value()[0]);
        io.swagger.v3.oas.annotations.Operation operation =
                method.getAnnotation(io.swagger.v3.oas.annotations.Operation.class);
        assertNotNull(operation);
        assertFalse(operation.description().contains("ui_execution_unavailable"));
    }
}
