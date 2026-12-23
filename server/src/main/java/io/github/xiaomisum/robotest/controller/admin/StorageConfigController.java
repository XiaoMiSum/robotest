package io.github.xiaomisum.robotest.controller.admin;

import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.model.dto.request.file.StorageConfigUpdateReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.StorageConfigRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.StorageConfigTestRespDTO;
import io.github.xiaomisum.robotest.service.domain.file.StorageConfigAdminService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import xyz.migoo.framework.common.pojo.Result;

/**
 * 对象存储配置路由（文件管理详设 3.1，仅路由 + 参数校验，C2）；
 * 管理端全局单例，不携带工作空间 / 项目上下文头（C4）。
 */
@RestController
@RequestMapping("/api/admin/storage-config")
@Tag(name = "对象存储配置", description = "对象存储连接配置查询、保存与连接测试")
public class StorageConfigController {

    @Resource
    private StorageConfigAdminService adminService;

    @GetMapping
    @PreAuthorize("hasAnyAuthority('file:view')")
    public Result<StorageConfigRespDTO> get() {
        return Result.ok(adminService.get());
    }

    @PutMapping
    @PreAuthorize("hasAnyAuthority('file:view')")
    public Result<StorageConfigRespDTO> update(@AuthenticationPrincipal LoginUser loginUser,
            @RequestBody @Valid StorageConfigUpdateReqDTO reqDTO, HttpServletRequest request) {
        return Result.ok(adminService.update(reqDTO, loginUser, request));
    }

    @PostMapping("/test")
    @PreAuthorize("hasAnyAuthority('file:view')")
    public Result<StorageConfigTestRespDTO> test(@AuthenticationPrincipal LoginUser loginUser,
            HttpServletRequest request) {
        return Result.ok(adminService.test(loginUser, request));
    }
}
