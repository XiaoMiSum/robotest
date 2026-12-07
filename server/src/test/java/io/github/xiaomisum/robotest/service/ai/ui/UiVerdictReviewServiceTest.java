package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.model.entity.ai.UiActionLog;
import io.github.xiaomisum.robotest.model.entity.ai.UiVerdictReview;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanExecutionRecord;
import io.github.xiaomisum.robotest.repository.ai.UiActionLogMapper;
import io.github.xiaomisum.robotest.repository.ai.UiVerdictReviewMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanExecutionRecordMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 判定复核抽样（详设 4.3）：等距抽样下标、批次终态登记与重复登记兜底。
 */
@ExtendWith(MockitoExtension.class)
class UiVerdictReviewServiceTest {

    private static final UUID PROJECT_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID EXECUTION_ID = UUID.randomUUID();

    @Mock
    private UiVerdictReviewMapper reviewMapper;
    @Mock
    private TestPlanExecutionRecordMapper recordMapper;
    @Mock
    private UiActionLogMapper actionLogMapper;

    @InjectMocks
    private UiVerdictReviewService service;

    @Test
    void sampleIndices_emptyAndSingleton() {
        assertArrayEquals(new int[0], UiVerdictReviewService.sampleIndices(0));
        assertArrayEquals(new int[]{0}, UiVerdictReviewService.sampleIndices(1));
        assertArrayEquals(new int[]{0}, UiVerdictReviewService.sampleIndices(10));
    }

    @Test
    void sampleIndices_atLeastOneAndTenPercent() {
        // n=11 → k=2，第 0/1 条取 floor(0)、floor(5.5)=5
        assertArrayEquals(new int[]{0, 5}, UiVerdictReviewService.sampleIndices(11));
        // n=20 → k=2
        assertArrayEquals(new int[]{0, 10}, UiVerdictReviewService.sampleIndices(20));
        // n=60 → k=6，等距 0/10/20/30/40/50
        assertArrayEquals(new int[]{0, 10, 20, 30, 40, 50}, UiVerdictReviewService.sampleIndices(60));
    }

    @Test
    void register_noAiRecords_skips() {
        when(recordMapper.selectAiByExecution(EXECUTION_ID)).thenReturn(List.of());

        service.registerForExecution(PROJECT_ID, TASK_ID, EXECUTION_ID);

        verify(reviewMapper, never()).insert(any(UiVerdictReview.class));
    }

    @Test
    void register_smallBatch_samplesFirstRecordWithEvidence() {
        UUID nodeId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        TestPlanExecutionRecord record = record(recordId, nodeId, "pass", "[AI判定] 通过");
        when(recordMapper.selectAiByExecution(EXECUTION_ID)).thenReturn(List.of(record));
        UiActionLog verdict = new UiActionLog();
        verdict.setCaseSort(3);
        verdict.setScreenshotRef("shot-1");
        when(actionLogMapper.selectVerdictByExecutionAndNode(EXECUTION_ID, nodeId)).thenReturn(verdict);

        service.registerForExecution(PROJECT_ID, TASK_ID, EXECUTION_ID);

        ArgumentCaptor<UiVerdictReview> captor = ArgumentCaptor.forClass(UiVerdictReview.class);
        verify(reviewMapper).insert(captor.capture());
        UiVerdictReview saved = captor.getValue();
        assertEquals(PROJECT_ID, saved.getProjectId());
        assertEquals(TASK_ID, saved.getTaskId());
        assertEquals(EXECUTION_ID, saved.getExecutionId());
        assertEquals(recordId, saved.getRecordId());
        assertEquals(nodeId, saved.getSnapshotNodeId());
        assertEquals(4, saved.getCaseSort());
        assertEquals("pass", saved.getAiResult());
        assertEquals("[AI判定] 通过", saved.getAiNote());
        assertEquals("shot-1", saved.getScreenshotRef());
        assertNull(saved.getReviewResult());
    }

    @Test
    void register_alreadyRegistered_skipsInsert() {
        UUID nodeId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        TestPlanExecutionRecord record = record(recordId, nodeId, "fail", "note");
        when(recordMapper.selectAiByExecution(EXECUTION_ID)).thenReturn(List.of(record));
        when(reviewMapper.existsByRecordId(recordId)).thenReturn(true);

        service.registerForExecution(PROJECT_ID, TASK_ID, EXECUTION_ID);

        verify(reviewMapper, never()).insert(any(UiVerdictReview.class));
        verifyNoInteractions(actionLogMapper);
    }

    @Test
    void register_missingVerdictLog_fallsBackToRecordOrder() {
        UUID nodeId = UUID.randomUUID();
        TestPlanExecutionRecord record = record(UUID.randomUUID(), nodeId, "skipped", "跳过");
        when(recordMapper.selectAiByExecution(EXECUTION_ID)).thenReturn(List.of(record));
        when(actionLogMapper.selectVerdictByExecutionAndNode(EXECUTION_ID, nodeId)).thenReturn(null);

        service.registerForExecution(PROJECT_ID, TASK_ID, EXECUTION_ID);

        ArgumentCaptor<UiVerdictReview> captor = ArgumentCaptor.forClass(UiVerdictReview.class);
        verify(reviewMapper).insert(captor.capture());
        assertEquals(1, captor.getValue().getCaseSort());
        assertNull(captor.getValue().getScreenshotRef());
    }

    @Test
    void register_duplicateKey_swallowed() {
        UUID nodeId = UUID.randomUUID();
        TestPlanExecutionRecord record = record(UUID.randomUUID(), nodeId, "block", "阻塞");
        when(recordMapper.selectAiByExecution(EXECUTION_ID)).thenReturn(List.of(record));
        when(actionLogMapper.selectVerdictByExecutionAndNode(EXECUTION_ID, nodeId)).thenReturn(null);
        when(reviewMapper.insert(any(UiVerdictReview.class)))
                .thenThrow(new DuplicateKeyException("duplicate"));

        service.registerForExecution(PROJECT_ID, TASK_ID, EXECUTION_ID);

        verify(reviewMapper).insert(any(UiVerdictReview.class));
    }

    @Test
    void register_multipleRecords_usesEquidistantSample() {
        List<TestPlanExecutionRecord> records = new java.util.ArrayList<>();
        for (int i = 0; i < 11; i++) {
            records.add(record(UUID.randomUUID(), UUID.randomUUID(), "pass", "note" + i));
        }
        when(recordMapper.selectAiByExecution(EXECUTION_ID)).thenReturn(records);
        when(actionLogMapper.selectVerdictByExecutionAndNode(any(), any())).thenReturn(null);

        service.registerForExecution(PROJECT_ID, TASK_ID, EXECUTION_ID);

        // k = max(1, ceil(11 × 10%)) = 2
        verify(reviewMapper, times(2)).insert(any(UiVerdictReview.class));
    }

    private static TestPlanExecutionRecord record(UUID recordId, UUID nodeId, String result, String note) {
        TestPlanExecutionRecord record = new TestPlanExecutionRecord();
        record.setId(recordId);
        record.setSnapshotNodeId(nodeId);
        record.setResult(result);
        record.setNote(note);
        return record;
    }
}
