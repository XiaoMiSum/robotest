package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.model.dto.response.ai.AiExecPrecheckRespDTO;

import java.util.UUID;

/** UI 执行只读预检（详设 3.7）。 */
public interface AiExecPrecheckService {

    AiExecPrecheckRespDTO precheck(UUID projectId, UUID workspaceId, UUID planId, UUID userId);
}
