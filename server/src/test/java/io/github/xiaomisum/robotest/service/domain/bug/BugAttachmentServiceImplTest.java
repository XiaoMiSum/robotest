package io.github.xiaomisum.robotest.service.domain.bug;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.convert.BugConvertMapper;
import io.github.xiaomisum.robotest.model.convert.BugConvertMapperImpl;
import io.github.xiaomisum.robotest.model.dto.request.file.FileUploadIntentReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.bug.BugAttachmentRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileAccessUrlRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileUploadIntentRespDTO;
import io.github.xiaomisum.robotest.model.entity.admin.SysUser;
import io.github.xiaomisum.robotest.model.entity.bug.Bug;
import io.github.xiaomisum.robotest.model.entity.bug.BugAttachment;
import io.github.xiaomisum.robotest.model.entity.bug.BugLog;
import io.github.xiaomisum.robotest.model.entity.file.FileResource;
import io.github.xiaomisum.robotest.repository.admin.SysUserMapper;
import io.github.xiaomisum.robotest.repository.bug.BugAttachmentMapper;
import io.github.xiaomisum.robotest.repository.bug.BugLogMapper;
import io.github.xiaomisum.robotest.repository.bug.BugMapper;
import io.github.xiaomisum.robotest.repository.file.FileResourceMapper;
import io.github.xiaomisum.robotest.service.domain.file.FileContent;
import io.github.xiaomisum.robotest.service.domain.file.FileResourceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import xyz.migoo.framework.common.exception.ServiceException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BugAttachmentServiceImplTest {

    @Mock
    private BugAttachmentMapper bugAttachmentMapper;
    @Mock
    private BugMapper bugMapper;
    @Mock
    private BugLogMapper bugLogMapper;
    @Mock
    private SysUserMapper userMapper;
    @Mock
    private ProjectAccessGuard projectAccessGuard;
    @Mock
    private FileResourceService fileResourceService;
    @Mock
    private FileResourceMapper fileResourceMapper;
    @Spy
    private BugConvertMapper bugConvertMapper = new BugConvertMapperImpl();

    @InjectMocks
    private BugAttachmentServiceImpl bugAttachmentService;

    private UUID bugId;
    private UUID userId;
    private UUID projectId;

    @BeforeEach
    void setUp() {
        bugId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        userId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        projectId = UUID.fromString("00000000-0000-0000-0000-000000000009");
    }

    private Bug openBug() {
        Bug bug = new Bug();
        bug.setId(bugId);
        bug.setProjectId(projectId);
        bug.setStatus(Constants.BugStatus.ACTIVE);
        return bug;
    }

    @Test
    void createUploadIntent_success() {
        when(bugMapper.selectById(bugId)).thenReturn(openBug());
        FileUploadIntentReqDTO req = new FileUploadIntentReqDTO();
        req.setFileName("a.png");
        req.setFileSize(100L);
        FileUploadIntentRespDTO resp = new FileUploadIntentRespDTO();
        resp.setFileId(UUID.randomUUID());
        when(fileResourceService.createUploadIntent(req, userId)).thenReturn(resp);
        assertEquals(resp, bugAttachmentService.createUploadIntent(projectId, bugId, userId, req));
    }

    @Test
    void bindAttachment_success() {
        when(bugMapper.selectById(bugId)).thenReturn(openBug());
        UUID fileId = UUID.randomUUID();
        FileResource fr = new FileResource();
        fr.setId(fileId);
        fr.setFileName("a.png");
        fr.setFileSize(10L);
        fr.setContentType("image/png");
        fr.setUploaderId(userId);
        fr.setStatus("ready");
        fr.setIsDeleted(false);
        when(fileResourceMapper.selectById(fileId)).thenReturn(fr);
        when(bugAttachmentMapper.insert(any(BugAttachment.class))).thenAnswer(inv -> {
            BugAttachment a = inv.getArgument(0);
            a.setId(UUID.randomUUID());
            return 1;
        });
        when(bugLogMapper.insert(any(BugLog.class))).thenReturn(1);
        BugAttachmentRespDTO dto = bugAttachmentService.bindAttachment(projectId, bugId, userId, fileId);
        assertNotNull(dto);
        verify(bugAttachmentMapper).insert(any(BugAttachment.class));
    }

    @Test
    void bindAttachment_fileNotReady() {
        when(bugMapper.selectById(bugId)).thenReturn(openBug());
        UUID fileId = UUID.randomUUID();
        FileResource fr = new FileResource();
        fr.setId(fileId);
        fr.setFileName("a.png");
        fr.setFileSize(10L);
        fr.setUploaderId(userId);
        fr.setStatus("pending");
        fr.setIsDeleted(false);
        when(fileResourceMapper.selectById(fileId)).thenReturn(fr);
        assertThrows(ServiceException.class,
                () -> bugAttachmentService.bindAttachment(projectId, bugId, userId, fileId));
    }

    @Test
    void getDownloadUrl_success() {
        BugAttachment attachment = new BugAttachment();
        attachment.setId(UUID.randomUUID());
        attachment.setBugId(bugId);
        attachment.setFileResourceId(UUID.randomUUID());
        when(bugAttachmentMapper.selectById(attachment.getId())).thenReturn(attachment);
        when(bugMapper.selectById(bugId)).thenReturn(openBug());
        FileAccessUrlRespDTO url = new FileAccessUrlRespDTO();
        url.setUrl("https://x");
        when(fileResourceService.downloadUrl(attachment.getFileResourceId())).thenReturn(url);
        assertEquals("https://x", bugAttachmentService.getDownloadUrl(projectId, attachment.getId(), userId).getUrl());
    }

    @Test
    void getDownloadUrl_migratesLegacyAttachment(@TempDir Path tempDir) throws IOException {
        ReflectionTestUtils.setField(bugAttachmentService, "uploadDir", tempDir.toString());
        Path local = tempDir.resolve("legacy/a.txt");
        Files.createDirectories(local.getParent());
        Files.writeString(local, "hi");

        BugAttachment attachment = new BugAttachment();
        attachment.setId(UUID.randomUUID());
        attachment.setBugId(bugId);
        attachment.setFileName("a.txt");
        attachment.setStoragePath("legacy/a.txt");
        attachment.setContentType("text/plain");
        attachment.setUploaderId(userId);
        when(bugAttachmentMapper.selectById(attachment.getId())).thenReturn(attachment);
        when(bugMapper.selectById(bugId)).thenReturn(openBug());
        FileResource stored = new FileResource();
        stored.setId(UUID.randomUUID());
        when(fileResourceService.store(eq("a.txt"), eq("text/plain"), eq(2L), any(), eq(userId)))
                .thenReturn(stored);
        FileAccessUrlRespDTO url = new FileAccessUrlRespDTO();
        url.setUrl("https://x");
        when(fileResourceService.downloadUrl(stored.getId())).thenReturn(url);

        assertEquals("https://x", bugAttachmentService.getDownloadUrl(projectId, attachment.getId(), userId).getUrl());
        assertEquals(stored.getId(), attachment.getFileResourceId());
        verify(bugAttachmentMapper).updateById(any(BugAttachment.class));
    }

    @Test
    void getDownloadUrl_legacyMissingLocal(@TempDir Path tempDir) {
        ReflectionTestUtils.setField(bugAttachmentService, "uploadDir", tempDir.toString());
        BugAttachment attachment = new BugAttachment();
        attachment.setId(UUID.randomUUID());
        attachment.setBugId(bugId);
        attachment.setFileName("a.txt");
        attachment.setStoragePath("legacy/gone.txt");
        when(bugAttachmentMapper.selectById(attachment.getId())).thenReturn(attachment);
        when(bugMapper.selectById(bugId)).thenReturn(openBug());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> bugAttachmentService.getDownloadUrl(projectId, attachment.getId(), userId));
        assertEquals(ErrorCodeConstants.BUG_ATTACHMENT_NOT_FOUND.code(), ex.getCode());
        verify(fileResourceService, never()).store(any(), any(), anyLong(), any(), any());
    }

    @Test
    void readBytes_fromFileResource() {
        BugAttachment attachment = new BugAttachment();
        attachment.setFileResourceId(UUID.randomUUID());
        when(fileResourceService.readBytes(attachment.getFileResourceId()))
                .thenReturn(new FileContent("hi".getBytes(StandardCharsets.UTF_8), "text/plain", "a.txt"));
        assertArrayEquals("hi".getBytes(StandardCharsets.UTF_8), bugAttachmentService.readBytes(attachment));
    }

    @Test
    void getAttachments_success() {
        when(bugMapper.selectById(bugId)).thenReturn(openBug());
        BugAttachment attachment = new BugAttachment();
        attachment.setId(UUID.randomUUID());
        attachment.setBugId(bugId);
        attachment.setFileName("log.txt");
        attachment.setFileSize(12L);
        attachment.setUploaderId(userId);
        when(bugAttachmentMapper.listByBugId(bugId)).thenReturn(List.of(attachment));
        SysUser uploader = new SysUser();
        uploader.setId(userId);
        uploader.setName("钱七");
        when(userMapper.selectById(userId)).thenReturn(uploader);
        List<BugAttachmentRespDTO> result = bugAttachmentService.getAttachments(projectId, bugId, userId);
        assertEquals(1, result.size());
        assertEquals("钱七", result.get(0).getUploaderName());
    }
}
