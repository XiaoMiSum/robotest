package io.github.xiaomisum.robotest.controller.ai;

import io.github.xiaomisum.robotest.service.websocket.runner.RunnerScreenshotService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import xyz.migoo.framework.common.pojo.Result;

import java.io.IOException;

@RestController
@SecurityScheme(name = "RunnerUploadGrant", type = SecuritySchemeType.HTTP, scheme = "bearer",
        description = "session.start 下发的不透明截图上传授权，不接受用户 JWT。")
public class RunnerScreenshotController {
    private final RunnerScreenshotService screenshots;

    public RunnerScreenshotController(RunnerScreenshotService screenshots) {
        this.screenshots = screenshots;
    }

    @Operation(summary = "上传 Runner 批次截图", description = "Authorization 使用独立的上传授权；两个关联头必须且只能传一个。",
            security = @SecurityRequirement(name = "RunnerUploadGrant"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary"))),
            responses = {@ApiResponse(responseCode = "200", description = "返回已登记的截图对象引用", useReturnTypeSchema = true),
                    @ApiResponse(responseCode = "400", description = "无效关联头或 PNG"),
                    @ApiResponse(responseCode = "401", description = "上传授权无效"),
                    @ApiResponse(responseCode = "409", description = "等待项不匹配或重复上传"),
                    @ApiResponse(responseCode = "413", description = "请求体超限"),
                    @ApiResponse(responseCode = "429", description = "达到上传限制")})
    @PostMapping(path = RunnerScreenshotService.PATH, consumes = "image/png", produces = "application/json")
    public ResponseEntity<Result<ScreenshotResponse>> upload(
            @Parameter(hidden = true) @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(name = "X-Runner-Request-Id", required = false) String requestId,
            @RequestHeader(name = "X-Runner-Budget-Seq", required = false) String budgetSeq,
            HttpServletRequest request) throws IOException {
        try {
            return ResponseEntity.ok(Result.ok(new ScreenshotResponse(
                    screenshots.upload(authorization, requestId, budgetSeq, request.getInputStream()))));
        } catch (RunnerScreenshotService.Rejected rejected) {
            return ResponseEntity.status(rejected.status())
                    .body(Result.error(rejected.status().value(), rejected.getMessage()));
        }
    }

    public record ScreenshotResponse(String screenshotRef) {}
}
