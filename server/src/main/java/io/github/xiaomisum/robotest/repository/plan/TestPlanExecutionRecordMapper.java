package io.github.xiaomisum.robotest.repository.plan;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanExecutionRecord;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.util.List;
import java.util.UUID;

public interface TestPlanExecutionRecordMapper extends BaseMapperX<TestPlanExecutionRecord> {

    default List<TestPlanExecutionRecord> listByPlanId(UUID planId) {
        return selectList(new LambdaQueryWrapperX<TestPlanExecutionRecord>()
                .eq(TestPlanExecutionRecord::getPlanId, planId));
    }

    default List<TestPlanExecutionRecord> listByPlanIdAndNodeId(UUID planId, UUID snapshotNodeId) {
        return selectList(new LambdaQueryWrapperX<TestPlanExecutionRecord>()
                .eq(TestPlanExecutionRecord::getPlanId, planId)
                .eq(TestPlanExecutionRecord::getSnapshotNodeId, snapshotNodeId)
                .orderByAsc(TestPlanExecutionRecord::getExecutedAt));
    }

    /** 最新有效记录（详设 3.7 / 4.2）：排除逻辑删除，按 executed_at DESC, id DESC 派生快照 last_result */
    default TestPlanExecutionRecord selectLatestValidByPlanIdAndNodeId(UUID planId, UUID snapshotNodeId) {
        return selectOne(new LambdaQueryWrapperX<TestPlanExecutionRecord>()
                .eq(TestPlanExecutionRecord::getPlanId, planId)
                .eq(TestPlanExecutionRecord::getSnapshotNodeId, snapshotNodeId)
                .eq(TestPlanExecutionRecord::getIsDeleted, false)
                .orderByDesc(TestPlanExecutionRecord::getExecutedAt)
                .orderByDesc(TestPlanExecutionRecord::getId)
                .last("LIMIT 1"));
    }

    /**
     * AI 回写追加：显式命中已批准的部分唯一索引，重复直接 DO NOTHING。
     * PostgreSQL 普通 INSERT 的唯一冲突会让整个事务进入 aborted，不能靠 catch 误当正常去重；
     * 自定义 SQL 不走 MP insertFill，id / 时间戳由调用方按框架默认策略填充。
     *
     * @return 实际插入行数（0 表示本批次该用例已有记录）
     */
    @Insert("""
            INSERT INTO ft_plan_execution_record
              (id, plan_id, snapshot_node_id, executor_id, execution_id,
               source, result, note, executed_at, created_at, updated_at, is_deleted)
            VALUES
              (#{record.id}, #{record.planId}, #{record.snapshotNodeId}, #{record.executorId}, #{record.executionId},
               #{record.source}, #{record.result}, #{record.note}, #{record.executedAt},
               #{record.createdAt}, #{record.updatedAt}, FALSE)
            ON CONFLICT (snapshot_node_id, execution_id)
              WHERE is_deleted = FALSE AND execution_id IS NOT NULL DO NOTHING
            """)
    int insertAiRecord(@Param("record") TestPlanExecutionRecord record);

    /**
     * 判定复核抽样总体（详设 4.3）：本批次全部 source = ai 的执行记录（含 skipped），
     * 按写入时序稳定排序，供等距抽样使用。
     */
    default List<TestPlanExecutionRecord> selectAiByExecution(UUID executionId) {
        return selectList(new LambdaQueryWrapperX<TestPlanExecutionRecord>()
                .eq(TestPlanExecutionRecord::getExecutionId, executionId)
                .eq(TestPlanExecutionRecord::getSource, Constants.ExecutionRecordSource.AI)
                .eq(TestPlanExecutionRecord::getIsDeleted, false)
                .orderByAsc(TestPlanExecutionRecord::getExecutedAt)
                .orderByAsc(TestPlanExecutionRecord::getId));
    }

    /** 同一冻结用例在同一批次内去重；ON CONFLICT 兜底并发，此处先做显式判定 */
    default boolean existsByNodeAndExecution(UUID planId, UUID snapshotNodeId, UUID executionId) {
        return selectCount(new LambdaQueryWrapperX<TestPlanExecutionRecord>()
                .eq(TestPlanExecutionRecord::getPlanId, planId)
                .eq(TestPlanExecutionRecord::getSnapshotNodeId, snapshotNodeId)
                .eq(TestPlanExecutionRecord::getExecutionId, executionId)
                .eq(TestPlanExecutionRecord::getIsDeleted, false)) > 0;
    }

    default void deleteByPlanId(UUID planId) {
        delete(new LambdaQueryWrapperX<TestPlanExecutionRecord>()
                .eq(TestPlanExecutionRecord::getPlanId, planId));
    }
}
