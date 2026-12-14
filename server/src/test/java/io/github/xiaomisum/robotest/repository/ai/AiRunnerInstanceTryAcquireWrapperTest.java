package io.github.xiaomisum.robotest.repository.ai;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;

/**
 * 回归测试：migoo 1.4.0 的 LambdaUpdateWrapperX.and(Consumer) 误调用 super.or(consumer)，
 * 会让租约条件逃出 AND 分组，使 tryAcquire 命中同 owner 的其他实例并影响多行，
 * 原子抢占按“影响 1 行”判定后恒失败（表现为“执行端忙”）。
 */
class AiRunnerInstanceTryAcquireWrapperTest {

    @BeforeAll
    static void initTableInfo() {
        // getSqlSegment() 需要 MyBatis-Plus 的 lambda 列缓存，纯单测环境下手动初始化
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AiRunnerInstance.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void tryAcquire_keepsLeasePredicateInsideAndGroup() {
        AiRunnerInstanceMapper mapper = Mockito.mock(AiRunnerInstanceMapper.class, Mockito.CALLS_REAL_METHODS);
        LocalDateTime now = LocalDateTime.of(2026, 1, 1, 0, 0);
        UUID ownerId = UUID.randomUUID();

        mapper.tryAcquire("runner-1", "desktop-hosted", ownerId, UUID.randomUUID(), now, now.plusSeconds(120));

        ArgumentCaptor<Wrapper<AiRunnerInstance>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).update(isNull(), captor.capture());
        String sql = captor.getValue().getSqlSegment();

        assertTrue(sql.contains("AND (lease_expires_at IS NULL OR lease_expires_at <"), sql);
        assertFalse(sql.contains("current_task_id IS NULL OR"), sql);
    }
}
