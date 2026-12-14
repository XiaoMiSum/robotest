package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;
import xyz.migoo.framework.redis.core.RedisKit;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;

/**
 * 计划快照结构锁（详设 3.7 提交事务内重算 revision）。
 *
 * <p>行级 FOR SHARE 只能锁住已存在的行，无法阻止同步 / 调整用例时插入新的快照节点，
 * 因此提交与所有会改写快照结构的入口共用同一把按计划维度的 Redis 分布式锁；
 * 多节点部署下互斥不再依赖数据库会话，也不占用数据库连接。precheck 为只读路径不加锁。</p>
 *
 * <p>锁在事务完成（提交或回滚）后释放，与事务边界保持一致；持有期间进程崩溃由租期兜底。
 * 同一事务内重复加锁按计划深度计数，只有最外层释放，避免调用链自死锁。</p>
 */
@Slf4j
@Component
public class PlanSnapshotLock {

    private static final String KEY_TEMPLATE = "robotest:plan-snapshot:lock:%s";
    private static final Duration LEASE = Duration.ofSeconds(60);
    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final Duration RETRY_INTERVAL = Duration.ofMillis(50);

    private final RedisKit redisKit;
    private final Duration lease;
    private final Duration wait;
    private final Duration retryInterval;
    private final ThreadLocal<Map<UUID, Integer>> depth = ThreadLocal.withInitial(HashMap::new);

    /** 显式标注：类内另有仅供单测缩短等待 / 租期的构造器，Spring 需以此构造器注入。 */
    @Autowired
    public PlanSnapshotLock(RedisKit redisKit) {
        this(redisKit, LEASE, WAIT, RETRY_INTERVAL);
    }

    PlanSnapshotLock(RedisKit redisKit, Duration lease, Duration wait, Duration retryInterval) {
        this.redisKit = redisKit;
        this.lease = lease;
        this.wait = wait;
        this.retryInterval = retryInterval;
    }

    /** 必须在事务内调用；同线程同计划重复调用只累加深度，最外层事务完成后统一释放。 */
    public void lock(UUID planId) {
        Map<UUID, Integer> held = depth.get();
        Integer current = held.get(planId);
        if (current != null) {
            held.put(planId, current + 1);
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("PlanSnapshotLock 必须在事务内使用");
        }
        String key = KEY_TEMPLATE.formatted(planId);
        String token = UUID.randomUUID().toString();
        acquire(key, token);
        held.put(planId, 1);
        try {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    release(planId, key, token);
                }
            });
        } catch (RuntimeException e) {
            release(planId, key, token);
            throw e;
        }
    }

    private void acquire(String key, String token) {
        long deadline = System.nanoTime() + wait.toNanos();
        while (true) {
            // Redis 不可用时直接失败：并发写入会破坏快照结构，不能照认证链路那样失败开放
            if (redisKit.tryLock(key, token, lease)) {
                return;
            }
            if (System.nanoTime() - deadline >= 0) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.PLAN_SNAPSHOT_LOCK_TIMEOUT);
            }
            LockSupport.parkNanos(retryInterval.toNanos());
        }
    }

    private void release(UUID planId, String key, String token) {
        Map<UUID, Integer> held = depth.get();
        held.remove(planId);
        if (held.isEmpty()) {
            depth.remove();
        }
        if (!redisKit.unlock(key, token)) {
            // 未持有即释放说明租期已过，互斥可能已被其它节点突破，留痕便于排查
            log.warn("[PlanSnapshotLock][释放失败，锁可能已过期][planId={}]", planId);
        }
    }
}
