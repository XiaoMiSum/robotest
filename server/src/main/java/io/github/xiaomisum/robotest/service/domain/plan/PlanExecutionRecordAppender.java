package io.github.xiaomisum.robotest.service.domain.plan;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanExecutionRecord;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import io.github.xiaomisum.robotest.repository.plan.TestPlanExecutionRecordMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanNodeSnapshotMapper;
import io.github.xiaomisum.robotest.service.ai.ui.PlanSnapshotLock;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 执行记录统一追加入口（详设 4.2 / 4.3）：人工与 AI 共用计划级锁和节点行锁，
 * 任何来源都不覆盖既有行，追加后由最新有效记录派生快照状态。
 */
@Component
public class PlanExecutionRecordAppender {

    public enum AppendResult { APPENDED, SKIPPED_DUPLICATE, SKIPPED_NEWER_MANUAL, SKIPPED_INVALID_NODE }

    public record Command(UUID planId, UUID snapshotNodeId, UUID executorId, UUID executionId,
                          String source, String result, String note, LocalDateTime aiTaskCreatedAt) {
    }

    @Resource
    private TestPlanExecutionRecordMapper recordMapper;
    @Resource
    private TestPlanNodeSnapshotMapper nodeSnapshotMapper;
    @Resource
    private PlanSnapshotLock planSnapshotLock;

    /**
     * aiTaskCreatedAt 非空时启用「较新人工改判阻止 AI 回写」判定；人工入口传空。
     * 锁序：计划级咨询锁 → 节点行；不获取任务 / 执行锁，避免与终态路径形成反向环。
     */
    @Transactional(rollbackFor = Exception.class)
    public AppendResult append(Command command) {
        planSnapshotLock.lock(command.planId());
        TestPlanNodeSnapshot node = nodeSnapshotMapper.selectByIdForUpdate(command.snapshotNodeId());
        if (node == null || !command.planId().equals(node.getPlanId())
                || Boolean.TRUE.equals(node.getIsDeleted())
                || !Boolean.TRUE.equals(node.getIsAssociated())
                || !Constants.NodeType.CASE.equals(node.getType())) {
            return AppendResult.SKIPPED_INVALID_NODE;
        }

        TestPlanExecutionRecord latest = recordMapper.selectLatestValidByPlanIdAndNodeId(
                command.planId(), command.snapshotNodeId());
        if (command.aiTaskCreatedAt() != null && latest != null
                && Constants.ExecutionRecordSource.MANUAL.equals(latest.getSource())
                && latest.getCreatedAt() != null && latest.getCreatedAt().isAfter(command.aiTaskCreatedAt())) {
            return AppendResult.SKIPPED_NEWER_MANUAL;
        }
        if (command.executionId() != null && recordMapper.existsByNodeAndExecution(
                command.planId(), command.snapshotNodeId(), command.executionId())) {
            return AppendResult.SKIPPED_DUPLICATE;
        }

        TestPlanExecutionRecord record = new TestPlanExecutionRecord();
        record.setPlanId(command.planId());
        record.setSnapshotNodeId(command.snapshotNodeId());
        record.setExecutorId(command.executorId());
        record.setExecutionId(command.executionId());
        record.setSource(command.source());
        record.setResult(command.result());
        record.setNote(command.note());
        record.setExecutedAt(LocalDateTime.now());
        try {
            recordMapper.insert(record);
        } catch (DuplicateKeyException e) {
            return AppendResult.SKIPPED_DUPLICATE;
        }

        TestPlanExecutionRecord effective = recordMapper.selectLatestValidByPlanIdAndNodeId(
                command.planId(), command.snapshotNodeId());
        if (effective == null) {
            effective = record;
        }
        TestPlanNodeSnapshot update = new TestPlanNodeSnapshot();
        update.setId(node.getId());
        update.setLastResult(effective.getResult());
        update.setLastExecutorId(effective.getExecutorId());
        update.setLastExecutedAt(effective.getExecutedAt());
        nodeSnapshotMapper.updateById(update);
        return AppendResult.APPENDED;
    }
}
