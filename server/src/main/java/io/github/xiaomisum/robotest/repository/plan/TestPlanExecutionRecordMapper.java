package io.github.xiaomisum.robotest.repository.plan;

import io.github.xiaomisum.robotest.model.entity.plan.TestPlanExecutionRecord;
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

    /** 同一冻结用例在同一批次内去重；部分唯一索引兜底，此处先做显式判定 */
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
