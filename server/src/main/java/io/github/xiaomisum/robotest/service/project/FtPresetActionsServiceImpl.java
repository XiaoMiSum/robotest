package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtPresetActionsSaveReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtPresetActionsRespDTO;
import io.github.xiaomisum.robotest.model.entity.plan.FtPresetActions;
import io.github.xiaomisum.robotest.repository.plan.FtPresetActionsMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class FtPresetActionsServiceImpl implements FtPresetActionsService {

    @Resource
    private FtPresetActionsMapper presetActionsMapper;
    @Resource
    private FtPresetActionValidator presetActionValidator;
    @Resource
    private ProjectAccessGuard projectAccessGuard;

    @Override
    public FtPresetActionsRespDTO get(UUID projectId, UUID userId) {
        projectAccessGuard.requireProjectMember(projectId, userId);
        FtPresetActions existing = presetActionsMapper.findByProjectId(projectId);
        FtPresetActionsRespDTO dto = new FtPresetActionsRespDTO();
        dto.setSteps(existing == null || existing.getSteps() == null ? List.of() : existing.getSteps());
        dto.setUpdatedAt(existing == null ? null : existing.getUpdatedAt());
        return dto;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void save(UUID projectId, UUID userId, FtPresetActionsSaveReqDTO reqDTO) {
        projectAccessGuard.requireProjectMember(projectId, userId);
        var steps = presetActionValidator.validate(reqDTO.getSteps(), projectId, true, null, null);
        FtPresetActions existing = presetActionsMapper.findByProjectId(projectId);
        if (existing == null) {
            FtPresetActions entity = new FtPresetActions();
            entity.setId(UUID.randomUUID());
            entity.setProjectId(projectId);
            entity.setSteps(steps);
            presetActionsMapper.insert(entity);
            return;
        }
        FtPresetActions update = new FtPresetActions();
        update.setId(existing.getId());
        update.setSteps(steps);
        presetActionsMapper.updateById(update);
    }
}
