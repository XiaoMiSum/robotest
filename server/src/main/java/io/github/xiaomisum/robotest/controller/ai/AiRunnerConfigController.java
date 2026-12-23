package io.github.xiaomisum.robotest.controller.ai;

import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiRunnerConfigTestReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiRunnerConfigUpdateReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiRunnerConfigRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiRunnerConfigTestRespDTO;
import io.github.xiaomisum.robotest.service.runner.AiRunnerConfigAdminService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import xyz.migoo.framework.common.pojo.Result;

/**
 * 执行端编排配置路由（AI UI 详设 3.11，仅路由 + 参数校验，C2）；
 * 管理端全局单例，不携带工作空间 / 项目上下文头（C4）。
 */
@RestController
@RequestMapping("/api/ai/runner-config")
@Tag(name = "AI 执行端编排配置", description = "执行端编排配置查询、保存与连接测试")
public class AiRunnerConfigController {

    @Resource
    private AiRunnerConfigAdminService adminService;

    @GetMapping
    public Result<AiRunnerConfigRespDTO> get() {
        return Result.ok(adminService.get());
    }

    @PutMapping
    public Result<AiRunnerConfigRespDTO> update(@AuthenticationPrincipal LoginUser loginUser,
            @RequestBody @Valid AiRunnerConfigUpdateReqDTO reqDTO, HttpServletRequest request) {
        return Result.ok(adminService.update(reqDTO, loginUser, request));
    }

    @PostMapping("/test")
    public Result<AiRunnerConfigTestRespDTO> test(@AuthenticationPrincipal LoginUser loginUser,
            @RequestBody @Valid AiRunnerConfigTestReqDTO reqDTO, HttpServletRequest request) {
        return Result.ok(adminService.test(reqDTO, loginUser, request));
    }
}
