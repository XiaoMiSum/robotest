package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.ai.UiActionLog;
import io.github.xiaomisum.robotest.repository.ai.AiTaskExecutionMapper;
import io.github.xiaomisum.robotest.repository.ai.UiActionLogMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 只增不改：终态后迟到明细一律丢弃，序号在执行 + 用例内单调递增。 */
@Component
public class UiActionLogRecorder {

    private static final Set<String> PHASES = Set.of("action", "verify");
    private static final Set<String> KINDS = Set.of("action", "action_failed", "observe", "verdict", "decompose");

    @Resource
    private UiActionLogMapper mapper;
    @Resource
    private AiTaskExecutionMapper executionMapper;

    public record Command(UUID projectId, UUID taskId, UUID executionId, UUID planId, UUID snapshotNodeId,
                          int caseSort, String phase, String kind, String action, String targetRef,
                          Map<String, Object> params, String actionText, String reasonCode,
                          Map<String, Object> observation, String screenshotRef, Integer tokensIn,
                          Integer tokensOut) {
    }

    /**
     * @return 写入的用例内序号；执行已终态或参数不合法时返回 null。
     */
    @Transactional(rollbackFor = Exception.class)
    public Integer append(Command command) {
        if (command == null || command.projectId() == null || command.taskId() == null
                || command.executionId() == null || command.planId() == null || command.snapshotNodeId() == null
                || command.caseSort() < 0 || !PHASES.contains(command.phase()) || !KINDS.contains(command.kind())) {
            return null;
        }
        var execution = executionMapper.selectByIdForUpdate(command.executionId());
        if (execution == null || !command.executionId().equals(execution.getId())
                || !Constants.AiTaskExecutionStatus.RUNNING.equals(execution.getStatus())) {
            return null;
        }
        var row = new UiActionLog();
        row.setProjectId(command.projectId());
        row.setTaskId(command.taskId());
        row.setExecutionId(command.executionId());
        row.setPlanId(command.planId());
        row.setSnapshotNodeId(command.snapshotNodeId());
        row.setCaseSort(command.caseSort());
        row.setPhase(command.phase());
        row.setSeq(mapper.nextSeq(command.executionId(), command.caseSort()));
        row.setKind(command.kind());
        row.setAction(command.action());
        row.setTargetRef(command.targetRef() == null ? refOf(command.params()) : command.targetRef());
        row.setParams(command.params());
        row.setActionText(command.actionText());
        row.setReasonCode(command.reasonCode());
        row.setObservation(command.observation());
        row.setObservationDigest(UiTraceText.digest(command.observation()));
        row.setScreenshotRef(command.screenshotRef());
        row.setTokensIn(command.tokensIn());
        row.setTokensOut(command.tokensOut());
        return mapper.insert(row) == 1 ? row.getSeq() : null;
    }

    /** 轨迹按用例折叠元素引用时，动作行直接给出本次点击 / 输入的元素引用。 */
    private static String refOf(Map<String, Object> params) {
        if (params == null || !(params.get("ref") instanceof String ref) || ref.isBlank()) {
            return null;
        }
        return ref.length() <= 20 ? ref : ref.substring(0, 20);
    }
}
