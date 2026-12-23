package io.github.xiaomisum.robotest.controller;

import io.github.xiaomisum.robotest.controller.ai.AiRunnerConfigController;
import io.github.xiaomisum.robotest.controller.ai.AiTaskController;
import io.github.xiaomisum.robotest.controller.plan.AiExecPrecheckController;
import io.github.xiaomisum.robotest.controller.project.FtPresetActionsController;
import io.github.xiaomisum.robotest.framework.config.OpenApiConfig;
import io.github.xiaomisum.robotest.service.ai.task.AiTaskService;
import io.github.xiaomisum.robotest.service.ai.ui.AiExecPrecheckService;
import io.github.xiaomisum.robotest.service.project.FtPresetActionsService;
import io.github.xiaomisum.robotest.service.runner.AiRunnerConfigAdminService;
import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitWebConfig(AiUiOpenApiTest.MvcOnly.class)
class AiUiOpenApiTest {
    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableConfigurationProperties(SpringDocConfigProperties.class)
    @Import({OpenApiConfig.class, SpringDocConfiguration.class, SpringDocWebMvcConfiguration.class,
            AiExecPrecheckController.class, AiRunnerConfigController.class,
            FtPresetActionsController.class, AiTaskController.class})
    static class MvcOnly {}

    @MockitoBean
    AiTaskService aiTaskService;
    @MockitoBean
    AiExecPrecheckService precheck;
    @MockitoBean
    AiRunnerConfigAdminService runnerConfigAdminService;
    @MockitoBean
    FtPresetActionsService presets;

    @Test
    void generatesAiUiSpecWithoutStartingTheApplication(@Autowired WebApplicationContext context) throws Exception {
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.schemas.FtPresetActionDTO.properties.params.description")
                        .value("原语参数。select 保存时须提供非空白字符串 hint 和 value；value 按原值精确匹配选项。"))
                .andExpect(jsonPath("$.paths['/api/project/plans/{id}/ai-exec/precheck'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/api/ai/tasks/{taskId}/action-logs'].get.parameters[*].name",
                        hasItems("executionId", "snapshotNodeId")))
                .andExpect(jsonPath("$.paths['/api/ai/tasks/{taskId}/screenshots/access-url'].get.parameters[*].name",
                        hasItems("taskId", "ref")))
                .andExpect(jsonPath("$.components.schemas.FileAccessUrlRespDTO.properties.url").exists())
                .andExpect(jsonPath("$.components.schemas.AiActionLogRespDTO.properties.observationDigest").exists())
                .andExpect(jsonPath("$.components.schemas.AiExecPrecheckRespDTO.properties.blockReason.enum",
                        hasItems("no_runner", "runner_busy")))
                .andExpect(jsonPath("$.paths['/api/ai/runner-config'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/api/ai/runner-instances/mine']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/ai/runner/screenshots']").doesNotExist())
                .andReturn().getResponse();

        Files.write(Path.of("target", "ai-ui-openapi.json"), response.getContentAsByteArray());
    }
}
