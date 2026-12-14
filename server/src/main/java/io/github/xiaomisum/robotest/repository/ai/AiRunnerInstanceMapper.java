package io.github.xiaomisum.robotest.repository.ai;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;
import xyz.migoo.framework.mybatis.core.LambdaUpdateWrapperX;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 执行端注册表数据访问：注册刷新、心跳续租、原子抢占与条件释放（详设 2.3、4.1）。
 */
public interface AiRunnerInstanceMapper extends BaseMapperX<AiRunnerInstance> {

    default AiRunnerInstance selectByRunnerId(String runnerId) {
        return selectOne(new LambdaQueryWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getRunnerId, runnerId));
    }

    /** 按租约占用的任务反查实例：取消时按租约所有者条件释放，避免误释他人租约。 */
    default AiRunnerInstance selectByCurrentTaskId(UUID taskId) {
        return selectOne(new LambdaQueryWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getCurrentTaskId, taskId)
                .last("LIMIT 1"));
    }

    /** ownerId 为 null 时只查共享 cli；心跳必须新鲜。 */
    default List<AiRunnerInstance> listOnlineByMode(String mode, UUID ownerId, LocalDateTime heartbeatAfter) {
        LambdaQueryWrapperX<AiRunnerInstance> wrapper = new LambdaQueryWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getMode, mode)
                .eq(AiRunnerInstance::getStatus, "online")
                .gt(AiRunnerInstance::getLastHeartbeatAt, heartbeatAfter)
                .orderByDesc(AiRunnerInstance::getLastHeartbeatAt);
        if (ownerId == null) {
            wrapper.isNull(AiRunnerInstance::getOwnerId);
        } else {
            wrapper.eq(AiRunnerInstance::getOwnerId, ownerId);
        }
        return selectList(wrapper);
    }

    default AiRunnerInstance selectMine(UUID ownerId, LocalDateTime heartbeatAfter) {
        return selectOne(new LambdaQueryWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getMode, "desktop-hosted")
                .eq(AiRunnerInstance::getOwnerId, ownerId)
                .eq(AiRunnerInstance::getStatus, "online")
                .gt(AiRunnerInstance::getLastHeartbeatAt, heartbeatAfter)
                .orderByDesc(AiRunnerInstance::getLastHeartbeatAt)
                .last("LIMIT 1"));
    }

    default List<AiRunnerInstance> listStaleOrLeaseExpired(LocalDateTime heartbeatBefore, LocalDateTime now) {
        return selectList(new LambdaQueryWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getStatus, "online")
                .and(w -> w.isNull(AiRunnerInstance::getLastHeartbeatAt)
                        .or().lt(AiRunnerInstance::getLastHeartbeatAt, heartbeatBefore)
                        .or(lease -> lease.isNotNull(AiRunnerInstance::getLeaseExpiresAt)
                                .lt(AiRunnerInstance::getLeaseExpiresAt, now))));
    }

    /** 注册只刷新身份与健康字段，不清空已有租约（C11 部分更新）。 */
    default boolean markRegistered(String runnerId, String mode, UUID ownerId,
                                   String protocolVersion, LocalDateTime now) {
        return update(null, new LambdaUpdateWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getRunnerId, runnerId)
                .set(AiRunnerInstance::getMode, mode)
                .set(AiRunnerInstance::getOwnerId, ownerId)
                .set(AiRunnerInstance::getStatus, "online")
                .set(AiRunnerInstance::getProtocolVersion, protocolVersion)
                .set(AiRunnerInstance::getLastHeartbeatAt, now)
                .set(AiRunnerInstance::getUpdatedAt, now)) == 1;
    }

    default boolean refreshHeartbeat(String runnerId, LocalDateTime now) {
        return update(null, new LambdaUpdateWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getRunnerId, runnerId)
                .eq(AiRunnerInstance::getStatus, "online")
                .set(AiRunnerInstance::getLastHeartbeatAt, now)
                .set(AiRunnerInstance::getUpdatedAt, now)) == 1;
    }

    /** 仅续租未过期且确有占用批次的实例；过期租约交给清扫器释放。 */
    default boolean renewLease(String runnerId, UUID taskId, LocalDateTime now, LocalDateTime expiresAt) {
        return update(null, new LambdaUpdateWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getRunnerId, runnerId)
                .eq(AiRunnerInstance::getStatus, "online")
                .eq(AiRunnerInstance::getCurrentTaskId, taskId)
                .gt(AiRunnerInstance::getLeaseExpiresAt, now)
                .set(AiRunnerInstance::getLeaseExpiresAt, expiresAt)
                .set(AiRunnerInstance::getUpdatedAt, now)) == 1;
    }

    /** 原子抢占：条件 UPDATE 影响 1 行才占用成功。 */
    default boolean tryAcquire(String runnerId, String mode, UUID ownerId, UUID taskId,
                               LocalDateTime now, LocalDateTime expiresAt) {
        // migoo 1.4.0 的 LambdaUpdateWrapperX.and(Consumer) 误调用 super.or(consumer)，
        // 租约条件会逃出 AND 分组并命中同 owner 的其它实例，导致影响行数不为 1 而抢占恒失败。
        LambdaUpdateWrapper<AiRunnerInstance> wrapper = new LambdaUpdateWrapper<AiRunnerInstance>()
                .eq(AiRunnerInstance::getRunnerId, runnerId)
                .eq(AiRunnerInstance::getMode, mode)
                .eq(AiRunnerInstance::getStatus, "online")
                .isNull(AiRunnerInstance::getCurrentTaskId)
                .and(lease -> lease.isNull(AiRunnerInstance::getLeaseExpiresAt)
                        .or().lt(AiRunnerInstance::getLeaseExpiresAt, now))
                .set(AiRunnerInstance::getCurrentTaskId, taskId)
                .set(AiRunnerInstance::getLeaseExpiresAt, expiresAt)
                .set(AiRunnerInstance::getUpdatedAt, now);
        if (ownerId == null) {
            wrapper.isNull(AiRunnerInstance::getOwnerId);
        } else {
            wrapper.eq(AiRunnerInstance::getOwnerId, ownerId);
        }
        return update(null, wrapper) == 1;
    }

    /** 按租约所有者条件释放；影响 0 行即跳过，避免误释他人租约。 */
    default boolean release(String runnerId, UUID taskId, LocalDateTime now) {
        return update(null, new LambdaUpdateWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getRunnerId, runnerId)
                .eq(AiRunnerInstance::getCurrentTaskId, taskId)
                .set(AiRunnerInstance::getCurrentTaskId, null)
                .set(AiRunnerInstance::getLeaseExpiresAt, null)
                .set(AiRunnerInstance::getUpdatedAt, now)) == 1;
    }

    /** 断连 / 心跳超时下线：清空占用与租约。 */
    default List<UUID> markOffline(String runnerId, LocalDateTime now) {
        AiRunnerInstance instance = selectByRunnerId(runnerId);
        update(null, new LambdaUpdateWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getRunnerId, runnerId)
                .set(AiRunnerInstance::getStatus, "offline")
                .set(AiRunnerInstance::getCurrentTaskId, null)
                .set(AiRunnerInstance::getLeaseExpiresAt, null)
                .set(AiRunnerInstance::getUpdatedAt, now));
        return instance == null || instance.getCurrentTaskId() == null
                ? List.of()
                : List.of(instance.getCurrentTaskId());
    }

    /**
     * 租约是否仍然有效：框架 UTCLocalDateTimeHandler 把 LocalDateTime 读回为 UTC 时刻，
     * 与 JVM 本地时钟比较会恒定判过期，故有效性以数据库时钟判定（与 tryAcquire / renewLease 同口径）。
     */
    default boolean hasActiveLease(String runnerId, UUID taskId) {
        return selectCount(new LambdaQueryWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getRunnerId, runnerId)
                .eq(AiRunnerInstance::getStatus, "online")
                .eq(AiRunnerInstance::getCurrentTaskId, taskId)
                .apply("lease_expires_at > localtimestamp")) > 0;
    }

    /** 心跳失活才下线：判定下推 SQL，避免用读回时间与 JVM 时钟比较。 */
    default boolean markOfflineIfHeartbeatStale(String runnerId, LocalDateTime heartbeatBefore, LocalDateTime now) {
        // 分组条件用原生 wrapper：migoo 1.4.0 的 LambdaUpdateWrapperX.and(Consumer) 会误调 super.or()
        return update(null, new LambdaUpdateWrapper<AiRunnerInstance>()
                .eq(AiRunnerInstance::getRunnerId, runnerId)
                .and(w -> w.isNull(AiRunnerInstance::getLastHeartbeatAt)
                        .or().lt(AiRunnerInstance::getLastHeartbeatAt, heartbeatBefore))
                .set(AiRunnerInstance::getStatus, "offline")
                .set(AiRunnerInstance::getCurrentTaskId, null)
                .set(AiRunnerInstance::getLeaseExpiresAt, null)
                .set(AiRunnerInstance::getUpdatedAt, now)) == 1;
    }

    /** 租约过期但心跳仍新鲜：只释放占用，实例保持在线。 */
    default boolean clearExpiredLease(String runnerId, UUID taskId, LocalDateTime now) {
        return update(null, new LambdaUpdateWrapperX<AiRunnerInstance>()
                .eq(AiRunnerInstance::getRunnerId, runnerId)
                .eq(AiRunnerInstance::getCurrentTaskId, taskId)
                .le(AiRunnerInstance::getLeaseExpiresAt, now)
                .set(AiRunnerInstance::getCurrentTaskId, null)
                .set(AiRunnerInstance::getLeaseExpiresAt, null)
                .set(AiRunnerInstance::getUpdatedAt, now)) == 1;
    }
}
