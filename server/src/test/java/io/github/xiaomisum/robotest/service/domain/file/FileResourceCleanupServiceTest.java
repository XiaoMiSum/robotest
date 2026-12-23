package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.file.FileResource;
import io.github.xiaomisum.robotest.repository.file.FileResourceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 文件待上传超时回收（文件管理详设 5.3）：批量删除超时未确认行，容忍并发删除与其他失败。 */
@ExtendWith(MockitoExtension.class)
class FileResourceCleanupServiceTest {

    @Mock
    private FileResourceMapper fileResourceMapper;
    @Mock
    private FileResourceService fileResourceService;

    private FileResourceCleanupService service;

    @BeforeEach
    void setUp() {
        service = new FileResourceCleanupService();
        ReflectionTestUtils.setField(service, "fileResourceMapper", fileResourceMapper);
        ReflectionTestUtils.setField(service, "fileResourceService", fileResourceService);
        ReflectionTestUtils.setField(service, "pendingTtlHours", 24L);
    }

    private FileResource row() {
        FileResource row = new FileResource();
        row.setId(UUID.randomUUID());
        row.setObjectKey("objects/" + UUID.randomUUID() + ".png");
        row.setFileName("ai-ui-screenshot.png");
        row.setStatus("pending");
        return row;
    }

    @Test
    void reap_deletesEveryExpiredCandidate() {
        FileResource first = row();
        FileResource second = row();
        when(fileResourceMapper.listExpiredUnfinished(any(), anyInt())).thenReturn(List.of(first, second));

        int removed = service.reapExpired(LocalDateTime.now());

        assertEquals(2, removed);
        verify(fileResourceService).delete(first.getId());
        verify(fileResourceService).delete(second.getId());
    }

    @Test
    void reap_treatsConcurrentDeletionAsRemoved() {
        FileResource row = row();
        when(fileResourceMapper.listExpiredUnfinished(any(), anyInt())).thenReturn(List.of(row));
        doThrow(ServiceExceptionUtil.get(ErrorCodeConstants.FILE_NOT_FOUND))
                .when(fileResourceService).delete(row.getId());

        assertEquals(1, service.reapExpired(LocalDateTime.now()));
    }

    @Test
    void reap_countsOnlySucceededRowsOnOtherFailures() {
        FileResource ok = row();
        FileResource failing = row();
        when(fileResourceMapper.listExpiredUnfinished(any(), anyInt())).thenReturn(List.of(ok, failing));
        org.mockito.Mockito.doAnswer(invocation -> {
            if (failing.getId().equals(invocation.getArgument(0))) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_DELETE_FAILED);
            }
            return null;
        }).when(fileResourceService).delete(any());

        assertEquals(1, service.reapExpired(LocalDateTime.now()));
        verify(fileResourceService).delete(ok.getId());
    }

    @Test
    void cleanExpiredUploads_emptyBatch_doesNotDelete() {
        when(fileResourceMapper.listExpiredUnfinished(any(), anyInt())).thenReturn(List.of());

        service.cleanExpiredUploads();

        verify(fileResourceService, never()).delete(any());
    }
}
