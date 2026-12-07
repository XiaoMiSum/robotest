package io.github.xiaomisum.robotest.controller.ai;

import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiTaskConfirmReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiTaskExecutionCreateReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiTaskPageReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiTaskSubmitReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiVerdictReviewSubmitReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiActionLogRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskConfirmRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskCountRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskEventsRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskProposalRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiVerdictReviewListRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiVerdictReviewRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileAccessUrlRespDTO;
import io.github.xiaomisum.robotest.service.ai.task.AiTaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import xyz.migoo.framework.common.pojo.PageResult;
import xyz.migoo.framework.common.pojo.Result;

import java.util.UUID;

/**
 * AI 任务资源（总册 3.6，任务 · 执行 · 提案）：仅路由 + 参数校验（C2）。
 * 任务端点不做权限校验（ai:task / ai:confirm 仅前端入口显隐），仅留任务归属可见性（服务层判定）；
 * 上下文经请求头解析后的 LoginUser 传递（C4），不出现在 URL 中。
 */
@RestController
@RequestMapping("/api/ai/tasks")
@Tag(name = "AI 任务", description = "统一任务资源：提交、列表、详情、轨迹、终止 / 再次执行与提案确认")
public class AiTaskController {

    @Resource
    private AiTaskService aiTaskService;

    /** 3.6.2 提交（创建即启动，waitSeconds 同步等待） */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Result<AiTaskRespDTO> submit(@AuthenticationPrincipal LoginUser loginUser,
            @RequestBody @Valid AiTaskSubmitReqDTO reqDTO) {
        return Result.ok(aiTaskService.submit(reqDTO, loginUser.getActiveProjectId(),
                loginUser.getActiveWorkspaceId(), loginUser.getId(), loginUser));
    }

    /** 3.6.3 列表（按 X-Active-Project 头过滤项目内全部任务，未附带时不过滤提交人） */
    @GetMapping
    public Result<PageResult<AiTaskRespDTO>> page(@AuthenticationPrincipal LoginUser loginUser,
            @Valid AiTaskPageReqDTO pageReq) {
        return Result.ok(aiTaskService.page(pageReq, loginUser.getActiveProjectId()));
    }

    /** 顶栏指示器轮询（总册 3.6.3）：进行中任务计数（status = running），过滤口径与列表一致 */
    @GetMapping("/running-count")
    public Result<AiTaskCountRespDTO> runningCount(@AuthenticationPrincipal LoginUser loginUser) {
        return Result.ok(aiTaskService.countActive(loginUser.getActiveProjectId()));
    }

    /** 3.6.3 按文档 / 节点 / 评审 / 计划查询最近一次任务（按类型择一匹配；无匹配 data 为 null） */
    @GetMapping("/{type}/latest")
    public Result<AiTaskRespDTO> getLatestByNode(@AuthenticationPrincipal LoginUser loginUser,
            @PathVariable String type,
            @RequestParam(value = "documentId", required = false) String documentId,
            @RequestParam(value = "nodeId", required = false) String nodeId,
            @RequestParam(value = "reviewId", required = false) String reviewId,
            @RequestParam(value = "planId", required = false) String planId) {
        return Result.ok(aiTaskService.getLatestByNode(type, documentId, nodeId, reviewId, planId,
                loginUser.getActiveProjectId(), loginUser.getId(), loginUser));
    }

    /** 3.6.3 详情（指定执行缺省最新 + 全部执行摘要 + 提案清单摘要 + documentMeta） */
    @GetMapping("/{taskId}")
    public Result<AiTaskRespDTO> getDetail(@AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID taskId,
            @RequestParam(value = "executionId", required = false) UUID executionId) {
        return Result.ok(aiTaskService.getDetail(taskId, executionId, loginUser));
    }

    /** 3.6.3 提案详情（完整内容，键在指定执行的提案中定位，缺省最新一次执行） */
    @GetMapping("/{taskId}/proposals/{proposalKey}")
    public Result<AiTaskProposalRespDTO> getProposal(@AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID taskId, @PathVariable String proposalKey,
            @RequestParam(value = "executionId", required = false) UUID executionId) {
        return Result.ok(aiTaskService.getProposal(taskId, proposalKey, executionId, loginUser));
    }

    /** 3.6.4 轨迹查询（afterSeq 游标增量，默认 200 上限 500） */
    @GetMapping("/{taskId}/executions/{executionId}/events")
    public Result<AiTaskEventsRespDTO> getEvents(@AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID taskId, @PathVariable UUID executionId,
            @RequestParam(value = "afterSeq", required = false) Integer afterSeq,
            @RequestParam(value = "pageSize", required = false) Integer pageSize) {
        return Result.ok(aiTaskService.getEvents(taskId, executionId, afterSeq, pageSize, loginUser));
    }

    /** 3.10 UI 执行动作明细分页（仅 ui_execution；凭证与成员校验在服务层） */
    @GetMapping("/{taskId}/action-logs")
    public Result<PageResult<AiActionLogRespDTO>> getActionLogs(@AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID taskId,
            @RequestParam(value = "executionId", required = false) UUID executionId,
            @RequestParam(value = "snapshotNodeId", required = false) UUID snapshotNodeId,
            @RequestParam(value = "pageNo", required = false) Integer pageNo,
            @RequestParam(value = "pageSize", required = false) Integer pageSize) {
        return Result.ok(aiTaskService.getActionLogs(taskId, executionId, snapshotNodeId, pageNo, pageSize,
                loginUser));
    }

    /** 3.10 截图对象 key 换签（ref 必须命中本任务轨迹，未命中 1000011052） */
    @Operation(summary = "UI 执行截图换签", description = "按 action-logs 返回的 screenshotRef 换取临时访问 URL；仅 ui_execution 任务，URL 不持久化。")
    @GetMapping("/{taskId}/screenshots/access-url")
    public Result<FileAccessUrlRespDTO> screenshotAccessUrl(@AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID taskId, @RequestParam String ref) {
        return Result.ok(aiTaskService.screenshotAccessUrl(taskId, ref, loginUser));
    }

    /** 3.10.1 判定复核清单（executionId 缺省最新；非 UI 任务或无 AI 判定返回空集合） */
    @GetMapping("/{taskId}/verdict-reviews")
    public Result<AiVerdictReviewListRespDTO> getVerdictReviews(@AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID taskId,
            @RequestParam(value = "executionId", required = false) UUID executionId) {
        return Result.ok(aiTaskService.getVerdictReviews(taskId, executionId, loginUser));
    }

    /** 3.10.1 提交复核结论（recordId 必须命中当前执行且未复核，否则 1000011053） */
    @PostMapping("/{taskId}/verdict-reviews/{recordId}")
    public Result<AiVerdictReviewRespDTO> submitVerdictReview(@AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID taskId, @PathVariable UUID recordId,
            @RequestBody @Valid AiVerdictReviewSubmitReqDTO reqDTO) {
        return Result.ok(aiTaskService.submitVerdictReview(taskId, recordId, reqDTO, loginUser));
    }

    /** 3.6.4 终止执行（执行与任务置 aborted，终止原因「用户中止」） */
    @PostMapping("/{taskId}/executions/{executionId}/abort")
    public Result<AiTaskRespDTO> abort(@AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID taskId, @PathVariable UUID executionId) {
        return Result.ok(aiTaskService.abort(taskId, executionId, loginUser));
    }

    /** 3.6.4 再次执行（新建执行实例，复用原执行模型） */
    @PostMapping("/{taskId}/executions")
    @ResponseStatus(HttpStatus.CREATED)
    public Result<AiTaskRespDTO> reExecute(@AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID taskId, @RequestBody(required = false) AiTaskExecutionCreateReqDTO reqDTO) {
        return Result.ok(aiTaskService.reExecute(taskId, reqDTO, loginUser));
    }

    /** 3.6.5 提案确认（批量逐项、逐项事务，整体 200 逐项成败） */
    @PostMapping("/{taskId}/proposals/confirm")
    public Result<AiTaskConfirmRespDTO> confirm(@AuthenticationPrincipal LoginUser loginUser,
            @PathVariable UUID taskId, @RequestBody @Valid AiTaskConfirmReqDTO reqDTO) {
        return Result.ok(aiTaskService.confirm(taskId, reqDTO, loginUser));
    }
}
