package io.github.xiaomisum.robotest.repository.plan;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface TestPlanNodeSnapshotMapper extends BaseMapperX<TestPlanNodeSnapshot> {

    default List<TestPlanNodeSnapshot> listByPlanId(UUID planId) {
        return selectList(new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .eq(TestPlanNodeSnapshot::getPlanId, planId));
    }

    default List<TestPlanNodeSnapshot> listByPlanIdAndDocumentId(UUID planId, UUID documentSnapshotId) {
        LambdaQueryWrapperX<TestPlanNodeSnapshot> wrapper = new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .eq(TestPlanNodeSnapshot::getPlanId, planId);
        if (documentSnapshotId != null) {
            wrapper.eq(TestPlanNodeSnapshot::getDocumentSnapshotId, documentSnapshotId);
        }
        // 快照树按查询顺序挂 children，必须显式按 sort_order 排；id 兜底保证同序时顺序稳定
        return selectList(wrapper
                .orderByAsc(TestPlanNodeSnapshot::getSortOrder)
                .orderByAsc(TestPlanNodeSnapshot::getId));
    }

    default List<TestPlanNodeSnapshot> listAssociatedByPlanIds(Collection<UUID> planIds, String type) {
        return selectList(new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .in(TestPlanNodeSnapshot::getPlanId, planIds)
                .eq(TestPlanNodeSnapshot::getIsAssociated, true)
                .eqIfPresent(TestPlanNodeSnapshot::getType, type));
    }

    default List<TestPlanNodeSnapshot> listAssociatedByPlanId(UUID planId, String type) {
        return selectList(new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .eq(TestPlanNodeSnapshot::getPlanId, planId)
                .eq(TestPlanNodeSnapshot::getIsAssociated, true)
                .eqIfPresent(TestPlanNodeSnapshot::getType, type));
    }

    default List<TestPlanNodeSnapshot> listAssociatedByPlanIdAndDocumentId(UUID planId, UUID documentSnapshotId) {
        return selectList(new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .eq(TestPlanNodeSnapshot::getPlanId, planId)
                .eq(TestPlanNodeSnapshot::getDocumentSnapshotId, documentSnapshotId)
                .eq(TestPlanNodeSnapshot::getIsAssociated, true));
    }

    default long countUntestedAssociatedByPlanId(UUID planId, String untestedResult) {
        return selectCount(new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .eq(TestPlanNodeSnapshot::getPlanId, planId)
                .eq(TestPlanNodeSnapshot::getIsAssociated, true)
                .eq(TestPlanNodeSnapshot::getLastResult, untestedResult));
    }

    default void deleteByPlanIdAndDocumentId(UUID planId, UUID documentSnapshotId) {
        delete(new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .eq(TestPlanNodeSnapshot::getPlanId, planId)
                .eq(TestPlanNodeSnapshot::getDocumentSnapshotId, documentSnapshotId));
    }

    default void deleteByPlanId(UUID planId) {
        delete(new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .eq(TestPlanNodeSnapshot::getPlanId, planId));
    }

    /** 快照版本计算的用例结构节点（详设 3.7）：关联且为用例 / 前置 / 步骤 / 预期，按 sortOrder,id 稳定排序 */
    default List<TestPlanNodeSnapshot> listRevisionNodesByPlanId(UUID planId) {
        return selectList(new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .eq(TestPlanNodeSnapshot::getPlanId, planId)
                .eq(TestPlanNodeSnapshot::getIsDeleted, false)
                .eq(TestPlanNodeSnapshot::getIsAssociated, true)
                .in(TestPlanNodeSnapshot::getType, List.of(
                        Constants.NodeType.CASE, Constants.NodeType.PRECONDITION,
                        Constants.NodeType.STEP, Constants.NodeType.EXPECTED))
                .orderByAsc(TestPlanNodeSnapshot::getSortOrder)
                .orderByAsc(TestPlanNodeSnapshot::getId));
    }

    /** 冻结结构用：全部未删除的用例结构节点（含非关联子节点），按 sortOrder,id 稳定排序 */
    default List<TestPlanNodeSnapshot> listStructuralNodesByPlanId(UUID planId) {
        return selectList(new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .eq(TestPlanNodeSnapshot::getPlanId, planId)
                .eq(TestPlanNodeSnapshot::getIsDeleted, false)
                .in(TestPlanNodeSnapshot::getType, List.of(
                        Constants.NodeType.CASE, Constants.NodeType.PRECONDITION,
                        Constants.NodeType.STEP, Constants.NodeType.EXPECTED))
                .orderByAsc(TestPlanNodeSnapshot::getSortOrder)
                .orderByAsc(TestPlanNodeSnapshot::getId));
    }

    /** 计划内关联用例节点（precheck 与 caseIds 归属校验） */
    default List<TestPlanNodeSnapshot> listCaseSnapshotsByPlanId(UUID planId) {
        return selectList(new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .eq(TestPlanNodeSnapshot::getPlanId, planId)
                .eq(TestPlanNodeSnapshot::getIsDeleted, false)
                .eq(TestPlanNodeSnapshot::getIsAssociated, true)
                .eq(TestPlanNodeSnapshot::getType, Constants.NodeType.CASE)
                .orderByAsc(TestPlanNodeSnapshot::getSortOrder)
                .orderByAsc(TestPlanNodeSnapshot::getId));
    }

    /** 追加执行记录前锁定节点行；与计划级分布式锁同用，防止并发改判交叉写入 */
    default TestPlanNodeSnapshot selectByIdForUpdate(UUID id) {
        return selectOne(new LambdaQueryWrapperX<TestPlanNodeSnapshot>()
                .eq(TestPlanNodeSnapshot::getId, id)
                .last("FOR UPDATE"));
    }

    /** 顺序建议采纳只重排 sortOrder（详设 4.4）：更新载体仅带 id + 本次变更列（C11） */
    default void updateSortOrder(UUID id, Integer sortOrder) {
        TestPlanNodeSnapshot update = new TestPlanNodeSnapshot();
        update.setId(id);
        update.setSortOrder(sortOrder);
        updateById(update);
    }
}
