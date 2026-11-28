package io.github.xiaomisum.robotest.repository.ai;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import xyz.migoo.framework.common.pojo.PageParam;
import xyz.migoo.framework.common.pojo.PageResult;
import xyz.migoo.framework.common.util.JsonUtils;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;
import xyz.migoo.framework.mybatis.core.LambdaUpdateWrapperX;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 任务主表数据访问（总册 2.6.1 新状态机：running → proposals_ready → closed / aborted）；
 * 执行态与心跳在 {@link AiTaskExecutionMapper}，本表只做任务态流转与汇总回写。
 */
public interface AiTaskMapper extends BaseMapperX<AiTask> {

    /** 生命周期统一锁序的第一把锁：task → execution。 */
    default AiTask selectByIdForUpdate(UUID id) {
        return selectOne(new LambdaQueryWrapperX<AiTask>()
                .eq(AiTask::getId, id)
                .last("FOR UPDATE"));
    }

    /**
     * 同项目同类型的进行中任务（同输入去重比对用）：
     * 未终态 = running / proposals_ready（已 aborted / closed 不占位）。
     */
    default List<AiTask> listInProgressByType(UUID projectId, String type) {
        return selectList(new LambdaQueryWrapperX<AiTask>()
                .eq(AiTask::getProjectId, projectId)
                .eq(AiTask::getType, type)
                .in(AiTask::getStatus, List.of(Constants.AiTaskFlowStatus.RUNNING,
                        Constants.AiTaskFlowStatus.PROPOSALS_READY)));
    }

    /**
     * 任务列表（详设 3.6.3）：按项目上下文过滤项目内全部任务，不按提交人过滤。
     */
    default PageResult<AiTask> findPage(PageParam pageParam, UUID projectId, String type, String status) {
        LambdaQueryWrapperX<AiTask> wrapper = new LambdaQueryWrapperX<AiTask>()
                .eqIfPresent(AiTask::getProjectId, projectId)
                .eqIfPresent(AiTask::getType, type)
                .eqIfPresent(AiTask::getStatus, status)
                .orderByDesc(AiTask::getCreatedAt);
        return selectPage(pageParam, wrapper);
    }

    /**
     * 按文档 / 节点查询最近一次任务（详设 3.6.3）：nodeId 为空时仅按 documentId 匹配（文档级任务）；
     * 有项目上下文时项目内成员任务均可见，无项目上下文时回退为本人任务。
     */
    default AiTask selectLatestByNode(String type, String documentId, String nodeId, UUID projectId, UUID userId) {
        LambdaQueryWrapperX<AiTask> wrapper = new LambdaQueryWrapperX<AiTask>()
                .eq(AiTask::getType, type)
                .orderByDesc(AiTask::getCreatedAt);
        wrapper.apply("input->>'documentId' = {0}", documentId);
        if (nodeId != null && !nodeId.isBlank()) {
            wrapper.apply("input->'nodeIds' @> jsonb_build_array(CAST({0} AS text))", nodeId);
        }
        if (projectId == null) {
            wrapper.eq(AiTask::getSubmittedBy, userId);
        } else {
            wrapper.and(w -> w.eq(AiTask::getProjectId, projectId)
                    .or(personal -> personal.isNull(AiTask::getProjectId).eq(AiTask::getSubmittedBy, userId)));
        }
        wrapper.last("LIMIT 1");
        return selectOne(wrapper);
    }

    /**
     * 按评审查询最近一次 AI 评审任务（详设 3.4）：可见范围与按文档查询一致。
     */
    default AiTask selectLatestByReviewId(String type, String reviewId, UUID projectId, UUID userId) {
        LambdaQueryWrapperX<AiTask> wrapper = new LambdaQueryWrapperX<AiTask>()
                .eq(AiTask::getType, type)
                .orderByDesc(AiTask::getCreatedAt);
        wrapper.apply("input->>'reviewId' = {0}", reviewId);
        if (projectId == null) {
            wrapper.eq(AiTask::getSubmittedBy, userId);
        } else {
            wrapper.and(w -> w.eq(AiTask::getProjectId, projectId)
                    .or(personal -> personal.isNull(AiTask::getProjectId).eq(AiTask::getSubmittedBy, userId)));
        }
        wrapper.last("LIMIT 1");
        return selectOne(wrapper);
    }

    /**
     * 按计划查询最近一次执行顺序建议任务（详设 3.6.3）：可见范围与按文档查询一致。
     */
    default AiTask selectLatestByPlanId(String type, String planId, UUID projectId, UUID userId) {
        LambdaQueryWrapperX<AiTask> wrapper = new LambdaQueryWrapperX<AiTask>()
                .eq(AiTask::getType, type)
                .orderByDesc(AiTask::getCreatedAt);
        wrapper.apply("input->>'planId' = {0}", planId);
        if (projectId == null) {
            wrapper.eq(AiTask::getSubmittedBy, userId);
        } else {
            wrapper.and(w -> w.eq(AiTask::getProjectId, projectId)
                    .or(personal -> personal.isNull(AiTask::getProjectId).eq(AiTask::getSubmittedBy, userId)));
        }
        wrapper.last("LIMIT 1");
        return selectOne(wrapper);
    }

    /**
     * 进行中任务计数（详设 3.6.3 顶栏指示器）：status = running（含执行挂起），过滤口径与列表一致。
     */
    default long countActive(UUID projectId) {
        LambdaQueryWrapperX<AiTask> wrapper = new LambdaQueryWrapperX<AiTask>()
                .eq(AiTask::getStatus, Constants.AiTaskFlowStatus.RUNNING)
                .eqIfPresent(AiTask::getProjectId, projectId);
        return selectCount(wrapper);
    }

    /**
     * 任务态流转（总册 3.6：running → proposals_ready → closed / aborted）：
     * 条件写——仅 running / proposals_ready 可流转，与终止竞争以先到者为准。
     */
    default boolean markFlowStatus(UUID id, String status) {
        return update(null, new LambdaUpdateWrapperX<AiTask>()
                .eq(AiTask::getId, id)
                .in(AiTask::getStatus,
                        Constants.AiTaskFlowStatus.RUNNING, Constants.AiTaskFlowStatus.PROPOSALS_READY)
                .set(AiTask::getStatus, status)
                .set(AiTask::getUpdatedAt, LocalDateTime.now())) == 1;
    }

    /** 任务终止（用户中止 / 预算耗尽 / 执行错误 / 总开关关闭 / 心跳超时）：带终止原因，条件写同 markFlowStatus */
    default boolean markAborted(UUID id, int terminateCode, String terminateMsg) {
        return update(null, new LambdaUpdateWrapperX<AiTask>()
                .eq(AiTask::getId, id)
                .in(AiTask::getStatus,
                        Constants.AiTaskFlowStatus.RUNNING, Constants.AiTaskFlowStatus.PROPOSALS_READY)
                .set(AiTask::getStatus, Constants.AiTaskFlowStatus.ABORTED)
                .set(AiTask::getTerminateCode, terminateCode)
                .set(AiTask::getTerminateMsg, terminateMsg)
                .set(AiTask::getUpdatedAt, LocalDateTime.now())) == 1;
    }

    /**
     * 再次执行（总册 3.6.4）：aborted / proposals_ready → running，并清空上一轮终止原因；
     * 同任务至多一个进行中执行由执行表唯一性在服务层保证。
     */
    default boolean markRerun(UUID id) {
        return update(null, new LambdaUpdateWrapperX<AiTask>()
                .eq(AiTask::getId, id)
                .in(AiTask::getStatus,
                        Constants.AiTaskFlowStatus.ABORTED, Constants.AiTaskFlowStatus.PROPOSALS_READY)
                .set(AiTask::getStatus, Constants.AiTaskFlowStatus.RUNNING)
                .set(AiTask::getTerminateCode, null)
                .set(AiTask::getTerminateMsg, null)
                .set(AiTask::getUpdatedAt, LocalDateTime.now())) == 1;
    }

    /** 文档级元数据落库（总册 2.6.1 result_meta，执行成功时由执行核写入一次） */
    default boolean markResultMeta(UUID id, Map<String, Object> resultMeta) {
        return update(null, new LambdaUpdateWrapperX<AiTask>()
                .eq(AiTask::getId, id)
                // wrapper.set 不套用 typeHandler，Map 直传会被 pgjdbc 当 hstore 解析
                .set(AiTask::getResultMeta, resultMeta == null ? null : JsonUtils.toJsonString(resultMeta))
                .set(AiTask::getUpdatedAt, LocalDateTime.now())) == 1;
    }

    /** 任务级 token 汇总（总册 2.6.1：跨全部执行累加，执行终态时回写） */
    default boolean accumulateTokens(UUID id, int tokensIn, int tokensOut) {
        return update(null, new LambdaUpdateWrapperX<AiTask>()
                .eq(AiTask::getId, id)
                .setSql("tokens_in = tokens_in + " + tokensIn)
                .setSql("tokens_out = tokens_out + " + tokensOut)
                .set(AiTask::getUpdatedAt, LocalDateTime.now())) == 1;
    }

    /** 同计划进行中的 UI 批次（唯一索引的业务前置提示，并发以唯一索引兜底） */
    default AiTask findRunningUiByPlanId(UUID projectId, UUID planId) {
        return selectOne(new LambdaQueryWrapperX<AiTask>()
                .eq(AiTask::getType, Constants.AiTaskType.UI_EXECUTION)
                .eq(AiTask::getStatus, Constants.AiTaskFlowStatus.RUNNING)
                .eqIfPresent(AiTask::getProjectId, projectId)
                .apply("input->>'planId' = {0}", planId.toString())
                .last("LIMIT 1"));
    }

    /** 计划最近一次已终止 UI 批次：precheck 派生 actionOutcomeUnknown */
    default AiTask findLatestAbortedUiByPlanId(UUID projectId, UUID planId) {
        return selectOne(new LambdaQueryWrapperX<AiTask>()
                .eq(AiTask::getType, Constants.AiTaskType.UI_EXECUTION)
                .eq(AiTask::getStatus, Constants.AiTaskFlowStatus.ABORTED)
                .eqIfPresent(AiTask::getProjectId, projectId)
                .apply("input->>'planId' = {0}", planId.toString())
                .orderByDesc(AiTask::getCreatedAt)
                .last("LIMIT 1"));
    }

    /** UI 批次抢占后补写冻结输入：只更新 input 与 updated_at（C11） */
    default boolean updateInput(UUID id, Map<String, Object> input) {
        return update(null, new LambdaUpdateWrapperX<AiTask>()
                .eq(AiTask::getId, id)
                .set(AiTask::getInput, input == null ? null : JsonUtils.toJsonString(input))
                .set(AiTask::getUpdatedAt, LocalDateTime.now())) == 1;
    }

    /** 过程补充记录：wrapper.set 不套 typeHandler，Map 需序列化后写入 jsonb（C11 部分更新） */
    default boolean markAbortMeta(UUID id, Map<String, Object> abortMeta) {
        return update(null, new LambdaUpdateWrapperX<AiTask>()
                .eq(AiTask::getId, id)
                .set(AiTask::getAbortMeta, abortMeta == null ? null : JsonUtils.toJsonString(abortMeta))
                .set(AiTask::getUpdatedAt, LocalDateTime.now())) == 1;
    }
}
