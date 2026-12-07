package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.model.entity.ai.UiActionLog;
import io.github.xiaomisum.robotest.model.entity.ai.UiVerdictReview;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanExecutionRecord;
import io.github.xiaomisum.robotest.repository.ai.UiActionLogMapper;
import io.github.xiaomisum.robotest.repository.ai.UiVerdictReviewMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanExecutionRecordMapper;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * 判定复核抽样登记（详设 4.3）：批次进入 closed / aborted 时，以本批次 source = ai 的执行记录为总体
 * （含 skipped），按 k = max(1, ceil(n × 10%)) 等距抽样登记待复核行；同一执行记录只登记一次。
 * 登记失败不影响批次终态，留待查询时补登记兜底。
 */
@Service
public class UiVerdictReviewService {

    private static final Logger log = LoggerFactory.getLogger(UiVerdictReviewService.class);

    /** 复核抽样比例（分母 10 = 10%）；至少 1 条，避免小批次无人复核。 */
    private static final int SAMPLE_RATE_DENOMINATOR = 10;

    @Resource
    private UiVerdictReviewMapper reviewMapper;
    @Resource
    private TestPlanExecutionRecordMapper recordMapper;
    @Resource
    private UiActionLogMapper actionLogMapper;

    /** 批次终态登记；无 AI 记录或已登记过时静默跳过。 */
    public void registerForExecution(UUID projectId, UUID taskId, UUID executionId) {
        if (projectId == null || taskId == null || executionId == null) {
            return;
        }
        List<TestPlanExecutionRecord> records = recordMapper.selectAiByExecution(executionId);
        if (records.isEmpty()) {
            return;
        }
        for (int index : sampleIndices(records.size())) {
            TestPlanExecutionRecord record = records.get(index);
            if (record.getId() == null || reviewMapper.existsByRecordId(record.getId())) {
                continue;
            }
            UiActionLog verdictLog = actionLogMapper.selectVerdictByExecutionAndNode(
                    executionId, record.getSnapshotNodeId());
            UiVerdictReview review = new UiVerdictReview();
            review.setProjectId(projectId);
            review.setTaskId(taskId);
            review.setExecutionId(executionId);
            review.setRecordId(record.getId());
            review.setSnapshotNodeId(record.getSnapshotNodeId());
            review.setCaseSort(verdictLog == null || verdictLog.getCaseSort() == null
                    ? index + 1 : verdictLog.getCaseSort() + 1);
            review.setAiResult(record.getResult());
            review.setAiNote(record.getNote());
            review.setScreenshotRef(verdictLog == null ? null : verdictLog.getScreenshotRef());
            try {
                reviewMapper.insert(review);
            } catch (DuplicateKeyException e) {
                // 终态登记与查询补登记并发时由唯一索引兜底，重复即视为已登记。
            }
        }
    }

    /**
     * 等距抽样下标：k = max(1, ceil(n × 10%))，第 i 条取 floor(i × n / k)（i 从 0 起）。
     * 返回升序且不重复。
     */
    static int[] sampleIndices(int n) {
        if (n <= 0) {
            return new int[0];
        }
        int k = Math.max(1, (n + SAMPLE_RATE_DENOMINATOR - 1) / SAMPLE_RATE_DENOMINATOR);
        int[] indices = new int[k];
        for (int i = 0; i < k; i++) {
            indices[i] = (int) Math.floor((double) i * n / k);
        }
        return indices;
    }
}
