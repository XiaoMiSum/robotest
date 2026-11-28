package io.github.xiaomisum.robotest.controller.project;

import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtPresetActionsSaveReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtPresetActionsRespDTO;
import io.github.xiaomisum.robotest.service.project.FtPresetActionsService;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import xyz.migoo.framework.common.pojo.Result;

@RestController
@RequestMapping("/api/project/ft-preset-actions")
public class FtPresetActionsController {

    @Resource
    private FtPresetActionsService presetActionsService;

    @GetMapping
    public Result<FtPresetActionsRespDTO> get(@AuthenticationPrincipal LoginUser loginUser) {
        return Result.ok(presetActionsService.get(loginUser.getActiveProjectId(), loginUser.getId()));
    }

    @PutMapping
    public Result<Boolean> save(@AuthenticationPrincipal LoginUser loginUser,
            @RequestBody @Valid FtPresetActionsSaveReqDTO reqDTO) {
        presetActionsService.save(loginUser.getActiveProjectId(), loginUser.getId(), reqDTO);
        return Result.ok(true);
    }
}
