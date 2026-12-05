package io.github.xiaomisum.robotest.controller.project;

import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtEnvironmentSaveReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentConnectionTestRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentDetailRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentListItemRespDTO;
import io.github.xiaomisum.robotest.service.project.FtEnvironmentService;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import xyz.migoo.framework.common.pojo.Result;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/project/ft-environments")
public class FtEnvironmentController {

    @Resource
    private FtEnvironmentService environmentService;

    @GetMapping
    public Result<List<FtEnvironmentListItemRespDTO>> list(
            @AuthenticationPrincipal LoginUser loginUser) {
        return Result.ok(environmentService.list(loginUser.getActiveProjectId(), loginUser.getId()));
    }

    @GetMapping("/{id}")
    public Result<FtEnvironmentDetailRespDTO> detail(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable UUID id) {
        return Result.ok(environmentService.get(loginUser.getActiveProjectId(), loginUser.getId(), id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Result<FtEnvironmentDetailRespDTO> create(
            @AuthenticationPrincipal LoginUser loginUser, @RequestBody @Valid FtEnvironmentSaveReqDTO reqDTO) {
        return Result.ok(environmentService.create(loginUser.getActiveProjectId(), loginUser.getId(), reqDTO));
    }

    @PutMapping("/{id}")
    public Result<FtEnvironmentDetailRespDTO> update(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable UUID id,
            @RequestBody @Valid FtEnvironmentSaveReqDTO reqDTO) {
        return Result.ok(environmentService.update(loginUser.getActiveProjectId(), loginUser.getId(), id, reqDTO));
    }

    @DeleteMapping("/{id}")
    public Result<Boolean> delete(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable UUID id) {
        environmentService.delete(loginUser.getActiveProjectId(), loginUser.getId(), id);
        return Result.ok(true);
    }

    @PutMapping("/{id}/default")
    public Result<Boolean> setDefault(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable UUID id) {
        environmentService.setDefault(loginUser.getActiveProjectId(), loginUser.getId(), id);
        return Result.ok(true);
    }

    @PostMapping("/{id}/test-connection")
    public Result<FtEnvironmentConnectionTestRespDTO> testConnection(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable UUID id) {
        return Result.ok(environmentService.testConnection(
                loginUser.getActiveProjectId(), loginUser.getId(), id));
    }
}
