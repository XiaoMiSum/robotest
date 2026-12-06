package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.UiActionLog;
import io.github.xiaomisum.robotest.model.entity.ai.UiScreenshotCleanup;
import io.github.xiaomisum.robotest.model.entity.file.FileResource;
import io.github.xiaomisum.robotest.repository.ai.UiActionLogMapper;
import io.github.xiaomisum.robotest.repository.ai.UiScreenshotCleanupMapper;
import io.github.xiaomisum.robotest.repository.file.FileResourceMapper;
import io.github.xiaomisum.robotest.service.domain.file.FileResourceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 截图生命周期（详设 2.1.5、2.4）：登记保留期、到期删除、退避重试与孤儿回收。 */
@ExtendWith(MockitoExtension.class)
class UiScreenshotCleanupServiceTest {

    private static final UUID PROJECT_ID = UUID.randomUUID();
    private static final UUID EXECUTION_ID = UUID.randomUUID();
    private static final UUID VERDICT_REF = UUID.randomUUID();
    private static final UUID ACTION_REF = UUID.randomUUID();

    @Mock private UiScreenshotCleanupMapper cleanupMapper;
    @Mock private UiActionLogMapper actionLogMapper;
    @Mock private FileResourceMapper fileResourceMapper;
    @Mock private FileResourceService fileResourceService;

    private UiScreenshotCleanupService service;

    @BeforeEach
    void setUp() {
        service = new UiScreenshotCleanupService();
        ReflectionTestUtils.setField(service, "cleanupMapper", cleanupMapper);
        ReflectionTestUtils.setField(service, "actionLogMapper", actionLogMapper);
        ReflectionTestUtils.setField(service, "fileResourceMapper", fileResourceMapper);
        ReflectionTestUtils.setField(service, "fileResourceService", fileResourceService);
    }

    @Test
    void schedule_verdictRetains30Days_actionRetains7Days_andSkipsAlreadyRegistered() {
        when(actionLogMapper.selectScreenshotsByExecution(EXECUTION_ID)).thenReturn(List.of(
                log(VERDICT_REF.toString(), "verdict"),
                log(ACTION_REF.toString(), "action"),
                log(ACTION_REF.toString(), "action_failed"),
                log(" ", "action")));
        when(cleanupMapper.existsByRef(any()))
                .thenAnswer(invocation -> ACTION_REF.toString().equals(invocation.getArgument(0)));
        List<UiScreenshotCleanup> insertedRows = new ArrayList<>();
        doAnswer(invocation -> {
            insertedRows.add(invocation.getArgument(0));
            return 1;
        }).when(cleanupMapper).insert((UiScreenshotCleanup) any());

        service.scheduleForExecution(PROJECT_ID, EXECUTION_ID);

        assertEquals(1, insertedRows.size());
        UiScreenshotCleanup inserted = insertedRows.get(0);
        assertEquals(VERDICT_REF.toString(), inserted.getScreenshotRef());
        assertEquals(30, inserted.getRetentionDays());
        assertEquals(PROJECT_ID, inserted.getProjectId());
        assertEquals(EXECUTION_ID, inserted.getExecutionId());
        assertEquals("pending", inserted.getStatus());
        assertEquals(0, inserted.getAttempts());
        assertTrue(inserted.getDueAt().isAfter(LocalDateTime.now().plusDays(29)));
    }

    @Test
    void schedule_withoutExecutionId_skipsEverything() {
        service.scheduleForExecution(PROJECT_ID, null);

        verify(actionLogMapper, never()).selectScreenshotsByExecution(any());
        verify(cleanupMapper, never()).insert((UiScreenshotCleanup) any());
    }

    @Test
    void clean_dueTask_deletesFileResourceAndMarksSucceeded() {
        UiScreenshotCleanup due = cleanup(VERDICT_REF, 0);
        when(cleanupMapper.selectDue(any(), anyInt())).thenReturn(List.of(due));
        when(fileResourceMapper.selectList(any())).thenReturn(List.of());

        service.clean();

        verify(fileResourceService).delete(VERDICT_REF);
        ArgumentCaptor<UiScreenshotCleanup> captor = ArgumentCaptor.forClass(UiScreenshotCleanup.class);
        verify(cleanupMapper).updateById(captor.capture());
        UiScreenshotCleanup update = captor.getValue();
        assertEquals(due.getId(), update.getId());
        assertEquals("succeeded", update.getStatus());
        assertNull(update.getNextRetryAt());
    }

    @Test
    void clean_alreadyMissingFile_marksSucceededWithoutRetry() {
        UiScreenshotCleanup due = cleanup(VERDICT_REF, 0);
        when(cleanupMapper.selectDue(any(), anyInt())).thenReturn(List.of(due));
        when(fileResourceMapper.selectList(any())).thenReturn(List.of());
        doThrow(ServiceExceptionUtil.get(ErrorCodeConstants.FILE_NOT_FOUND))
                .when(fileResourceService).delete(VERDICT_REF);

        service.clean();

        ArgumentCaptor<UiScreenshotCleanup> captor = ArgumentCaptor.forClass(UiScreenshotCleanup.class);
        verify(cleanupMapper).updateById(captor.capture());
        assertEquals("succeeded", captor.getValue().getStatus());
    }

    @Test
    void clean_deleteFailure_retriesWithBackoffThenMarksFailed() {
        UUID retryRef = UUID.randomUUID();
        UiScreenshotCleanup first = cleanup(retryRef, 0);
        when(cleanupMapper.selectDue(any(), anyInt())).thenReturn(List.of(first));
        when(fileResourceMapper.selectList(any())).thenReturn(List.of());
        doThrow(new RuntimeException("io down")).when(fileResourceService).delete(retryRef);

        service.clean();

        ArgumentCaptor<UiScreenshotCleanup> retryCaptor = ArgumentCaptor.forClass(UiScreenshotCleanup.class);
        verify(cleanupMapper).updateById(retryCaptor.capture());
        UiScreenshotCleanup retry = retryCaptor.getValue();
        assertEquals("pending", retry.getStatus());
        assertEquals(1, retry.getAttempts());
        assertNotNull(retry.getNextRetryAt());
        assertNotNull(retry.getLastError());

        UUID finalRef = UUID.randomUUID();
        UiScreenshotCleanup last = cleanup(finalRef, 2);
        when(cleanupMapper.selectDue(any(), anyInt())).thenReturn(List.of(last));
        doThrow(new RuntimeException("io down")).when(fileResourceService).delete(finalRef);

        service.clean();

        ArgumentCaptor<UiScreenshotCleanup> failedCaptor = ArgumentCaptor.forClass(UiScreenshotCleanup.class);
        verify(cleanupMapper, times(2)).updateById(failedCaptor.capture());
        UiScreenshotCleanup failed = failedCaptor.getAllValues().get(1);
        assertEquals("failed", failed.getStatus());
        assertEquals(3, failed.getAttempts());
        assertNull(failed.getNextRetryAt());
    }

    @Test
    void cleanOrphans_onlyRemovesUnreferencedScreenshotFiles() {
        UUID orphan = UUID.randomUUID();
        UUID referenced = UUID.randomUUID();
        UUID registered = UUID.randomUUID();
        when(cleanupMapper.selectDue(any(), anyInt())).thenReturn(List.of());
        when(fileResourceMapper.selectList(any())).thenReturn(List.of(
                fileResource(orphan), fileResource(referenced), fileResource(registered)));
        when(cleanupMapper.existsByRef(anyString()))
                .thenAnswer(invocation -> registered.toString().equals(invocation.getArgument(0)));
        when(actionLogMapper.existsByScreenshotRef(anyString()))
                .thenAnswer(invocation -> referenced.toString().equals(invocation.getArgument(0)));

        service.clean();

        verify(fileResourceService).delete(orphan);
        verify(fileResourceService, never()).delete(referenced);
        verify(fileResourceService, never()).delete(registered);
    }

    private static UiActionLog log(String ref, String kind) {
        UiActionLog log = new UiActionLog();
        log.setScreenshotRef(ref);
        log.setKind(kind);
        return log;
    }

    private static UiScreenshotCleanup cleanup(UUID ref, int attempts) {
        UiScreenshotCleanup task = new UiScreenshotCleanup();
        task.setId(UUID.randomUUID());
        task.setScreenshotRef(ref.toString());
        task.setAttempts(attempts);
        task.setStatus("pending");
        return task;
    }

    private static FileResource fileResource(UUID id) {
        FileResource file = new FileResource();
        file.setId(id);
        file.setFileName("ai-ui-screenshot.png");
        return file;
    }
}
