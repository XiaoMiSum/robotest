package io.github.xiaomisum.robotest.service.domain.bug;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.AttachmentFileValidator;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.convert.BugConvertMapper;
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
import io.github.xiaomisum.robotest.service.domain.bug.BugStatus;
import io.github.xiaomisum.robotest.service.domain.file.FilePurpose;
import io.github.xiaomisum.robotest.service.domain.file.FileResourceService;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 缺陷附件服务：上传改为 presigned 直连 + 绑定（文件管理详设 4.9）。
 */
@Service
public class BugAttachmentServiceImpl implements BugAttachmentService {

    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;

    @Resource
    private BugAttachmentMapper bugAttachmentMapper;
    @Resource
    private BugMapper bugMapper;
    @Resource
    private BugLogMapper bugLogMapper;
    @Resource
    private SysUserMapper userMapper;
    @Resource
    private ProjectAccessGuard projectAccessGuard;
    @Resource
    private BugConvertMapper bugConvertMapper;
    @Resource
    private FileResourceService fileResourceService;
    @Resource
    private FileResourceMapper fileResourceMapper;

    @Value("${robotest.upload.dir:./uploads/bug}")
    private String uploadDir;

    @Override
    public FileUploadIntentRespDTO createUploadIntent(UUID projectId, UUID bugId, UUID userId,
                                                      FileUploadIntentReqDTO req) {
        Bug bug = validateBugOperable(projectId, bugId);
        projectAccessGuard.requireProjectMember(bug.getProjectId(), userId);
        if (req == null || req.getFileSize() == null || req.getFileSize() <= 0) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_STORE_FAILED);
        }
        if (req.getFileSize() > MAX_FILE_SIZE) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_SIZE_EXCEEDED);
        }
        String fileName = StringUtils.hasText(req.getFileName()) ? req.getFileName() : "unnamed";
        String ext = extractExtension(fileName);
        if (!AttachmentFileValidator.isAllowedExtension(ext)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_TYPE_NOT_ALLOWED);
        }
        // 用途由业务端点指定，不接受客户端声明（文件管理详设 4.9 / 5.2）
        req.setPurpose(FilePurpose.BUG_ATTACHMENT);
        return fileResourceService.createUploadIntent(req, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BugAttachmentRespDTO bindAttachment(UUID projectId, UUID bugId, UUID userId, UUID fileId) {
        Bug bug = validateBugOperable(projectId, bugId);
        projectAccessGuard.requireProjectMember(bug.getProjectId(), userId);
        if (fileId == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_STORE_FAILED);
        }
        FileResource file = fileResourceMapper.selectById(fileId);
        if (file == null || Boolean.TRUE.equals(file.getIsDeleted())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_NOT_FOUND);
        }
        if (!userId.equals(file.getUploaderId())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_STORE_FAILED);
        }
        if (!"ready".equals(file.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_NOT_READY);
        }
        String ext = extractExtension(file.getFileName());
        if (!AttachmentFileValidator.isAllowedExtension(ext)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_TYPE_NOT_ALLOWED);
        }
        if (file.getFileSize() != null && file.getFileSize() > MAX_FILE_SIZE) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_SIZE_EXCEEDED);
        }

        BugAttachment attachment = new BugAttachment();
        attachment.setBugId(bugId);
        attachment.setFileName(file.getFileName());
        attachment.setFileResourceId(file.getId());
        attachment.setFileSize(file.getFileSize() != null ? file.getFileSize() : 0L);
        attachment.setContentType(file.getContentType());
        attachment.setUploaderId(userId);
        bugAttachmentMapper.insert(attachment);

        writeBugLog(bugId, userId, Constants.BugOperation.ATTACHMENT_UPLOAD,
                String.format("上传附件「%s」", file.getFileName()));

        return toAttachmentRespDTO(attachment);
    }

    @Override
    public List<BugAttachmentRespDTO> getAttachments(UUID projectId, UUID bugId, UUID userId) {
        Bug bug = validateBugOperable(projectId, bugId);
        projectAccessGuard.requireProjectMember(bug.getProjectId(), userId);
        List<BugAttachment> attachments = bugAttachmentMapper.listByBugId(bugId);
        return attachments.stream().map(this::toAttachmentRespDTO).collect(Collectors.toList());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FileAccessUrlRespDTO getDownloadUrl(UUID projectId, UUID attachmentId, UUID userId) {
        BugAttachment attachment = bugAttachmentMapper.selectById(attachmentId);
        if (attachment == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_NOT_FOUND);
        }
        Bug bug = bugMapper.selectById(attachment.getBugId());
        if (bug == null || !bug.getProjectId().equals(projectId)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_NOT_FOUND);
        }
        projectAccessGuard.requireProjectMember(bug.getProjectId(), userId);
        UUID fileId = attachment.getFileResourceId();
        if (fileId == null) {
            fileId = migrateLegacyAttachment(attachment);
        }
        return fileResourceService.downloadUrl(fileId);
    }

    /** 历史附件按需迁移（文件管理详设 4.9 / 7.2）：本地 storage_path 迁入对象存储并回填 file_resource_id。 */
    private UUID migrateLegacyAttachment(BugAttachment attachment) {
        Path path = resolveLegacyPath(attachment.getStoragePath());
        if (path == null || !Files.isRegularFile(path)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_NOT_FOUND);
        }
        long size;
        try {
            size = Files.size(path);
        } catch (IOException e) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_NOT_FOUND);
        }
        FileResource stored = fileResourceService.store(attachment.getFileName(), attachment.getContentType(), size,
                () -> {
                    try {
                        return Files.newInputStream(path);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }, attachment.getUploaderId());
        BugAttachment patch = new BugAttachment();
        patch.setId(attachment.getId());
        patch.setFileResourceId(stored.getId());
        bugAttachmentMapper.updateById(patch);
        attachment.setFileResourceId(stored.getId());
        return stored.getId();
    }

    /** 本地存量路径解析：限定在上传根目录内，避免 storage_path 越界。 */
    private Path resolveLegacyPath(String storagePath) {
        if (!StringUtils.hasText(storagePath)) {
            return null;
        }
        Path base = Paths.get(uploadDir).toAbsolutePath().normalize();
        Path path = base.resolve(storagePath).normalize();
        return path.startsWith(base) ? path : null;
    }

    @Override
    public byte[] readBytes(BugAttachment attachment) {
        if (attachment.getFileResourceId() != null) {
            return fileResourceService.readBytes(attachment.getFileResourceId()).content();
        }
        Path path = resolveLegacyPath(attachment.getStoragePath());
        if (path == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_NOT_FOUND);
        }
        try {
            return Files.readAllBytes(path);
        } catch (IOException e) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_NOT_FOUND);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteAttachment(UUID projectId, UUID attachmentId, UUID userId) {
        BugAttachment attachment = bugAttachmentMapper.selectById(attachmentId);
        if (attachment == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_ATTACHMENT_NOT_FOUND);
        }
        Bug bug = validateBugOperable(projectId, attachment.getBugId());
        projectAccessGuard.requireProjectMember(bug.getProjectId(), userId);
        bugAttachmentMapper.deleteById(attachmentId);
        writeBugLog(attachment.getBugId(), userId, Constants.BugOperation.ATTACHMENT_DELETE,
                String.format("删除附件「%s」", attachment.getFileName()));
    }

    private Bug validateBugOperable(UUID projectId, UUID bugId) {
        Bug bug = bugMapper.selectById(bugId);
        if (bug == null || !bug.getProjectId().equals(projectId)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_NOT_FOUND);
        }
        if (BugStatus.CLOSED.getCode().equals(bug.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.BUG_CLOSED_ATTACHMENT_FORBIDDEN);
        }
        return bug;
    }

    private String extractExtension(String fileName) {
        if (!StringUtils.hasText(fileName)) {
            return "";
        }
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex < 0 || fileName.length() - dotIndex > 20) {
            return "";
        }
        return fileName.substring(dotIndex);
    }

    private BugAttachmentRespDTO toAttachmentRespDTO(BugAttachment attachment) {
        BugAttachmentRespDTO dto = bugConvertMapper.toAttachmentRespDTO(attachment);
        if (attachment.getUploaderId() != null) {
            SysUser uploader = userMapper.selectById(attachment.getUploaderId());
            if (uploader != null) {
                dto.setUploaderName(uploader.getName());
            }
        }
        return dto;
    }

    private void writeBugLog(UUID bugId, UUID userId, String operationType, String content) {
        BugLog log = new BugLog();
        log.setBugId(bugId);
        log.setOperatorId(userId);
        log.setOperationType(operationType);
        log.setContent(content);
        bugLogMapper.insert(log);
    }
}
