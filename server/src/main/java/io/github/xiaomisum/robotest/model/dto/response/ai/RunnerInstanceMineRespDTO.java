package io.github.xiaomisum.robotest.model.dto.response.ai;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 本机执行端状态（AI UI 详设 3.12）：仅当前用户的 desktop-hosted 实例。
 */
@Data
public class RunnerInstanceMineRespDTO {

    private String runnerId;

    private String mode;

    /** online / offline，结合心跳新鲜度与活动连接派生 */
    private String status;

    private String protocolVersion;

    private LocalDateTime lastHeartbeatAt;

    /** 非空表示当前有批次占用 */
    private UUID currentTaskId;
}
