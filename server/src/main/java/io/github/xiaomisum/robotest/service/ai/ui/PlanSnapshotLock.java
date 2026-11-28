package io.github.xiaomisum.robotest.service.ai.ui;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 计划快照结构锁（详设 3.7 提交事务内重算 revision）。
 *
 * <p>行级 FOR SHARE 只能锁住已存在的行，无法阻止同步 / 调整用例时插入新的快照节点，
 * 因此提交与所有会改写快照结构的入口共用同一把按计划维度的 PostgreSQL 事务级咨询锁。
 * 锁随事务提交 / 回滚自动释放，precheck 为只读路径不加锁。</p>
 */
@Component
public class PlanSnapshotLock {

    private static final String LOCK_SQL = "SELECT pg_advisory_xact_lock(?, ?)";

    private final JdbcTemplate jdbcTemplate;

    public PlanSnapshotLock(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 必须在事务内调用；UUID 高低 32 位拆成两个 int，避免哈希碰撞导致的跨计划互斥。 */
    public void lock(UUID planId) {
        jdbcTemplate.queryForObject(LOCK_SQL, Long.class,
                (int) planId.getMostSignificantBits(), (int) planId.getLeastSignificantBits());
    }
}
