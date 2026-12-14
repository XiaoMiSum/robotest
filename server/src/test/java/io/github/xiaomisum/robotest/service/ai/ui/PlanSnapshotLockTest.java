package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.redis.core.RedisKit;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PlanSnapshotLockTest {

    private RedisKit redisKit;
    private PlanSnapshotLock lock;
    private final UUID planId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        redisKit = mock(RedisKit.class);
        lock = new PlanSnapshotLock(redisKit, Duration.ofSeconds(60), Duration.ofMillis(500), Duration.ofMillis(5));
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void lock_usesPlanScopedKeyAndLease() {
        when(redisKit.tryLock(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        lock.lock(planId);

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> token = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Duration> lease = ArgumentCaptor.forClass(Duration.class);
        verify(redisKit).tryLock(key.capture(), token.capture(), lease.capture());
        assertEquals("robotest:plan-snapshot:lock:" + planId, key.getValue());
        assertFalse(token.getValue().isBlank());
        assertEquals(Duration.ofSeconds(60), lease.getValue());
    }

    @Test
    void lock_samePlanInSameTransactionIsReentrantAndReleasesOnce() {
        when(redisKit.tryLock(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(redisKit.unlock(anyString(), anyString())).thenReturn(true);

        lock.lock(planId);
        lock.lock(planId);

        verify(redisKit, times(1)).tryLock(anyString(), anyString(), any(Duration.class));

        completeTransaction(TransactionSynchronization.STATUS_COMMITTED);

        verify(redisKit, times(1)).unlock(anyString(), anyString());
    }

    @Test
    void lock_releasesAfterCommitAndRollback() {
        when(redisKit.tryLock(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(redisKit.unlock(anyString(), anyString())).thenReturn(true);

        lock.lock(planId);
        completeTransaction(TransactionSynchronization.STATUS_COMMITTED);
        verify(redisKit, times(1)).unlock(anyString(), anyString());

        lock.lock(planId);
        completeTransaction(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(redisKit, times(2)).unlock(anyString(), anyString());
    }

    @Test
    void lock_timesOutWithBusinessErrorWhenAnotherNodeHoldsLock() {
        when(redisKit.tryLock(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        PlanSnapshotLock impatient = new PlanSnapshotLock(
                redisKit, Duration.ofSeconds(60), Duration.ofMillis(30), Duration.ofMillis(5));

        ServiceException error = assertThrows(ServiceException.class, () -> impatient.lock(planId));

        assertEquals(ErrorCodeConstants.PLAN_SNAPSHOT_LOCK_TIMEOUT.code(), error.getCode());
        verify(redisKit, never()).unlock(anyString(), anyString());
    }

    @Test
    void lock_rejectedOutsideTransaction() {
        TransactionSynchronizationManager.clearSynchronization();

        assertThrows(IllegalStateException.class, () -> lock.lock(planId));

        verifyNoInteractions(redisKit);
    }

    @Test
    void springContextCreatesBeanThroughRedisKitConstructor() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(RedisKit.class, () -> redisKit);
            context.register(PlanSnapshotLock.class);
            // 类内存在仅供单测的调参构造器，Spring 需能选定注入构造器而不是退回无参构造
            context.refresh();

            assertNotNull(context.getBean(PlanSnapshotLock.class));
        }
    }

    /** 模拟事务管理器收尾：触发同步回调后清空同步栈，下一次事务重新初始化。 */
    private void completeTransaction(int status) {
        TransactionSynchronizationUtils.triggerAfterCompletion(status);
        TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.initSynchronization();
    }
}
