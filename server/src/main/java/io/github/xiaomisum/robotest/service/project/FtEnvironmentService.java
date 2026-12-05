package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.model.dto.request.plan.FtEnvironmentSaveReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentConnectionTestRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentDetailRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentListItemRespDTO;

import java.util.List;
import java.util.UUID;

public interface FtEnvironmentService {

    List<FtEnvironmentListItemRespDTO> list(UUID projectId, UUID userId);

    FtEnvironmentDetailRespDTO get(UUID projectId, UUID userId, UUID id);

    FtEnvironmentDetailRespDTO create(UUID projectId, UUID userId, FtEnvironmentSaveReqDTO reqDTO);

    FtEnvironmentDetailRespDTO update(UUID projectId, UUID userId, UUID id, FtEnvironmentSaveReqDTO reqDTO);

    void delete(UUID projectId, UUID userId, UUID id);

    void setDefault(UUID projectId, UUID userId, UUID id);

    FtEnvironmentConnectionTestRespDTO testConnection(UUID projectId, UUID userId, UUID id);
}
