package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.model.dto.request.plan.FtPresetActionsSaveReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtPresetActionsRespDTO;

import java.util.UUID;

public interface FtPresetActionsService {

    FtPresetActionsRespDTO get(UUID projectId, UUID userId);

    void save(UUID projectId, UUID userId, FtPresetActionsSaveReqDTO reqDTO);
}
