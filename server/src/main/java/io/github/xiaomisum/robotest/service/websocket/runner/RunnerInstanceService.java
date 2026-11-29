package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerInstanceMineRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerPrecheckSnapshotDTO;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Runner 注册控制面与受限调度入口（WP-3.1）。
 * <p>批次帧、任务创建与终态落存属于 WP-5；本接口只提供注册、心跳、租约、准入与容量判据。
 */
public interface RunnerInstanceService {

    /** 首帧注册；身份冲突（跨 owner / mode 重用 runnerId）返回空。 */
    Optional<RegisteredRunner> register(String runnerId, RunnerIdentity identity, String protocolVersion);

    /** 心跳刷新；共享凭据被吊销或身份不匹配时返回 false，调用方应关闭连接。 */
    boolean heartbeat(String runnerId, RunnerIdentity identity, String status);

    /** 断连摘除；返回被释放的 taskId，WP-5 可据此落存，本包不改写任务表。 */
    List<UUID> offline(String runnerId);

    /** 按租约所有者条件释放。 */
    boolean release(String runnerId, UUID taskId);

    /** 共享优先、专属兜底的原子抢占；失败抛 1000011042 / 1000011045。 */
    DispatchResult dispatch(DispatchCommand command);

    /** 预检容量提示；共享只估算是否存在有效准入记录。 */
    RunnerPrecheckSnapshotDTO precheck(UUID submitterId);

    RunnerInstanceMineRespDTO findMine(UUID ownerId);

    /** 心跳 / 租约清扫；返回被释放的 taskId。 */
    List<UUID> sweep();

    record RegisteredRunner(String runnerId, String mode, UUID ownerId, String protocolVersion) {
    }

    record DispatchCommand(UUID submitterId, UUID taskId, UUID environmentId,
                           Set<String> credentialAliases, boolean readOnly) {
    }

    record DispatchResult(String runnerId, String mode, UUID ownerId, LocalDateTime leaseExpiresAt,
                          String connectionId) {
    }
}
