package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.dto.request.file.FilePageReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.file.FileUploadIntentReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileAccessUrlRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileResourceRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileUploadIntentRespDTO;
import io.github.xiaomisum.robotest.model.entity.admin.SysUser;
import io.github.xiaomisum.robotest.model.entity.file.FileResource;
import io.github.xiaomisum.robotest.repository.admin.SysUserMapper;
import io.github.xiaomisum.robotest.repository.file.FileResourceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.common.pojo.PageResult;
import xyz.migoo.framework.common.pojo.PageParam;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 文件资源服务单测（presigned 直传口径，部分旧用例已调整）。
 */
@ExtendWith(MockitoExtension.class)
class FileResourceServiceImplTest {

    @Mock
    private FileResourceMapper fileResourceMapper;
    @Mock
    private S3StorageService storageService;
    @Mock
    private SysUserMapper userMapper;

    @InjectMocks
    private FileResourceServiceImpl service;

    private UUID uploaderId;

    @BeforeEach
    void setUp() {
        uploaderId = UUID.fromString("00000000-0000-0000-0000-000000000002");
    }

    private FileResource row(UUID id, String name, String status) {
        FileResource row = new FileResource();
        row.setId(id);
        row.setObjectKey("objects/" + id + ".txt");
        row.setFileName(name);
        row.setContentType("text/plain");
        row.setFileSize(10L);
        row.setDeclaredSize(10L);
        row.setStatus(status);
        row.setUploaderId(uploaderId);
        return row;
    }

    @Test
    void createUploadIntent_success() {
        UUID rowId = UUID.fromString("00000000-0000-0000-0000-000000000041");
        when(storageService.getPresignTtlSeconds()).thenReturn(900);
        when(storageService.presignPut(anyString(), anyString())).thenReturn("http://s3/put");
        doAnswer(inv -> {
            ((FileResource) inv.getArgument(0)).setId(rowId);
            return 1;
        }).when(fileResourceMapper).insert(any(FileResource.class));

        FileUploadIntentReqDTO req = new FileUploadIntentReqDTO();
        req.setFileName("a.txt");
        req.setContentType("text/plain");
        req.setFileSize(5L);
        req.setPurpose("generic");

        FileUploadIntentRespDTO resp = service.createUploadIntent(req, uploaderId);
        assertEquals(rowId, resp.getFileId());
        assertEquals("single", resp.getUploadMode());
        assertEquals("pending", resp.getStatus());
        assertEquals("http://s3/put", resp.getUploadUrl());
    }

    @Test
    void createUploadIntent_purposeLimitExceeded() {
        FileUploadIntentReqDTO req = new FileUploadIntentReqDTO();
        req.setFileName("a.png");
        req.setFileSize(11L * 1024 * 1024);
        req.setPurpose("markdown-image");

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.createUploadIntent(req, uploaderId));
        assertEquals(ErrorCodeConstants.FILE_SIZE_EXCEEDED.code(), ex.getCode());
        verify(fileResourceMapper, never()).insert(any(FileResource.class));
    }

    @Test
    void createUploadIntent_purposeTypeRejected() {
        FileUploadIntentReqDTO req = new FileUploadIntentReqDTO();
        req.setFileName("a.pdf");
        req.setFileSize(1024L);
        req.setPurpose("markdown-image");

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.createUploadIntent(req, uploaderId));
        assertEquals(ErrorCodeConstants.FILE_TYPE_NOT_ALLOWED.code(), ex.getCode());
    }



    @Test
    void previewUrl_notReady_rejected() {
        UUID rowId = UUID.fromString("00000000-0000-0000-0000-000000000041");
        when(fileResourceMapper.selectById(rowId)).thenReturn(row(rowId, "a.txt", "pending"));
        ServiceException ex = assertThrows(ServiceException.class, () -> service.previewUrl(rowId));
        assertEquals(ErrorCodeConstants.FILE_NOT_READY.code(), ex.getCode());
    }

    @Test
    void readBytes_notFound() {
        UUID rowId = UUID.fromString("00000000-0000-0000-0000-000000000041");
        when(fileResourceMapper.selectById(rowId)).thenReturn(null);
        ServiceException ex = assertThrows(ServiceException.class, () -> service.readBytes(rowId));
        assertEquals(ErrorCodeConstants.FILE_NOT_FOUND.code(), ex.getCode());
    }

    @Test
    void delete_notFound() {
        UUID rowId = UUID.fromString("00000000-0000-0000-0000-000000000041");
        when(fileResourceMapper.selectById(rowId)).thenReturn(null);
        ServiceException ex = assertThrows(ServiceException.class, () -> service.delete(rowId));
        assertEquals(ErrorCodeConstants.FILE_NOT_FOUND.code(), ex.getCode());
    }
}
