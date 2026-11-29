package io.github.xiaomisum.robotest.service.domain.plan;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanExecutionRecord;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import io.github.xiaomisum.robotest.repository.plan.TestPlanExecutionRecordMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanNodeSnapshotMapper;
import io.github.xiaomisum.robotest.service.ai.ui.PlanSnapshotLock;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 执行记录统一追加：去重、较新人工优先、最新有效记录派生与部分更新（详设 4.2 / 4.3）。 */
@ExtendWith(MockitoExtension.class)
class PlanExecutionRecordAppenderTest {

    private static final UUID PLAN_ID = UUID.randomUUID();
    private static final UUID NODE_ID = UUID.randomUUID();
    private static final UUID EXECUTION_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final LocalDateTime TASK_CREATED_AT = LocalDateTime.of(2026, 11, 29, 10, 0);

    @Mock private TestPlanExecutionRecordMapper recordMapper;
    @Mock private TestPlanNodeSnapshotMapper nodeSnapshotMapper;
    @Mock private PlanSnapshotLock planSnapshotLock;

    private PlanExecutionRecordAppender appender;

    @BeforeAll
    static void initTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        if (TableInfoHelper.getTableInfo(TestPlanExecutionRecord.class) == null) {
            TableInfoHelper.initTableInfo(assistant, TestPlanExecutionRecord.class);
        }
        if (TableInfoHelper.getTableInfo(TestPlanNodeSnapshot.class) == null) {
            TableInfoHelper.initTableInfo(assistant, TestPlanNodeSnapshot.class);
        }
    }

    @BeforeEach
    void setUp() {
        appender = new PlanExecutionRecordAppender();
        ReflectionTestUtils.setField(appender, "recordMapper", recordMapper);
        ReflectionTestUtils.setField(appender, "nodeSnapshotMapper", nodeSnapshotMapper);
        ReflectionTestUtils.setField(appender, "planSnapshotLock", planSnapshotLock);
        lenient().when(nodeSnapshotMapper.selectByIdForUpdate(NODE_ID)).thenReturn(validNode());
        lenient().when(recordMapper.insertAiRecord(any(TestPlanExecutionRecord.class))).thenReturn(1);
    }

    @Test
    void append_aiCase_appendsAndDerivesLatestValidRecord() {
        LocalDateTime executedAt = TASK_CREATED_AT.plusMinutes(2);
        TestPlanExecutionRecord latest = record(Constants.ExecutionResult.BLOCK, USER_ID, executedAt);
        when(recordMapper.selectLatestValidByPlanIdAndNodeId(PLAN_ID, NODE_ID)).thenReturn(null, latest);

        PlanExecutionRecordAppender.AppendResult result = appender.append(command(
                Constants.ExecutionRecordSource.AI, Constants.ExecutionResult.BLOCK, TASK_CREATED_AT));

        assertEquals(PlanExecutionRecordAppender.AppendResult.APPENDED, result);
        verify(planSnapshotLock).lock(PLAN_ID);
        ArgumentCaptor<TestPlanExecutionRecord> recordCaptor = ArgumentCaptor.forClass(TestPlanExecutionRecord.class);
        verify(recordMapper).insertAiRecord(recordCaptor.capture());
        assertEquals(Constants.ExecutionRecordSource.AI, recordCaptor.getValue().getSource());
        assertEquals(EXECUTION_ID, recordCaptor.getValue().getExecutionId());
        assertEquals(Constants.ExecutionResult.BLOCK, recordCaptor.getValue().getResult());
        assertNotNull(recordCaptor.getValue().getId());
        assertNotNull(recordCaptor.getValue().getCreatedAt());
        assertNotNull(recordCaptor.getValue().getUpdatedAt());
        ArgumentCaptor<TestPlanNodeSnapshot> nodeCaptor = ArgumentCaptor.forClass(TestPlanNodeSnapshot.class);
        verify(nodeSnapshotMapper).updateById(nodeCaptor.capture());
        assertEquals(Constants.ExecutionResult.BLOCK, nodeCaptor.getValue().getLastResult());
        assertEquals(USER_ID, nodeCaptor.getValue().getLastExecutorId());
        assertEquals(executedAt, nodeCaptor.getValue().getLastExecutedAt());
        assertNull(nodeCaptor.getValue().getPlanId());
    }

    @Test
    void append_duplicateExecution_skipsWithoutWrite() {
        when(recordMapper.existsByNodeAndExecution(PLAN_ID, NODE_ID, EXECUTION_ID)).thenReturn(true);

        PlanExecutionRecordAppender.AppendResult result = appender.append(command(
                Constants.ExecutionRecordSource.AI, Constants.ExecutionResult.PASS, TASK_CREATED_AT));

        assertEquals(PlanExecutionRecordAppender.AppendResult.SKIPPED_DUPLICATE, result);
        verify(recordMapper, never()).insertAiRecord(any(TestPlanExecutionRecord.class));
        verify(nodeSnapshotMapper, never()).updateById(any(TestPlanNodeSnapshot.class));
    }

    @Test
    void append_conflictDoNothing_skipsWithoutSnapshotUpdate() {
        when(recordMapper.insertAiRecord(any(TestPlanExecutionRecord.class))).thenReturn(0);

        PlanExecutionRecordAppender.AppendResult result = appender.append(command(
                Constants.ExecutionRecordSource.AI, Constants.ExecutionResult.PASS, TASK_CREATED_AT));

        assertEquals(PlanExecutionRecordAppender.AppendResult.SKIPPED_DUPLICATE, result);
        verify(recordMapper).insertAiRecord(any(TestPlanExecutionRecord.class));
        verify(recordMapper, never()).insert(any(TestPlanExecutionRecord.class));
        verify(nodeSnapshotMapper, never()).updateById(any(TestPlanNodeSnapshot.class));
    }

    @Test
    void append_newerManualRecord_skipsAiWriteback() {
        TestPlanExecutionRecord manual = record(Constants.ExecutionResult.FAIL, UUID.randomUUID(),
                TASK_CREATED_AT.plusSeconds(1));
        manual.setSource(Constants.ExecutionRecordSource.MANUAL);
        manual.setCreatedAt(TASK_CREATED_AT.plusSeconds(1));
        when(recordMapper.selectLatestValidByPlanIdAndNodeId(PLAN_ID, NODE_ID)).thenReturn(manual);

        PlanExecutionRecordAppender.AppendResult result = appender.append(command(
                Constants.ExecutionRecordSource.AI, Constants.ExecutionResult.PASS, TASK_CREATED_AT));

        assertEquals(PlanExecutionRecordAppender.AppendResult.SKIPPED_NEWER_MANUAL, result);
        verify(recordMapper, never()).insertAiRecord(any(TestPlanExecutionRecord.class));
        verify(nodeSnapshotMapper, never()).updateById(any(TestPlanNodeSnapshot.class));
    }

    @Test
    void append_olderManualRecord_allowsAiWriteback() {
        TestPlanExecutionRecord manual = record(Constants.ExecutionResult.FAIL, UUID.randomUUID(),
                TASK_CREATED_AT.minusSeconds(1));
        manual.setSource(Constants.ExecutionRecordSource.MANUAL);
        manual.setCreatedAt(TASK_CREATED_AT.minusSeconds(1));
        when(recordMapper.selectLatestValidByPlanIdAndNodeId(PLAN_ID, NODE_ID)).thenReturn(null, manual);

        PlanExecutionRecordAppender.AppendResult result = appender.append(command(
                Constants.ExecutionRecordSource.AI, Constants.ExecutionResult.PASS, TASK_CREATED_AT));

        assertEquals(PlanExecutionRecordAppender.AppendResult.APPENDED, result);
        verify(recordMapper).insertAiRecord(any(TestPlanExecutionRecord.class));
    }

    @Test
    void append_manualPath_doesNotCheckExecutionDuplicate() {
        PlanExecutionRecordAppender.Command command = new PlanExecutionRecordAppender.Command(
                PLAN_ID, NODE_ID, USER_ID, null, Constants.ExecutionRecordSource.MANUAL,
                Constants.ExecutionResult.PASS, null, null);

        assertEquals(PlanExecutionRecordAppender.AppendResult.APPENDED, appender.append(command));

        verify(recordMapper, never()).existsByNodeAndExecution(any(), any(), any());
        ArgumentCaptor<TestPlanExecutionRecord> captor = ArgumentCaptor.forClass(TestPlanExecutionRecord.class);
        verify(recordMapper).insert(captor.capture());
        verify(recordMapper, never()).insertAiRecord(any(TestPlanExecutionRecord.class));
        assertNull(captor.getValue().getExecutionId());
        assertEquals(Constants.ExecutionRecordSource.MANUAL, captor.getValue().getSource());
    }

    @Test
    void append_wrongPlanOwnership_skipsBeforeAnyWrite() {
        TestPlanNodeSnapshot foreign = validNode();
        foreign.setPlanId(UUID.randomUUID());
        when(nodeSnapshotMapper.selectByIdForUpdate(NODE_ID)).thenReturn(foreign);

        assertEquals(PlanExecutionRecordAppender.AppendResult.SKIPPED_INVALID_NODE,
                appender.append(command(Constants.ExecutionRecordSource.AI, Constants.ExecutionResult.PASS,
                        TASK_CREATED_AT)));
        verifyNoInteractions(recordMapper);
        verify(nodeSnapshotMapper, never()).updateById(any(TestPlanNodeSnapshot.class));
    }

    @Test
    void append_missingOrNonCaseNode_skips() {
        when(nodeSnapshotMapper.selectByIdForUpdate(NODE_ID)).thenReturn(null);
        assertEquals(PlanExecutionRecordAppender.AppendResult.SKIPPED_INVALID_NODE,
                appender.append(command(Constants.ExecutionRecordSource.AI, Constants.ExecutionResult.PASS,
                        TASK_CREATED_AT)));
        verifyNoInteractions(recordMapper);

        TestPlanNodeSnapshot moduleNode = validNode();
        moduleNode.setType(Constants.NodeType.NORMAL);
        when(nodeSnapshotMapper.selectByIdForUpdate(NODE_ID)).thenReturn(moduleNode);
        assertEquals(PlanExecutionRecordAppender.AppendResult.SKIPPED_INVALID_NODE,
                appender.append(command(Constants.ExecutionRecordSource.AI, Constants.ExecutionResult.PASS,
                        TASK_CREATED_AT)));
        verify(recordMapper, never()).insertAiRecord(any(TestPlanExecutionRecord.class));
    }

    private static TestPlanNodeSnapshot validNode() {
        TestPlanNodeSnapshot node = new TestPlanNodeSnapshot();
        node.setId(NODE_ID);
        node.setPlanId(PLAN_ID);
        node.setIsAssociated(true);
        node.setType(Constants.NodeType.CASE);
        return node;
    }

    private static TestPlanExecutionRecord record(String result, UUID executorId, LocalDateTime executedAt) {
        TestPlanExecutionRecord record = new TestPlanExecutionRecord();
        record.setPlanId(PLAN_ID);
        record.setSnapshotNodeId(NODE_ID);
        record.setExecutorId(executorId);
        record.setSource(Constants.ExecutionRecordSource.AI);
        record.setResult(result);
        record.setExecutedAt(executedAt);
        return record;
    }

    private static PlanExecutionRecordAppender.Command command(String source, String result,
                                                                LocalDateTime taskCreatedAt) {
        return new PlanExecutionRecordAppender.Command(PLAN_ID, NODE_ID, USER_ID, EXECUTION_ID,
                source, result, "[AI判定] 证据", taskCreatedAt);
    }
}
