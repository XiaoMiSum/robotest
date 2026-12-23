package io.github.xiaomisum.robotest.repository.ai;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerJob;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;
import xyz.migoo.framework.mybatis.core.LambdaUpdateWrapperX;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 执行端编排任务数据访问（AI UI 详设 2.3、4.1）。
 * <p>租约与心跳判定统一下推 SQL 数据库时钟（localtimestamp），避免读回 LocalDateTime 与 JVM 时钟比较失真。
 */
public interface AiRunnerJobMapper extends BaseMapperX<AiRunnerJob> {

    default AiRunnerJob selectByExecutionId(UUID executionId) {
        return selectOne(new LambdaQueryWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getExecutionId, executionId)
                .last("LIMIT 1"));
    }

    default AiRunnerJob selectByTaskId(UUID taskId) {
        return selectOne(new LambdaQueryWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getTaskId, taskId)
                .orderByDesc(AiRunnerJob::getCreatedAt)
                .last("LIMIT 1"));
    }

    default List<AiRunnerJob> listByTaskId(UUID taskId) {
        return selectList(new LambdaQueryWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getTaskId, taskId));
    }

    default AiRunnerJob selectByIdForUpdate(UUID id) {
        return selectOne(new LambdaQueryWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getId, id)
                .last("FOR UPDATE"));
    }

    /** 非终态批次数量（并发上限判定）。 */
    default long countNonTerminal() {
        return selectCount(new LambdaQueryWrapperX<AiRunnerJob>()
                .in(AiRunnerJob::getStatus, "pending", "provisioning", "running"));
    }

    default List<AiRunnerJob> listNonTerminal() {
        return selectList(new LambdaQueryWrapperX<AiRunnerJob>()
                .in(AiRunnerJob::getStatus, "pending", "provisioning", "running"));
    }

    /** pending → provisioning，同时写入资源引用。 */
    default boolean markProvisioning(UUID id, String resourceRef) {
        return update(null, new LambdaUpdateWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getId, id)
                .eq(AiRunnerJob::getStatus, "pending")
                .set(AiRunnerJob::getStatus, "provisioning")
                .set(AiRunnerJob::getResourceRef, resourceRef)
                .setSql("updated_at = localtimestamp")) == 1;
    }

    /** 仅登记资源引用（异常路径写回已创建资源，便于销毁）。 */
    default boolean updateResourceRef(UUID id, String resourceRef) {
        return update(null, new LambdaUpdateWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getId, id)
                .set(AiRunnerJob::getResourceRef, resourceRef)
                .setSql("updated_at = localtimestamp")) == 1;
    }

    /** provisioning → running：会话就绪建立租约，时间全部取数据库时钟。 */
    default boolean markRunning(UUID id, int leaseSeconds) {
        return update(null, new LambdaUpdateWrapper<AiRunnerJob>()
                .eq(AiRunnerJob::getId, id)
                .in(AiRunnerJob::getStatus, "pending", "provisioning")
                .set(AiRunnerJob::getStatus, "running")
                .setSql("lease_expires_at = localtimestamp + interval '" + leaseSeconds + " seconds'")
                .setSql("last_heartbeat_at = localtimestamp")
                .setSql("updated_at = localtimestamp")) == 1;
    }

    /** 心跳续租：仅 running 且租约未过期生效（数据库时钟判定）。 */
    default boolean renewLease(UUID id, int leaseSeconds) {
        return update(null, new LambdaUpdateWrapper<AiRunnerJob>()
                .eq(AiRunnerJob::getId, id)
                .eq(AiRunnerJob::getStatus, "running")
                .apply("lease_expires_at > localtimestamp")
                .setSql("lease_expires_at = localtimestamp + interval '" + leaseSeconds + " seconds'")
                .setSql("last_heartbeat_at = localtimestamp")
                .setSql("updated_at = localtimestamp")) == 1;
    }

    /** 仅 running 且租约仍有效。 */
    default boolean hasActiveLease(UUID id) {
        return selectCount(new LambdaQueryWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getId, id)
                .eq(AiRunnerJob::getStatus, "running")
                .apply("lease_expires_at > localtimestamp")) > 0;
    }

    default boolean hasActiveLease(UUID id, UUID taskId) {
        return selectCount(new LambdaQueryWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getId, id)
                .eq(AiRunnerJob::getTaskId, taskId)
                .eq(AiRunnerJob::getStatus, "running")
                .apply("lease_expires_at > localtimestamp")) > 0;
    }

    /** 任意非终态 → 终态（finished / failed / cancelled）；条件写与取消/失败竞争以先到者为准。 */
    default boolean markTerminal(UUID id, String status, String errorMsg) {
        LambdaUpdateWrapper<AiRunnerJob> wrapper = new LambdaUpdateWrapper<AiRunnerJob>()
                .eq(AiRunnerJob::getId, id)
                .in(AiRunnerJob::getStatus, "pending", "provisioning", "running")
                .set(AiRunnerJob::getStatus, status)
                .setSql("updated_at = localtimestamp");
        if (errorMsg != null) {
            wrapper.set(AiRunnerJob::getErrorMsg, truncate(errorMsg));
        }
        return update(null, wrapper) == 1;
    }

    default boolean markFinished(UUID id) {
        return markTerminal(id, "finished", null);
    }

    default boolean markFailed(UUID id, String errorMsg) {
        return markTerminal(id, "failed", errorMsg);
    }

    default boolean markCancelled(UUID id) {
        return markTerminal(id, "cancelled", null);
    }

    /** 记录错误摘要（不改变状态，用于销毁失败等重试定位）。 */
    default boolean updateErrorMsg(UUID id, String errorMsg) {
        return update(null, new LambdaUpdateWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getId, id)
                .set(AiRunnerJob::getErrorMsg, truncate(errorMsg))
                .set(AiRunnerJob::getUpdatedAt, LocalDateTime.now())) == 1;
    }

    /** 资源确认销毁：幂等写 destroyed_at。 */
    default boolean markDestroyed(UUID id) {
        return update(null, new LambdaUpdateWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getId, id)
                .isNull(AiRunnerJob::getDestroyedAt)
                .setSql("destroyed_at = localtimestamp")
                .setSql("updated_at = localtimestamp")) == 1;
    }

    /** 租约过期且仍 running 的编排任务（清扫判定）。 */
    default List<AiRunnerJob> listLeaseExpired() {
        return selectList(new LambdaQueryWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getStatus, "running")
                .apply("lease_expires_at IS NOT NULL AND lease_expires_at <= localtimestamp"));
    }

    /** 终态但资源尚未确认销毁（销毁重试 / 孤儿清扫兜底）。 */
    default List<AiRunnerJob> listTerminalUndestroyed(int limit) {
        return selectList(new LambdaQueryWrapperX<AiRunnerJob>()
                .in(AiRunnerJob::getStatus, "finished", "failed", "cancelled")
                .isNull(AiRunnerJob::getDestroyedAt)
                .orderByAsc(AiRunnerJob::getUpdatedAt)
                .last("LIMIT " + limit));
    }

    /** 长时间停留在 pending 的编排任务（编排触发丢失时兜底置失败并清理）。 */
    default List<AiRunnerJob> listStalePending(int graceSeconds, int limit) {
        return selectList(new LambdaQueryWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getStatus, "pending")
                .apply("updated_at < localtimestamp - interval '" + graceSeconds + " seconds'")
                .orderByAsc(AiRunnerJob::getUpdatedAt)
                .last("LIMIT " + limit));
    }

    /** 长时间停留在 provisioning 且已超过就绪时限的编排任务。 */
    default List<AiRunnerJob> listStaleProvisioning(int readyTimeoutSeconds, int limit) {
        return selectList(new LambdaQueryWrapperX<AiRunnerJob>()
                .eq(AiRunnerJob::getStatus, "provisioning")
                .apply("updated_at < localtimestamp - interval '" + readyTimeoutSeconds + " seconds'")
                .orderByAsc(AiRunnerJob::getUpdatedAt)
                .last("LIMIT " + limit));
    }

    static String truncate(String message) {
        if (message == null) {
            return null;
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }
}
