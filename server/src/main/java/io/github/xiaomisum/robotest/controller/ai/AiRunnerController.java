package io.github.xiaomisum.robotest.controller.ai;

import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerInstanceMineRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerOwnerTokenRespDTO;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerOwnerTokenIssuer;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import xyz.migoo.framework.common.pojo.Result;

/**
 * 本机执行端状态查询（AI UI 详设 3.12）：仅路由，用户身份从 LoginUser 读取（C4）。
 */
@RestController
@RequestMapping("/api/ai/runner-instances")
@Tag(name = "AI 执行端", description = "本机执行端注册状态查询")
public class AiRunnerController {

    @Resource
    private RunnerInstanceService runnerInstanceService;
    @Resource
    private RunnerOwnerTokenIssuer runnerOwnerTokenIssuer;

    @GetMapping("/mine")
    public Result<RunnerInstanceMineRespDTO> mine(@AuthenticationPrincipal LoginUser loginUser) {
        return Result.ok(runnerInstanceService.findMine(loginUser.getId()));
    }

    /** 桌面版拉起本机执行端前按登录态换取短时注册凭据（详设 3.13）。 */
    @PostMapping("/owner-token")
    public Result<RunnerOwnerTokenRespDTO> ownerToken(@AuthenticationPrincipal LoginUser loginUser) {
        return Result.ok(runnerOwnerTokenIssuer.issue(loginUser.getId()));
    }
}
