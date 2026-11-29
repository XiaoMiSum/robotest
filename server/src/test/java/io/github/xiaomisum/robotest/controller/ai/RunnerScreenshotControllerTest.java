package io.github.xiaomisum.robotest.controller.ai;

import io.github.xiaomisum.robotest.service.websocket.runner.RunnerScreenshotService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RunnerScreenshotControllerTest {

    @Test
    void forwardsRawUploadWithoutBrowserContextAndReturnsObjectReference() throws Exception {
        var service = mock(RunnerScreenshotService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new RunnerScreenshotController(service)).build();
        when(service.upload(eq("Bearer fixture"), isNull(), eq("3"), any())).thenReturn("ai-ui/test.png");

        mvc.perform(post(RunnerScreenshotService.PATH).contentType("image/png")
                        .header("Authorization", "Bearer fixture").header("X-Runner-Budget-Seq", "3")
                        .content(new byte[]{1, 2, 3}))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.screenshotRef").value("ai-ui/test.png"));
        verify(service).upload(eq("Bearer fixture"), isNull(), eq("3"), any());
    }
}
