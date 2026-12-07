package io.github.xiaomisum.robotest.repository.ai;

import io.github.xiaomisum.robotest.model.entity.ai.UiVerdictReview;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;
import xyz.migoo.framework.mybatis.core.LambdaUpdateWrapperX;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public interface UiVerdictReviewMapper extends BaseMapperX<UiVerdictReview> {

    default boolean existsByRecordId(UUID recordId) {
        return selectCount(new LambdaQueryWrapperX<UiVerdictReview>()
                .eq(UiVerdictReview::getRecordId, recordId)) > 0;
    }

    /** 批次复核清单：项目 + 任务 + 执行隔离，按用例顺序稳定排序（3.10.1） */
    default List<UiVerdictReview> selectByExecution(UUID projectId, UUID taskId, UUID executionId) {
        return selectList(new LambdaQueryWrapperX<UiVerdictReview>()
                .eq(UiVerdictReview::getProjectId, projectId)
                .eq(UiVerdictReview::getTaskId, taskId)
                .eq(UiVerdictReview::getExecutionId, executionId)
                .orderByAsc(UiVerdictReview::getCaseSort)
                .orderByAsc(UiVerdictReview::getCreatedAt));
    }

    /** 提交定位：recordId 必须属于该任务当前执行，否则按复核记录无效处理（3.10.1） */
    default UiVerdictReview selectByTaskExecutionAndRecord(UUID taskId, UUID executionId, UUID recordId) {
        return selectOne(new LambdaQueryWrapperX<UiVerdictReview>()
                .eq(UiVerdictReview::getTaskId, taskId)
                .eq(UiVerdictReview::getExecutionId, executionId)
                .eq(UiVerdictReview::getRecordId, recordId));
    }

    /**
     * 提交复核（C11）：条件更新仅命中待复核行，先写者赢；
     * 返回 0 表示已被他人复核或记录不存在。
     */
    default int submitReview(UUID id, String reviewResult, String reviewNote, UUID reviewerId,
            LocalDateTime reviewedAt) {
        return update(null, new LambdaUpdateWrapperX<UiVerdictReview>()
                .eq(UiVerdictReview::getId, id)
                .isNull(UiVerdictReview::getReviewResult)
                .set(UiVerdictReview::getReviewResult, reviewResult)
                .set(UiVerdictReview::getReviewNote, reviewNote)
                .set(UiVerdictReview::getReviewerId, reviewerId)
                .set(UiVerdictReview::getReviewedAt, reviewedAt));
    }
}
