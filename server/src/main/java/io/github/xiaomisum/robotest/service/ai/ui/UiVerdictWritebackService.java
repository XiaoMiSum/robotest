package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.repository.ai.AiTaskExecutionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.service.domain.plan.PlanExecutionRecordAppender;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.xiaomisum.robotest.service.ai.task.handler.ModelOutputSupport.parseUuid;

/**
 * 已校验证据结果的内部追加入口（详设 4.2 步骤 6）：不新增公开 API、不启动批次执行。
 * 锁序与终态路径同向：task → latest execution → 计划级节点锁；终态先赢则整段跳过。
 */
@Service
public class UiVerdictWritebackService {

    @Resource
    private AiTaskMapper taskMapper;
    @Resource
    private AiTaskExecutionMapper executionMapper;
    @Resource
    private PlanExecutionRecordAppender appender;

    /**
     * 仅接受经过 {@link UiVerdictValidator} 校验的四值结论；重复 / 较新人工 / 错归属 / 终态迟到一律静默跳过。
     *
     * @return 是否真的追加了执行记录
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean appendVerifiedVerdict(UUID taskId, UUID executionId, UUID snapshotNodeId,
                                         UiVerdictValidator.Result verdict, String note) {
        String result = verdict == null ? null : resultOf(verdict.verdict());
        if (taskId == null || executionId == null || snapshotNodeId == null || result == null) {
            return false;
        }
        AiTask task = taskMapper.selectByIdForUpdate(taskId);
        if (task == null || !Constants.AiTaskFlowStatus.RUNNING.equals(task.getStatus())
                || !Constants.AiTaskType.UI_EXECUTION.equals(task.getType())) {
            return false;
        }
        AiTaskExecution latest = executionMapper.selectLatestByTaskIdForUpdate(taskId);
        if (latest == null || !executionId.equals(latest.getId()) || !isRunning(latest.getStatus())) {
            return false;
        }
        Map<String, Object> input = task.getInput();
        Map<?, ?> frozen = frozenOf(input);
        // 实际冻结形状：planId 在 task.input 根（UiExecutionInput.toInputMap），cases 在 input.frozen；
        // 也兼容调用方直接传冻结体本身，避免把合法批次误判为错归属。
        UUID planId = parseUuid(input == null ? null : input.get("planId"));
        if (planId == null && frozen != null) {
            planId = parseUuid(frozen.get("planId"));
        }
        if (planId == null || !containsCase(input, frozen, snapshotNodeId)) {
            return false;
        }
        return appender.append(new PlanExecutionRecordAppender.Command(planId, snapshotNodeId,
                task.getSubmittedBy(), executionId, Constants.ExecutionRecordSource.AI, result, note,
                task.getCreatedAt())) == PlanExecutionRecordAppender.AppendResult.APPENDED;
    }

    private static Map<?, ?> frozenOf(Map<String, Object> input) {
        if (input == null) {
            return null;
        }
        Object frozen = input.get("frozen");
        return frozen instanceof Map<?, ?> map ? map : null;
    }

    private static boolean containsCase(Map<String, Object> input, Map<?, ?> frozen, UUID snapshotNodeId) {
        String nodeId = snapshotNodeId.toString();
        return containsNodeId(input == null ? null : input.get("cases"), nodeId)
                || containsNodeId(input == null ? null : input.get("caseIds"), nodeId)
                || (frozen != null && (containsNodeId(frozen.get("cases"), nodeId)
                || containsNodeId(frozen.get("caseIds"), nodeId)));
    }

    private static boolean containsNodeId(Object rawCases, String nodeId) {
        if (!(rawCases instanceof List<?> cases)) {
            return false;
        }
        return cases.stream().anyMatch(item -> {
            if (item instanceof Map<?, ?> map) {
                return nodeId.equals(String.valueOf(map.get("nodeId")));
            }
            return item != null && nodeId.equals(item.toString());
        });
    }

    private static String resultOf(UiVerdictValidator.Verdict verdict) {
        return switch (verdict) {
            case PASS -> Constants.ExecutionResult.PASS;
            case FAIL -> Constants.ExecutionResult.FAIL;
            case BLOCK -> Constants.ExecutionResult.BLOCK;
            case SKIPPED -> Constants.ExecutionResult.SKIPPED;
        };
    }

    private static boolean isRunning(String status) {
        return Constants.AiTaskExecutionStatus.RUNNING.equals(status);
    }
}
