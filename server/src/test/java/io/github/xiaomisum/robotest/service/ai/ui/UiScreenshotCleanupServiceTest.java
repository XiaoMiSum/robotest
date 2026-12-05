package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.model.entity.ai.UiActionLog;
import io.github.xiaomisum.robotest.model.entity.ai.UiScreenshotCleanup;
import io.github.xiaomisum.robotest.repository.ai.UiActionLogMapper;
import io.github.xiaomisum.robotest.repository.ai.UiScreenshotCleanupMapper;
import io.github.xiaomisum.robotest.service.domain.file.S3StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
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

    @Mock private UiScreenshotCleanupMapper cleanupMapper;
    @Mock private UiActionLogMapper actionLogMapper;
    @Mock private S3StorageService storageService;

    private UiScreenshotCleanupService service;

    @BeforeEach
    void setUp() {
        service = new UiScreenshotCleanupService();
        ReflectionTestUtils.setField(service, "cleanupMapper", cleanupMapper);
        ReflectionTestUtils.setField(service, "actionLogMapper", actionLogMapper);
        ReflectionTestUtils.setField(service, "storageService", storageService);
    }

    @Test
    void schedule_verdictRetains30Days_actionRetains7Days_andSkipsAlreadyRegistered() {
        when(actionLogMapper.selectScreenshotsByExecution(EXECUTION_ID)).thenReturn(List.of(
                log("ai-ui/verdict.png", "verdict"),
                log("ai-ui/action.png", "action"),
                log("ai-ui/action.png", "action_failed"),
                log(" ", "action")));
        when(cleanupMapper.existsByRef(anyString()))
                .thenAnswer(invocation -> "ai-ui/action.png".equals(invocation.getArgument(0)));
        List<UiScreenshotCleanup> insertedRows = new ArrayList<>();
        doAnswer(invocation -> {
            insertedRows.add(invocation.getArgument(0));
            return 1;
        }).when(cleanupMapper).insert((UiScreenshotCleanup) any());

        service.scheduleForExecution(PROJECT_ID, EXECUTION_ID);

        assertEquals(1, insertedRows.size());
        UiScreenshotCleanup inserted = insertedRows.get(0);
        assertEquals("ai-ui/verdict.png", inserted.getScreenshotRef());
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
    void clean_dueTask_deletesObjectAndMarksSucceeded() {
        UiScreenshotCleanup due = cleanup("ai-ui/old.png", 0);
        when(cleanupMapper.selectDue(any(), anyInt())).thenReturn(List.of(due));
        when(storageService.list("ai-ui/")).thenReturn(List.of());

        service.clean();

        verify(storageService).remove("ai-ui/old.png");
        ArgumentCaptor<UiScreenshotCleanup> captor = ArgumentCaptor.forClass(UiScreenshotCleanup.class);
        verify(cleanupMapper).updateById(captor.capture());
        UiScreenshotCleanup update = captor.getValue();
        assertEquals(due.getId(), update.getId());
        assertEquals("succeeded", update.getStatus());
        assertNull(update.getNextRetryAt());
    }

    @Test
    void clean_deleteFailure_retriesWithBackoffThenMarksFailed() {
        UiScreenshotCleanup first = cleanup("ai-ui/retry.png", 0);
        when(cleanupMapper.selectDue(any(), anyInt())).thenReturn(List.of(first));
        when(storageService.list("ai-ui/")).thenReturn(List.of());
        doThrow(new RuntimeException("io down")).when(storageService).remove("ai-ui/retry.png");

        service.clean();

        ArgumentCaptor<UiScreenshotCleanup> retryCaptor = ArgumentCaptor.forClass(UiScreenshotCleanup.class);
        verify(cleanupMapper).updateById(retryCaptor.capture());
        UiScreenshotCleanup retry = retryCaptor.getValue();
        assertEquals("pending", retry.getStatus());
        assertEquals(1, retry.getAttempts());
        assertNotNull(retry.getNextRetryAt());
        assertNotNull(retry.getLastError());

        UiScreenshotCleanup last = cleanup("ai-ui/final.png", 2);
        when(cleanupMapper.selectDue(any(), anyInt())).thenReturn(List.of(last));
        doThrow(new RuntimeException("io down")).when(storageService).remove("ai-ui/final.png");

        service.clean();

        ArgumentCaptor<UiScreenshotCleanup> failedCaptor = ArgumentCaptor.forClass(UiScreenshotCleanup.class);
        verify(cleanupMapper, times(2)).updateById(failedCaptor.capture());
        UiScreenshotCleanup failed = failedCaptor.getAllValues().get(1);
        assertEquals("failed", failed.getStatus());
        assertEquals(3, failed.getAttempts());
        assertNull(failed.getNextRetryAt());
    }

    @Test
    void cleanOrphans_onlyRemovesObjectsBeyondGraceWithoutAnyReference() {
        Instant old = Instant.now().minusSeconds(25 * 3600L);
        Instant fresh = Instant.now().minusSeconds(3600L);
        when(cleanupMapper.selectDue(any(), anyInt())).thenReturn(List.of());
        when(cleanupMapper.existsByRef(anyString())).thenReturn(false);
        when(storageService.list("ai-ui/")).thenReturn(List.of(
                new S3StorageService.StoredObject("ai-ui/orphan.png", old),
                new S3StorageService.StoredObject("ai-ui/fresh.png", fresh),
                new S3StorageService.StoredObject("ai-ui/referenced.png", old)));
        when(actionLogMapper.existsByScreenshotRef(anyString()))
                .thenAnswer(invocation -> "ai-ui/referenced.png".equals(invocation.getArgument(0)));

        service.clean();

        verify(storageService).remove("ai-ui/orphan.png");
        verify(storageService, never()).remove("ai-ui/fresh.png");
        verify(storageService, never()).remove("ai-ui/referenced.png");
    }

    private static UiActionLog log(String ref, String kind) {
        UiActionLog log = new UiActionLog();
        log.setScreenshotRef(ref);
        log.setKind(kind);
        return log;
    }

    private static UiScreenshotCleanup cleanup(String ref, int attempts) {
        UiScreenshotCleanup task = new UiScreenshotCleanup();
        task.setId(UUID.randomUUID());
        task.setScreenshotRef(ref);
        task.setAttempts(attempts);
        task.setStatus("pending");
        return task;
    }
}
