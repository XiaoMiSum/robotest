package io.github.xiaomisum.robotest.controller.plan;

import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiExecPrecheckRespDTO;
import io.github.xiaomisum.robotest.service.ai.ui.AiExecPrecheckService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import xyz.migoo.framework.common.pojo.Result;

import java.util.UUID;

/**
 * UI 执行预检（详设 3.7）：仅路由；成员校验与资源读取在 Service（C2）。
 */
@RestController
@RequestMapping("/api/project/plans")
@Tag(name = "UI 执行预检", description = "发起 AI UI 批次前的只读校验与冻结结构提示")
public class AiExecPrecheckController {

    @Resource
    private AiExecPrecheckService aiExecPrecheckService;

    @GetMapping("/{id}/ai-exec/precheck")
    @Operation(summary = "UI 执行预检", description = "只读提示；不写库、不抢占执行端、不返回账号凭据；批次执行不可用时返回 ui_execution_unavailable 硬阻断，不按 no_runner 处理")
    public Result<AiExecPrecheckRespDTO> precheck(@AuthenticationPrincipal LoginUser loginUser,
                                                  @PathVariable UUID id) {
        return Result.ok(aiExecPrecheckService.precheck(loginUser.getActiveProjectId(),
                loginUser.getActiveWorkspaceId(), id, loginUser.getId()));
    }
}
