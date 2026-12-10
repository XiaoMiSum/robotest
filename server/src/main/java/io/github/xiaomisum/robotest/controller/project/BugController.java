package io.github.xiaomisum.robotest.controller.project;

import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.model.dto.request.bug.BugAssignReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.bug.BugAttachmentBindReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.bug.BugCreateReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.bug.BugStatusChangeReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.bug.BugUpdateReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.file.FileUploadIntentReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.bug.BugAttachmentRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.bug.BugDetailRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.bug.BugListRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.bug.BugLogRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileAccessUrlRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileUploadIntentRespDTO;
import io.github.xiaomisum.robotest.service.domain.bug.BugAttachmentService;
import io.github.xiaomisum.robotest.service.domain.bug.BugQueryService;
import io.github.xiaomisum.robotest.service.domain.bug.BugService;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import xyz.migoo.framework.common.pojo.PageResult;
import xyz.migoo.framework.common.pojo.Result;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/project/bugs")
public class BugController {

    @Resource
    private BugService bugService;
    @Resource
    private BugQueryService bugQueryService;
    @Resource
    private BugAttachmentService bugAttachmentService;

    @GetMapping
    public Result<PageResult<BugListRespDTO>> getBugPage(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String severity,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) String bugType,
            @RequestParam(required = false) UUID assigneeId,
            @RequestParam(required = false) UUID reporterId,
            @RequestParam(required = false) UUID resolvedBy,
            @RequestParam(required = false) UUID closedBy,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") Integer pageNo,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return Result.ok(bugQueryService.getBugPage(loginUser.getActiveProjectId(), loginUser.getId(), status, severity, priority,
                bugType, assigneeId, reporterId, resolvedBy, closedBy, keyword, pageNo, pageSize));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Result<String> createBug(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestBody @Valid BugCreateReqDTO reqDTO) {
        return Result.ok(bugService.createBug(loginUser.getActiveProjectId(), loginUser.getId(), reqDTO));
    }

    @GetMapping("/{id}")
    public Result<BugDetailRespDTO> getBugDetail(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id) {
        return Result.ok(bugQueryService.getBugDetail(loginUser.getActiveProjectId(), id, loginUser.getId()));
    }

    @PutMapping("/{id}")
    public Result<Void> updateBug(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id,
            @RequestBody @Valid BugUpdateReqDTO reqDTO) {
        bugService.updateBug(loginUser.getActiveProjectId(), id, loginUser.getId(), reqDTO);
        return Result.ok();
    }

    @GetMapping("/{id}/logs")
    public Result<List<BugLogRespDTO>> getBugLogs(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id) {
        return Result.ok(bugQueryService.getBugLogs(loginUser.getActiveProjectId(), id, loginUser.getId()));
    }

    @PatchMapping("/{id}/status")
    public Result<Void> changeBugStatus(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id,
            @RequestBody @Valid BugStatusChangeReqDTO reqDTO) {
        bugService.changeBugStatus(loginUser.getActiveProjectId(), id, loginUser.getId(), reqDTO);
        return Result.ok();
    }

    @PatchMapping("/{id}/confirm")
    public Result<Void> confirmBug(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id) {
        bugService.confirmBug(loginUser.getActiveProjectId(), id, loginUser.getId());
        return Result.ok();
    }

    @PutMapping("/{id}/assign")
    public Result<Void> assignBug(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id,
            @RequestBody @Valid BugAssignReqDTO reqDTO) {
        bugService.assignBug(loginUser.getActiveProjectId(), id, loginUser.getId(),
                reqDTO.getAssigneeId());
        return Result.ok();
    }

    @PostMapping("/{id}/attachments/upload-intent")
    public Result<FileUploadIntentRespDTO> createAttachmentUploadIntent(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id,
            @RequestBody @Valid FileUploadIntentReqDTO req) {
        return Result.ok(bugAttachmentService.createUploadIntent(loginUser.getActiveProjectId(), id, loginUser.getId(), req));
    }

    @PostMapping("/{id}/attachments")
    @ResponseStatus(HttpStatus.CREATED)
    public Result<BugAttachmentRespDTO> bindAttachment(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id,
            @RequestBody @Valid BugAttachmentBindReqDTO req) {
        return Result.ok(bugAttachmentService.bindAttachment(loginUser.getActiveProjectId(), id, loginUser.getId(), req.getFileId()));
    }

    @GetMapping("/{id}/attachments")
    public Result<List<BugAttachmentRespDTO>> getAttachments(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id) {
        return Result.ok(bugAttachmentService.getAttachments(loginUser.getActiveProjectId(), id, loginUser.getId()));
    }

    @GetMapping("/attachments/{attachmentId}/download-url")
    public Result<FileAccessUrlRespDTO> getAttachmentDownloadUrl(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID attachmentId) {
        return Result.ok(bugAttachmentService.getDownloadUrl(loginUser.getActiveProjectId(), attachmentId, loginUser.getId()));
    }

    @DeleteMapping("/attachments/{attachmentId}")
    public Result<Void> deleteAttachment(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID attachmentId) {
        bugAttachmentService.deleteAttachment(loginUser.getActiveProjectId(), attachmentId, loginUser.getId());
        return Result.ok();
    }
}
