package io.github.xiaomisum.robotest.repository.ai;

import io.github.xiaomisum.robotest.model.entity.ai.UiActionLog;
import xyz.migoo.framework.common.pojo.PageParam;
import xyz.migoo.framework.common.pojo.PageResult;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.util.List;
import java.util.UUID;

public interface UiActionLogMapper extends BaseMapperX<UiActionLog> {

    default Integer nextSeq(UUID executionId, int caseSort) {
        var last = selectOne(new LambdaQueryWrapperX<UiActionLog>()
                .eq(UiActionLog::getExecutionId, executionId)
                .eq(UiActionLog::getCaseSort, caseSort)
                .orderByDesc(UiActionLog::getSeq)
                .last("LIMIT 1"));
        return last == null || last.getSeq() == null ? 1 : last.getSeq() + 1;
    }

    default List<UiActionLog> selectByCase(UUID executionId, int caseSort) {
        return selectList(new LambdaQueryWrapperX<UiActionLog>()
                .eq(UiActionLog::getExecutionId, executionId)
                .eq(UiActionLog::getCaseSort, caseSort)
                .orderByAsc(UiActionLog::getSeq));
    }

    /** 批次动作明细分页（3.10）：项目 + 执行隔离，按 (caseSort, seq) 升序命中 idx_ui_action_log_execution */
    default PageResult<UiActionLog> findPage(PageParam pageParam, UUID projectId, UUID executionId,
            UUID snapshotNodeId) {
        return selectPage(pageParam, new LambdaQueryWrapperX<UiActionLog>()
                .eq(UiActionLog::getProjectId, projectId)
                .eq(UiActionLog::getExecutionId, executionId)
                .eqIfPresent(UiActionLog::getSnapshotNodeId, snapshotNodeId)
                .orderByAsc(UiActionLog::getCaseSort, UiActionLog::getSeq));
    }

    /** 截图换签前置：ref 必须属于本任务轨迹，禁止跨任务 / 跨项目探测任意对象 key（3.10） */
    default boolean existsByTaskAndRef(UUID projectId, UUID taskId, String ref) {
        return selectCount(new LambdaQueryWrapperX<UiActionLog>()
                .eq(UiActionLog::getProjectId, projectId)
                .eq(UiActionLog::getTaskId, taskId)
                .eq(UiActionLog::getScreenshotRef, ref)) > 0;
    }

    /** 批次进入终态时登记截图清理任务：按执行汇总每个对象及其是否被 verdict 行引用。 */
    default List<UiActionLog> selectScreenshotsByExecution(UUID executionId) {
        return selectList(new LambdaQueryWrapperX<UiActionLog>()
                .eq(UiActionLog::getExecutionId, executionId)
                .isNotNull(UiActionLog::getScreenshotRef));
    }

    /** 孤儿判定：任意轨迹仍引用该对象时不按孤儿清理。 */
    default boolean existsByScreenshotRef(String ref) {
        return selectCount(new LambdaQueryWrapperX<UiActionLog>()
                .eq(UiActionLog::getScreenshotRef, ref)) > 0;
    }

    /** 判定复核抽样：取该用例在本批次的 verdict 行，回填 caseSort 与证据截图（3.10.1） */
    default UiActionLog selectVerdictByExecutionAndNode(UUID executionId, UUID snapshotNodeId) {
        return selectOne(new LambdaQueryWrapperX<UiActionLog>()
                .eq(UiActionLog::getExecutionId, executionId)
                .eq(UiActionLog::getSnapshotNodeId, snapshotNodeId)
                .eq(UiActionLog::getKind, "verdict")
                .orderByDesc(UiActionLog::getSeq)
                .last("LIMIT 1"));
    }
}
