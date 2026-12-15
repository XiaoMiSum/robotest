package io.github.xiaomisum.robotest.repository.plan;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanModuleSnapshot;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.util.List;
import java.util.UUID;

public interface TestPlanModuleSnapshotMapper extends BaseMapperX<TestPlanModuleSnapshot> {

    default List<TestPlanModuleSnapshot> listByPlanId(UUID planId) {
        return selectList(new LambdaQueryWrapperX<TestPlanModuleSnapshot>()
                .eq(TestPlanModuleSnapshot::getPlanId, planId));
    }

    default List<TestPlanModuleSnapshot> listSortedByPlanId(UUID planId) {
        return selectList(new LambdaQueryWrapperX<TestPlanModuleSnapshot>()
                .eq(TestPlanModuleSnapshot::getPlanId, planId)
                .orderByAsc(TestPlanModuleSnapshot::getSortOrder)
                .orderByAsc(TestPlanModuleSnapshot::getId));
    }

    default List<TestPlanModuleSnapshot> listByPlanIdAndType(UUID planId, String type) {
        return selectList(new LambdaQueryWrapperX<TestPlanModuleSnapshot>()
                .eq(TestPlanModuleSnapshot::getPlanId, planId)
                .eq(TestPlanModuleSnapshot::getType, type)
                .isNotNull(TestPlanModuleSnapshot::getOriginalModuleId));
    }

    default TestPlanModuleSnapshot findByPlanIdAndOriginalModuleId(UUID planId, UUID originalModuleId) {
        return selectOne(new LambdaQueryWrapperX<TestPlanModuleSnapshot>()
                .eq(TestPlanModuleSnapshot::getPlanId, planId)
                .eq(TestPlanModuleSnapshot::getOriginalModuleId, originalModuleId));
    }

    default void deleteByPlanId(UUID planId) {
        delete(new LambdaQueryWrapperX<TestPlanModuleSnapshot>()
                .eq(TestPlanModuleSnapshot::getPlanId, planId));
    }

    /** 快照版本计算的模块锚点候选（详设 3.7）：未删除的文档 / 目录，祖先由调用方沿 parentId 收敛 */
    default List<TestPlanModuleSnapshot> listRevisionModulesByPlanId(UUID planId) {
        return selectList(new LambdaQueryWrapperX<TestPlanModuleSnapshot>()
                .eq(TestPlanModuleSnapshot::getPlanId, planId)
                .eq(TestPlanModuleSnapshot::getIsDeleted, false)
                .isNotNull(TestPlanModuleSnapshot::getOriginalModuleId)
                .in(TestPlanModuleSnapshot::getType, java.util.List.of(
                        Constants.ModuleType.DOCUMENT, Constants.ModuleType.DIRECTORY))
                .orderByAsc(TestPlanModuleSnapshot::getSortOrder)
                .orderByAsc(TestPlanModuleSnapshot::getId));
    }
}
