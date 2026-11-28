package io.github.xiaomisum.robotest.controller.plan;

import io.github.xiaomisum.robotest.model.dto.response.ai.AiExecPrecheckRespDTO;
import io.swagger.v3.core.converter.ModelConverters;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 实际 SpringDoc/Swagger 模型生成与端点路由校验。 */
class AiExecPrecheckSpringDocTest {

    @Test
    void precheckDto_isResolvedBySpringDocWithContractFields() {
        Map<String, io.swagger.v3.oas.models.media.Schema> schemas =
                ModelConverters.getInstance().readAll(AiExecPrecheckRespDTO.class);

        io.swagger.v3.oas.models.media.Schema schema = schemas.get("AiExecPrecheckRespDTO");
        assertNotNull(schema);
        assertTrue(schemas.values().stream()
                .anyMatch(item -> item.getProperties() != null
                        && item.getProperties().containsKey("actionOutcomeUnknown")));
        assertTrue(schemas.values().stream()
                .anyMatch(item -> item.getProperties() != null
                        && item.getProperties().containsKey("imageInput")));

        List<String> properties = List.copyOf(schema.getProperties().keySet());
        assertTrue(properties.containsAll(List.of("runnable", "blockReason", "blockType",
                "correctableActions", "snapshotRevision", "scopes", "models", "environments",
                "boundEnvironmentId", "boundEnvironmentName", "legacyEnvironmentText",
                "totalAssociated", "candidateCount", "cases", "params", "runner", "progress")));
        assertEquals("UI 执行发起预检结果", schema.getDescription());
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
        assertNotNull(method.getAnnotation(io.swagger.v3.oas.annotations.Operation.class));
    }
}
