package io.github.xiaomisum.robotest.controller.admin;

import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.framework.security.RunnerUploadAuthFilter;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.service.runner.RunnerCredentialIssuer;
import io.github.xiaomisum.robotest.model.dto.request.file.FileMultipartCompleteReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.file.FileMultipartPartUrlsReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.file.FilePageReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.file.FileUploadIntentReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileAccessUrlRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileCompleteRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileResourceRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileUploadIntentRespDTO;
import io.github.xiaomisum.robotest.service.domain.file.FileResourceService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;
import xyz.migoo.framework.common.pojo.PageResult;
import xyz.migoo.framework.common.pojo.Result;

import java.util.UUID;

/**
 * 文件管理（文件管理详设 4.1）：泛化附件资源，presigned 直连上传。
 */
@RestController
@RequestMapping("/api/files")
public class FileController {

    @Resource
    private FileResourceService fileResourceService;

    @PostMapping("/upload-intents")
    @PreAuthorize("isAuthenticated()")
    public Result<FileUploadIntentRespDTO> uploadIntent(@AuthenticationPrincipal LoginUser loginUser,
                                                        @Valid @RequestBody FileUploadIntentReqDTO req,
                                                        HttpServletRequest request) {
        // Runner 上传凭据仅允许截图用途，其余用途按 FILE_NOT_FOUND 处理，避免探测
        if (Boolean.TRUE.equals(request.getAttribute(RunnerUploadAuthFilter.UPLOAD_AUTH_ATTRIBUTE))
                && !RunnerCredentialIssuer.UPLOAD_PURPOSE_SCREENSHOT.equals(req.getPurpose())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_NOT_FOUND);
        }
        return Result.ok(fileResourceService.createUploadIntent(req, loginUser.getId()));
    }

    @PostMapping("/{id}/multipart/part-urls")
    @PreAuthorize("isAuthenticated()")
    public Result<java.util.Map<String, Object>> multipartPartUrls(@AuthenticationPrincipal LoginUser loginUser,
                                                                   @PathVariable UUID id,
                                                                   @Valid @RequestBody FileMultipartPartUrlsReqDTO req) {
        return Result.ok(fileResourceService.getPresignUploadPartUrls(id, req.getPartNumbers(), loginUser.getId()));
    }

    @PostMapping("/{id}/complete")
    @PreAuthorize("isAuthenticated()")
    public Result<FileCompleteRespDTO> complete(@AuthenticationPrincipal LoginUser loginUser,
                                                @PathVariable UUID id,
                                                @RequestBody(required = false) FileMultipartCompleteReqDTO req) {
        return Result.ok(fileResourceService.complete(id, req, loginUser.getId()));
    }

    @PostMapping("/{id}/abort")
    @PreAuthorize("isAuthenticated()")
    public Result<Void> abort(@AuthenticationPrincipal LoginUser loginUser, @PathVariable UUID id) {
        fileResourceService.abort(id, loginUser.getId());
        return Result.ok();
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('file:view')")
    public Result<PageResult<FileResourceRespDTO>> page(@Valid FilePageReqDTO query) {
        return Result.ok(fileResourceService.page(query));
    }

    @GetMapping("/{id}/preview-url")
    @PreAuthorize("isAuthenticated()")
    public Result<FileAccessUrlRespDTO> previewUrl(@PathVariable UUID id) {
        return Result.ok(fileResourceService.previewUrl(id));
    }

    @GetMapping("/{id}/content")
    @PreAuthorize("isAuthenticated()")
    public Result<FileAccessUrlRespDTO> contentUrl(@PathVariable UUID id) {
        return Result.ok(fileResourceService.previewUrl(id));
    }

    @GetMapping("/{id}/download-url")
    @PreAuthorize("isAuthenticated()")
    public Result<FileAccessUrlRespDTO> downloadUrl(@PathVariable UUID id) {
        return Result.ok(fileResourceService.downloadUrl(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('file:delete')")
    public Result<Void> delete(@PathVariable UUID id) {
        fileResourceService.delete(id);
        return Result.ok();
    }
}
