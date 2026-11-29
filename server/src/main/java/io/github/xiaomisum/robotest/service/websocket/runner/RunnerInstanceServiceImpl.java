package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.config.RunnerProperties;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerInstanceMineRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerPrecheckSnapshotDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerAdmissionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Runner 注册控制面实现（AI UI 详设 2.3、3.7、4.1）。
 * <p>只做实例注册 / 健康 / 租约 / 准入 / 容量判据；任务创建、session.start 与终态落存属 WP-5。
 */
@Slf4j
@Service
public class RunnerInstanceServiceImpl implements RunnerInstanceService {

    private final AiRunnerInstanceMapper instanceMapper;
    private final AiRunnerAdmissionMapper admissionMapper;
    private final RunnerConnectionRegistry connectionRegistry;
    private final RunnerCredentialAuthenticator authenticator;
    private final RunnerProperties properties;

    public RunnerInstanceServiceImpl(AiRunnerInstanceMapper instanceMapper,
                                     AiRunnerAdmissionMapper admissionMapper,
                                     RunnerConnectionRegistry connectionRegistry,
                                     RunnerCredentialAuthenticator authenticator,
                                     RunnerProperties properties) {
        this.instanceMapper = instanceMapper;
        this.admissionMapper = admissionMapper;
        this.connectionRegistry = connectionRegistry;
        this.authenticator = authenticator;
        this.properties = properties;
    }

    @Override
    public Optional<RegisteredRunner> register(String runnerId, RunnerIdentity identity, String protocolVersion) {
        if (!isValidRunnerId(runnerId) || identity == null || protocolVersion == null || protocolVersion.isBlank()) {
            return Optional.empty();
        }
        String mode = identity.expectedMode();
        if (!RunnerConstants.MODE_CLI.equals(mode) && !RunnerConstants.MODE_DESKTOP_HOSTED.equals(mode)) {
            return Optional.empty();
        }
        LocalDateTime now = LocalDateTime.now();
        AiRunnerInstance existing = instanceMapper.selectByRunnerId(runnerId);
        if (existing != null) {
            // 禁止跨 owner / mode 重用 ID：身份不一致必须拒绝，不能静默改写归属
            if (!mode.equals(existing.getMode()) || !Objects.equals(identity.ownerId(), existing.getOwnerId())) {
                log.warn("[RunnerRegister][runnerId 身份冲突，拒绝注册][runnerId={}, mode={}]", runnerId, mode);
                return Optional.empty();
            }
            instanceMapper.markRegistered(runnerId, mode, identity.ownerId(), protocolVersion, now);
        } else {
            AiRunnerInstance instance = new AiRunnerInstance();
            instance.setId(UUID.randomUUID());
            instance.setRunnerId(runnerId);
            instance.setMode(mode);
            instance.setOwnerId(identity.ownerId());
            instance.setStatus(RunnerConstants.STATUS_ONLINE);
            instance.setCapacity(1);
            instance.setProtocolVersion(protocolVersion);
            instance.setLastHeartbeatAt(now);
            instanceMapper.insert(instance);
        }
        log.info("[RunnerRegister][注册成功][runnerId={}, mode={}, owner={}]", runnerId, mode, identity.ownerId());
        return Optional.of(new RegisteredRunner(runnerId, mode, identity.ownerId(), protocolVersion));
    }

    @Override
    public boolean heartbeat(String runnerId, RunnerIdentity identity, String status) {
        if (!isValidRunnerId(runnerId) || identity == null
                || (!RunnerConstants.HEARTBEAT_IDLE.equals(status)
                && !RunnerConstants.HEARTBEAT_BUSY.equals(status))
                || !authenticator.isStillValid(identity)) {
            return false;
        }
        AiRunnerInstance instance = instanceMapper.selectByRunnerId(runnerId);
        if (instance == null || !instance.getMode().equals(identity.expectedMode())
                || !Objects.equals(instance.getOwnerId(), identity.ownerId())
                || !RunnerConstants.STATUS_ONLINE.equals(instance.getStatus())) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        if (!instanceMapper.refreshHeartbeat(runnerId, now)) {
            return false;
        }
        if (RunnerConstants.HEARTBEAT_BUSY.equals(status)) {
            instanceMapper.renewLease(runnerId, now, now.plusSeconds(properties.getLeaseTtlSeconds()));
        }
        return true;
    }

    @Override
    public List<UUID> offline(String runnerId) {
        if (!isValidRunnerId(runnerId)) {
            return List.of();
        }
        List<UUID> released = instanceMapper.markOffline(runnerId, LocalDateTime.now());
        if (!released.isEmpty()) {
            log.info("[RunnerOffline][实例下线并释放租约][runnerId={}, tasks={}]", runnerId, released.size());
        }
        return released;
    }

    @Override
    public boolean release(String runnerId, UUID taskId) {
        if (!isValidRunnerId(runnerId) || taskId == null) {
            return false;
        }
        return instanceMapper.release(runnerId, taskId, LocalDateTime.now());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DispatchResult dispatch(DispatchCommand command) {
        if (command == null || command.taskId() == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.RUNNER_NOT_AVAILABLE);
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime heartbeatAfter = now.minusSeconds(properties.getHeartbeatTimeoutSeconds());
        int dispatchableOnline = 0;

        for (AiRunnerInstance candidate : instanceMapper.listOnlineByMode(
                RunnerConstants.MODE_CLI, null, heartbeatAfter)) {
            if (!connectionRegistry.isBatchCapable(candidate.getRunnerId())
                    || !isAdmittedFor(candidate.getRunnerId(), command, now)) {
                continue;
            }
            dispatchableOnline++;
            if (!isIdle(candidate, now)) {
                continue;
            }
            if (tryAcquire(candidate, null, command.taskId(), now)) {
                return result(candidate, null, now);
            }
        }

        if (command.submitterId() != null) {
            for (AiRunnerInstance candidate : instanceMapper.listOnlineByMode(
                    RunnerConstants.MODE_DESKTOP_HOSTED, command.submitterId(), heartbeatAfter)) {
                if (!connectionRegistry.isBatchCapable(candidate.getRunnerId())) {
                    continue;
                }
                dispatchableOnline++;
                if (!isIdle(candidate, now)) {
                    continue;
                }
                if (tryAcquire(candidate, command.submitterId(), command.taskId(), now)) {
                    return result(candidate, command.submitterId(), now);
                }
            }
        }

        if (dispatchableOnline == 0) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.RUNNER_NOT_AVAILABLE);
        }
        throw ServiceExceptionUtil.get(ErrorCodeConstants.RUNNER_BUSY);
    }

    @Override
    public RunnerPrecheckSnapshotDTO precheck(UUID submitterId) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime heartbeatAfter = now.minusSeconds(properties.getHeartbeatTimeoutSeconds());
        int available = 0;
        int busy = 0;
        int capacity = 0;
        boolean cliAvailable = false;
        boolean dedicatedAvailable = false;

        if (hasTrustDomain()) {
            for (AiRunnerInstance candidate : instanceMapper.listOnlineByMode(
                    RunnerConstants.MODE_CLI, null, heartbeatAfter)) {
                if (!connectionRegistry.isBatchCapable(candidate.getRunnerId())
                        || admissionMapper.countAnyValid(candidate.getRunnerId(),
                        properties.getTrustDomain(), now) == 0) {
                    continue;
                }
                if (isIdle(candidate, now)) {
                    available++;
                    capacity += candidateCapacity(candidate);
                    cliAvailable = true;
                } else {
                    busy++;
                }
            }
        }

        if (submitterId != null) {
            for (AiRunnerInstance candidate : instanceMapper.listOnlineByMode(
                    RunnerConstants.MODE_DESKTOP_HOSTED, submitterId, heartbeatAfter)) {
                if (!connectionRegistry.isBatchCapable(candidate.getRunnerId())) {
                    continue;
                }
                if (isIdle(candidate, now)) {
                    available++;
                    capacity += candidateCapacity(candidate);
                    dedicatedAvailable = true;
                } else {
                    busy++;
                }
            }
        }

        RunnerPrecheckSnapshotDTO snapshot = new RunnerPrecheckSnapshotDTO();
        snapshot.setAvailable(available > 0);
        snapshot.setBusy(available == 0 && busy > 0);
        snapshot.setPreferred(cliAvailable ? RunnerConstants.MODE_CLI
                : dedicatedAvailable ? RunnerConstants.MODE_DESKTOP_HOSTED : null);
        snapshot.setCount(available);
        snapshot.setCapacity(capacity);
        snapshot.setBusyCount(busy);
        return snapshot;
    }

    @Override
    public RunnerInstanceMineRespDTO findMine(UUID ownerId) {
        if (ownerId == null) {
            return null;
        }
        AiRunnerInstance instance = instanceMapper.selectMine(ownerId,
                LocalDateTime.now().minusSeconds(properties.getHeartbeatTimeoutSeconds()));
        if (instance == null) {
            return null;
        }
        RunnerInstanceMineRespDTO dto = new RunnerInstanceMineRespDTO();
        dto.setRunnerId(instance.getRunnerId());
        dto.setMode(instance.getMode());
        dto.setStatus(connectionRegistry.isActive(instance.getRunnerId())
                ? instance.getStatus() : RunnerConstants.STATUS_OFFLINE);
        dto.setProtocolVersion(instance.getProtocolVersion());
        dto.setLastHeartbeatAt(instance.getLastHeartbeatAt());
        dto.setCurrentTaskId(instance.getCurrentTaskId());
        return dto;
    }

    @Override
    public List<UUID> sweep() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime heartbeatBefore = now.minusSeconds(properties.getHeartbeatTimeoutSeconds());
        List<UUID> released = new ArrayList<>();
        for (AiRunnerInstance instance : instanceMapper.listStaleOrLeaseExpired(heartbeatBefore, now)) {
            if (instance.getLastHeartbeatAt() == null || instance.getLastHeartbeatAt().isBefore(heartbeatBefore)) {
                released.addAll(instanceMapper.markOffline(instance.getRunnerId(), now));
                continue;
            }
            if (instance.getLeaseExpiresAt() != null && instance.getLeaseExpiresAt().isBefore(now)) {
                if (instance.getCurrentTaskId() != null) {
                    released.add(instance.getCurrentTaskId());
                }
                instanceMapper.clearExpiredLease(instance.getRunnerId(), now);
            }
        }
        return released;
    }

    /** 共享分派的只读准入按具体实例校验，未知环境 / 账号或缺少信任域一律拒绝。 */
    private boolean isAdmittedFor(String runnerId, DispatchCommand command, LocalDateTime now) {
        if (!command.readOnly() || command.environmentId() == null || !hasTrustDomain()) {
            return false;
        }
        Set<String> aliases = command.credentialAliases();
        if (aliases == null || aliases.isEmpty()) {
            return false;
        }
        for (String alias : aliases) {
            if (alias == null || alias.isBlank()) {
                return false;
            }
            if (admissionMapper.countValid(runnerId, command.environmentId(), alias,
                    properties.getTrustDomain(), now) == 0) {
                return false;
            }
        }
        return true;
    }

    private boolean tryAcquire(AiRunnerInstance candidate, UUID ownerId, UUID taskId, LocalDateTime now) {
        return instanceMapper.tryAcquire(candidate.getRunnerId(), candidate.getMode(), ownerId, taskId,
                now, now.plusSeconds(properties.getLeaseTtlSeconds()));
    }

    private DispatchResult result(AiRunnerInstance candidate, UUID ownerId, LocalDateTime now) {
        return new DispatchResult(candidate.getRunnerId(), candidate.getMode(), ownerId,
                now.plusSeconds(properties.getLeaseTtlSeconds()));
    }

    private boolean hasTrustDomain() {
        String trustDomain = properties.getTrustDomain();
        return trustDomain != null && !trustDomain.isBlank();
    }

    private static boolean isIdle(AiRunnerInstance instance, LocalDateTime now) {
        return instance.getCurrentTaskId() == null
                || (instance.getLeaseExpiresAt() != null && instance.getLeaseExpiresAt().isBefore(now));
    }

    private static int candidateCapacity(AiRunnerInstance instance) {
        return instance.getCapacity() == null ? 1 : instance.getCapacity();
    }

    private static boolean isValidRunnerId(String runnerId) {
        if (runnerId == null || runnerId.isBlank() || runnerId.length() > RunnerConstants.RUNNER_ID_MAX_LENGTH) {
            return false;
        }
        for (int i = 0; i < runnerId.length(); i++) {
            char c = runnerId.charAt(i);
            boolean allowed = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == ':';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }
}
