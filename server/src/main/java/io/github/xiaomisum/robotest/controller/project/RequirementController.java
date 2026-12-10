package io.github.xiaomisum.robotest.controller.project;

import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.model.dto.request.requirement.RequirementCreateReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.requirement.RequirementImportByFileIdReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.requirement.RequirementPageReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.requirement.RequirementUpdateReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileUploadIntentRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.requirement.RequirementChangeLogRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.requirement.RequirementDetailRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.requirement.RequirementListRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.requirement.RequirementSplitRecordRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.requirement.RequirementSplitSubmitRespDTO;
import io.github.xiaomisum.robotest.service.domain.requirement.RequirementService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import xyz.migoo.framework.common.pojo.PageParam;
import xyz.migoo.framework.common.pojo.PageResult;
import xyz.migoo.framework.common.pojo.Result;

import java.util.UUID;

/**
 * 需求条目接口（详设 3.x）：仅路由 + 参数校验（C2）。
 */
@RestController
@RequestMapping("/api/project/requirements")
@Tag(name = "需求管理", description = "需求条目 CRUD、状态机、变更与拆解记录")
public class RequirementController {

    @Resource
    private RequirementService requirementService;

    @GetMapping
    public Result<PageResult<RequirementListRespDTO>> getRequirementPage(
            @AuthenticationPrincipal LoginUser loginUser,
            @Valid RequirementPageReqDTO pageReq) {
        return Result.ok(requirementService.page(pageReq, loginUser.getActiveProjectId()));
    }

    @GetMapping("/{id}")
    public Result<RequirementDetailRespDTO> getRequirementDetail(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id) {
        return Result.ok(requirementService.getDetail(id, loginUser.getActiveProjectId()));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Result<RequirementDetailRespDTO> createRequirement(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestBody @Valid RequirementCreateReqDTO reqDTO) {
        return Result.ok(requirementService.create(loginUser.getActiveProjectId(), loginUser.getId(), reqDTO));
    }

    @PutMapping("/{id}")
    public Result<RequirementDetailRespDTO> updateRequirement(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id,
            @RequestBody @Valid RequirementUpdateReqDTO reqDTO) {
        return Result.ok(requirementService.update(id, loginUser.getActiveProjectId(), loginUser.getId(), reqDTO));
    }

    @PostMapping("/{id}/confirm")
    public Result<RequirementDetailRespDTO> confirmRequirement(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id) {
        return Result.ok(requirementService.confirm(id, loginUser.getActiveProjectId(), loginUser.getId()));
    }

    @PostMapping("/{id}/archive")
    public Result<RequirementDetailRespDTO> archiveRequirement(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id) {
        return Result.ok(requirementService.archive(id, loginUser.getActiveProjectId(), loginUser.getId()));
    }

    @PostMapping("/{id}/unarchive")
    public Result<RequirementDetailRespDTO> unarchiveRequirement(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id) {
        return Result.ok(requirementService.unarchive(id, loginUser.getActiveProjectId(), loginUser.getId()));
    }

    /** 导入需求文档：创建上传意向（presigned 直连）。 */
    @PostMapping("/import/upload-intent")
    public Result<FileUploadIntentRespDTO> importUploadIntent(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestBody @Valid io.github.xiaomisum.robotest.model.dto.request.file.FileUploadIntentReqDTO req) {
        return Result.ok(requirementService.createImportUploadIntent(req, loginUser.getId()));
    }

    /** 导入需求文档（详设 4.10）：提交已完成上传的 fileId。 */
    @PostMapping("/import")
    public Result<RequirementSplitSubmitRespDTO> importRequirements(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestBody @Valid RequirementImportByFileIdReqDTO req) {
        return Result.ok(requirementService.importByFileId(req.getFileId(), loginUser.getActiveProjectId(),
                loginUser.getId()));
    }

    @GetMapping("/{id}/change-logs")
    public Result<PageResult<RequirementChangeLogRespDTO>> getChangeLogs(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "1") Integer pageNo,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return Result.ok(requirementService.getChangeLogs(id, loginUser.getActiveProjectId(),
                pageParam(pageNo, pageSize)));
    }

    @GetMapping("/split-records")
    public Result<PageResult<RequirementSplitRecordRespDTO>> getSplitRecords(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String sourceType,
            @RequestParam(defaultValue = "1") Integer pageNo,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return Result.ok(requirementService.getSplitRecords(loginUser.getActiveProjectId(), status, sourceType,
                pageParam(pageNo, pageSize)));
    }

    private static PageParam pageParam(Integer pageNo, Integer pageSize) {
        return new PageParam() {
            {
                setPageNo(pageNo);
                setPageSize(pageSize);
            }
        };
    }
}
