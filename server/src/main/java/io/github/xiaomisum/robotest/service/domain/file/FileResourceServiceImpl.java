package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.AttachmentFileValidator;
import io.github.xiaomisum.robotest.model.dto.request.file.FileMultipartCompleteReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.file.FilePageReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.file.FileUploadIntentReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileAccessUrlRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileCompleteRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileResourceRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileUploadIntentRespDTO;
import io.github.xiaomisum.robotest.model.entity.admin.SysUser;
import io.github.xiaomisum.robotest.model.entity.file.FileResource;
import io.github.xiaomisum.robotest.repository.admin.SysUserMapper;
import io.github.xiaomisum.robotest.repository.file.FileResourceMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;
import xyz.migoo.framework.common.pojo.PageResult;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;
import xyz.migoo.framework.mybatis.core.LambdaUpdateWrapperX;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 文件资源服务实现（文件管理详设 4）：presigned 直连上传 + 确认 + 换签。
 */
@Service
public class FileResourceServiceImpl implements FileResourceService {

    private static final long MB = 1024L * 1024;
    /** 模块级上限（详设 3.1 max-file-size-bytes 默认 2GB） */
    private static final long MAX_FILE_SIZE = 2L * 1024 * MB;
    /** 超过阈值自动走分片（详设 3.3 multipart-threshold-bytes 默认 20MB） */
    private static final long MULTIPART_THRESHOLD = 20L * MB;
    private static final int PART_SIZE = 8 * 1024 * 1024;
    private static final int MAX_PART_COUNT = 10_000;
    private static final int MAX_PART_URLS_PER_REQUEST = 100;
    private static final int HEAD_BYTES = 512;

    private static final Set<String> IMAGE_EXTENSIONS =
            Set.of(".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp");
    private static final Set<String> REQUIREMENT_IMPORT_EXTENSIONS =
            Set.of(".md", ".docx", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp");

    /** 用途上限（详设 5.2） */
    private static final Map<String, Long> PURPOSE_LIMITS = Map.of(
            FilePurpose.GENERIC, MAX_FILE_SIZE,
            FilePurpose.MARKDOWN_IMAGE, 10L * MB,
            FilePurpose.BUG_ATTACHMENT, 10L * MB,
            FilePurpose.REQUIREMENT_IMPORT, 20L * MB,
            FilePurpose.RUNNER_SCREENSHOT, 1L * MB);

    /** 服务端按扩展名归一化安全 Content-Type，不直接信任客户端声明（详设 5.2） */
    private static final Map<String, String> CONTENT_TYPES = Map.ofEntries(
            Map.entry(".png", "image/png"),
            Map.entry(".jpg", "image/jpeg"),
            Map.entry(".jpeg", "image/jpeg"),
            Map.entry(".gif", "image/gif"),
            Map.entry(".webp", "image/webp"),
            Map.entry(".bmp", "image/bmp"),
            Map.entry(".pdf", "application/pdf"),
            Map.entry(".doc", "application/msword"),
            Map.entry(".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry(".xls", "application/vnd.ms-excel"),
            Map.entry(".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry(".ppt", "application/vnd.ms-powerpoint"),
            Map.entry(".pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            Map.entry(".txt", "text/plain"),
            Map.entry(".log", "text/plain"),
            Map.entry(".csv", "text/csv"),
            Map.entry(".md", "text/markdown"),
            Map.entry(".json", "application/json"),
            Map.entry(".xml", "application/xml"),
            Map.entry(".zip", "application/zip"),
            Map.entry(".gz", "application/gzip"),
            Map.entry(".7z", "application/x-7z-compressed"),
            Map.entry(".rar", "application/vnd.rar"));

    @Resource
    private FileResourceMapper fileResourceMapper;
    @Resource
    private S3StorageService storageService;
    @Resource
    private SysUserMapper userMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FileUploadIntentRespDTO createUploadIntent(FileUploadIntentReqDTO req, UUID uploaderId) {
        if (req == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_STATUS_NOT_ALLOWED);
        }
        long declaredSize = req.getFileSize() == null ? 0L : req.getFileSize();
        if (declaredSize <= 0) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_EMPTY);
        }
        String purpose = normalizePurpose(req.getPurpose());
        if (declaredSize > PURPOSE_LIMITS.get(purpose)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_SIZE_EXCEEDED);
        }
        String fileName = StringUtils.hasText(req.getFileName()) ? req.getFileName() : "unnamed";
        String ext = extractExtension(fileName);
        if (!allowedByPurpose(purpose, ext)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_TYPE_NOT_ALLOWED);
        }
        String contentType = contentTypeFor(ext);
        String objectKey = "objects/" + UUID.randomUUID() + ext;
        String mode = declaredSize > MULTIPART_THRESHOLD ? "multipart" : "single";
        int partCount = (int) ((declaredSize + PART_SIZE - 1) / PART_SIZE);
        if (partCount > MAX_PART_COUNT) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_SIZE_EXCEEDED);
        }

        FileResource row = new FileResource();
        row.setObjectKey(objectKey);
        row.setFileName(fileName);
        row.setContentType(contentType);
        row.setFileSize(null);
        row.setDeclaredSize(declaredSize);
        row.setStatus("pending");
        row.setUploaderId(uploaderId);
        fileResourceMapper.insert(row);

        FileUploadIntentRespDTO resp = new FileUploadIntentRespDTO();
        resp.setFileId(row.getId());
        resp.setFileName(fileName);
        resp.setUploadMode(mode);
        resp.setExpiresIn((long) storageService.getPresignTtlSeconds());
        try {
            if ("multipart".equals(mode)) {
                String uploadId = storageService.createMultipartUpload(objectKey, contentType);
                FileResource patch = new FileResource();
                patch.setId(row.getId());
                patch.setStatus("uploading");
                patch.setUploadId(uploadId);
                patch.setPartSize(PART_SIZE);
                patch.setPartCount(partCount);
                fileResourceMapper.updateById(patch);
                resp.setStatus("uploading");
                resp.setUploadId(uploadId);
                resp.setPartSize(PART_SIZE);
                resp.setPartCount(partCount);
            } else {
                resp.setStatus("pending");
                resp.setUploadUrl(storageService.presignPut(objectKey, contentType));
            }
        } catch (RuntimeException e) {
            // 意向创建失败不留下不可用行（详设 4.2）
            fileResourceMapper.deleteById(row.getId());
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_UPLOAD_FAILED);
        }
        return resp;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FileCompleteRespDTO complete(UUID id, FileMultipartCompleteReqDTO req, UUID requesterId) {
        FileResource row = require(id);
        verifyOwner(row, requesterId);
        if ("ready".equals(row.getStatus())) {
            return buildCompleteResp(row);
        }
        if ("pending".equals(row.getStatus())) {
            if (req != null && req.getParts() != null && !req.getParts().isEmpty()) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_STATUS_NOT_ALLOWED);
            }
            confirmSingle(row);
        } else if ("uploading".equals(row.getStatus())) {
            confirmMultipart(row, req);
        } else {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_STATUS_NOT_ALLOWED);
        }
        return buildCompleteResp(row);
    }

    @Override
    public Map<String, Object> getPresignUploadPartUrls(UUID id, List<Integer> partNumbers, UUID requesterId) {
        FileResource row = require(id);
        verifyOwner(row, requesterId);
        if (!"uploading".equals(row.getStatus()) || !StringUtils.hasText(row.getUploadId())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_STATUS_NOT_ALLOWED);
        }
        if (partNumbers == null || partNumbers.isEmpty()
                || partNumbers.size() > MAX_PART_URLS_PER_REQUEST) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_MULTIPART_INVALID);
        }
        int maxPart = row.getPartCount() != null ? row.getPartCount() : 0;
        List<Map<String, Object>> parts = new ArrayList<>();
        for (Integer pn : partNumbers) {
            if (pn == null || pn < 1 || (maxPart > 0 && pn > maxPart)) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_MULTIPART_INVALID);
            }
            String url = storageService.presignUploadPart(row.getObjectKey(), row.getUploadId(), pn);
            parts.add(Map.of("partNumber", pn, "url", url));
        }
        return Map.of("parts", parts, "expiresIn", (long) storageService.getPresignTtlSeconds());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void abort(UUID id, UUID requesterId) {
        FileResource row = require(id);
        verifyOwner(row, requesterId);
        if (!"pending".equals(row.getStatus()) && !"uploading".equals(row.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_STATUS_NOT_ALLOWED);
        }
        try {
            if (StringUtils.hasText(row.getUploadId())) {
                storageService.abortMultipartUpload(row.getObjectKey(), row.getUploadId());
            }
            storageService.remove(row.getObjectKey());
        } catch (Exception e) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_UPLOAD_ABORT_FAILED);
        }
        // 客户端取消：对象与行一并清理（详设 4.5）
        fileResourceMapper.deleteById(id);
    }

    @Override
    public PageResult<FileResourceRespDTO> page(FilePageReqDTO query) {
        LambdaQueryWrapperX<FileResource> wrapper = new LambdaQueryWrapperX<FileResource>()
                .likeIfPresent(FileResource::getFileName, query.getFileName())
                .eqIfPresent(FileResource::getStatus, query.getStatus())
                .orderByDesc(FileResource::getCreatedAt);
        PageResult<FileResource> page = fileResourceMapper.selectPage(query, wrapper);

        List<FileResource> rows = page.getList();
        Set<UUID> uploaderIds = rows.stream()
                .map(FileResource::getUploaderId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, String> names = uploaderIds.isEmpty() ? Map.of()
                : userMapper.selectBatchIds(uploaderIds).stream()
                .collect(Collectors.toMap(SysUser::getId, SysUser::getName, (a, b) -> a));
        List<FileResourceRespDTO> list = rows.stream()
                .map(row -> toRespDTO(row, names.get(row.getUploaderId())))
                .toList();
        return new PageResult<>(list, page.getTotal());
    }

    @Override
    public FileAccessUrlRespDTO previewUrl(UUID id) {
        FileResource row = require(id);
        requireReady(row);
        FileAccessUrlRespDTO dto = new FileAccessUrlRespDTO();
        dto.setUrl(storageService.presignGet(row.getObjectKey(), row.getFileName(), true, resolvedContentType(row)));
        dto.setExpiresIn(storageService.getPresignTtlSeconds());
        return dto;
    }

    @Override
    public FileAccessUrlRespDTO downloadUrl(UUID id) {
        FileResource row = require(id);
        requireReady(row);
        FileAccessUrlRespDTO dto = new FileAccessUrlRespDTO();
        dto.setUrl(storageService.presignGet(row.getObjectKey(), row.getFileName(), false, resolvedContentType(row)));
        dto.setExpiresIn(storageService.getPresignTtlSeconds());
        return dto;
    }

    @Override
    public FileContent readBytes(UUID id) {
        FileResource row = require(id);
        try (InputStream in = storageService.get(row.getObjectKey())) {
            return new FileContent(in.readAllBytes(), resolvedContentType(row), row.getFileName());
        } catch (IOException e) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_DOWNLOAD_FAILED);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(UUID id) {
        FileResource row = require(id);
        try {
            if (StringUtils.hasText(row.getUploadId())) {
                storageService.abortMultipartUpload(row.getObjectKey(), row.getUploadId());
            }
            storageService.remove(row.getObjectKey());
        } catch (Exception e) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_DELETE_FAILED);
        }
        fileResourceMapper.deleteById(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FileResource store(String fileName, String contentType, long size,
                              Supplier<InputStream> streamSupplier, UUID uploaderId) {
        if (size <= 0) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_EMPTY);
        }
        if (size > MAX_FILE_SIZE) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_SIZE_EXCEEDED);
        }
        String ext = extractExtension(fileName);
        String objectKey = "objects/" + UUID.randomUUID() + ext;
        String safeContentType = StringUtils.hasText(contentType) ? contentType : contentTypeFor(ext);
        try (InputStream raw = streamSupplier.get()) {
            byte[] head = raw.readNBytes(HEAD_BYTES);
            AttachmentFileValidator.validate(ext, head,
                    ErrorCodeConstants.FILE_TYPE_NOT_ALLOWED, ErrorCodeConstants.FILE_TYPE_NOT_ALLOWED);
            storageService.put(objectKey,
                    new SequenceInputStream(new ByteArrayInputStream(head), raw), size, safeContentType);
        } catch (IOException | UncheckedIOException e) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_UPLOAD_FAILED);
        }
        FileResource row = new FileResource();
        row.setObjectKey(objectKey);
        row.setFileName(fileName);
        row.setContentType(safeContentType);
        row.setFileSize(size);
        row.setDeclaredSize(size);
        row.setStatus("ready");
        row.setUploaderId(uploaderId);
        fileResourceMapper.insert(row);
        return row;
    }

    // ---------- 确认上传 ----------

    private void confirmSingle(FileResource row) {
        try {
            long actual = storageService.statObjectSize(row.getObjectKey());
            validateActualSize(row, actual);
            validateHead(row);
            markReady(row, actual);
        } catch (RuntimeException e) {
            cleanupFailed(row, e);
            throw e instanceof ServiceException se ? se
                    : ServiceExceptionUtil.get(ErrorCodeConstants.FILE_UPLOAD_FAILED);
        }
    }

    private void confirmMultipart(FileResource row, FileMultipartCompleteReqDTO req) {
        if (req == null || req.getParts() == null || req.getParts().isEmpty()
                || !StringUtils.hasText(row.getUploadId())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_MULTIPART_INVALID);
        }
        List<S3StorageService.CompletedPartInfo> parts = new ArrayList<>();
        for (FileMultipartCompleteReqDTO.Part part : req.getParts()) {
            if (part == null || part.getPartNumber() < 1 || !StringUtils.hasText(part.getEtag())) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_MULTIPART_INVALID);
            }
            parts.add(new S3StorageService.CompletedPartInfo(part.getPartNumber(), part.getEtag()));
        }
        try {
            storageService.completeMultipartUpload(row.getObjectKey(), row.getUploadId(), parts);
            long actual = storageService.statObjectSize(row.getObjectKey());
            validateActualSize(row, actual);
            validateHead(row);
            markReady(row, actual);
        } catch (RuntimeException e) {
            cleanupFailed(row, e);
            throw e instanceof ServiceException se ? se
                    : ServiceExceptionUtil.get(ErrorCodeConstants.FILE_UPLOAD_FAILED);
        }
    }

    private void validateActualSize(FileResource row, long actual) {
        if (actual <= 0) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_EMPTY);
        }
        if (actual > MAX_FILE_SIZE) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_SIZE_EXCEEDED);
        }
        if (row.getDeclaredSize() != null && actual != row.getDeclaredSize()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_SIZE_EXCEEDED);
        }
    }

    private void validateHead(FileResource row) {
        byte[] head = readHead(row.getObjectKey());
        String ext = extractExtension(row.getFileName());
        AttachmentFileValidator.validate(ext, head,
                ErrorCodeConstants.FILE_TYPE_NOT_ALLOWED, ErrorCodeConstants.FILE_TYPE_NOT_ALLOWED);
    }

    private void markReady(FileResource row, long actual) {
        String contentType = contentTypeFor(extractExtension(row.getFileName()));
        fileResourceMapper.update(null, new LambdaUpdateWrapperX<FileResource>()
                .eq(FileResource::getId, row.getId())
                .set(FileResource::getFileSize, actual)
                .set(FileResource::getContentType, contentType)
                .set(FileResource::getStatus, "ready")
                .set(FileResource::getUploadId, null)
                .set(FileResource::getPartSize, null)
                .set(FileResource::getPartCount, null)
                .set(FileResource::getErrorMsg, null));
        row.setFileSize(actual);
        row.setContentType(contentType);
        row.setStatus("ready");
        row.setUploadId(null);
        row.setPartSize(null);
        row.setPartCount(null);
        row.setErrorMsg(null);
    }

    private void cleanupFailed(FileResource row, RuntimeException cause) {
        try {
            if (StringUtils.hasText(row.getUploadId())) {
                storageService.abortMultipartUpload(row.getObjectKey(), row.getUploadId());
            }
        } catch (Exception ignored) {
        }
        try {
            storageService.remove(row.getObjectKey());
        } catch (Exception ignored) {
        }
        String msg = cause.getMessage();
        fileResourceMapper.update(null, new LambdaUpdateWrapperX<FileResource>()
                .eq(FileResource::getId, row.getId())
                .set(FileResource::getStatus, "failed")
                .set(FileResource::getErrorMsg, StringUtils.hasText(msg)
                        ? msg.substring(0, Math.min(500, msg.length())) : "确认失败")
                .set(FileResource::getUploadId, null));
    }

    private byte[] readHead(String objectKey) {
        try (InputStream in = storageService.get(objectKey)) {
            return in.readNBytes(HEAD_BYTES);
        } catch (IOException e) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_UPLOAD_FAILED);
        }
    }

    // ---------- 装配与工具 ----------

    private FileCompleteRespDTO buildCompleteResp(FileResource row) {
        FileCompleteRespDTO dto = new FileCompleteRespDTO();
        dto.setId(row.getId());
        dto.setFileName(row.getFileName());
        dto.setFileSize(row.getFileSize());
        dto.setContentType(resolvedContentType(row));
        dto.setStatus(row.getStatus());
        dto.setContentPath("/api/files/" + row.getId() + "/content");
        dto.setPreviewUrl(storageService.presignGet(row.getObjectKey(), row.getFileName(), true,
                resolvedContentType(row)));
        dto.setDownloadUrl(storageService.presignGet(row.getObjectKey(), row.getFileName(), false,
                resolvedContentType(row)));
        dto.setExpiresIn((long) storageService.getPresignTtlSeconds());
        dto.setCreatedAt(row.getCreatedAt());
        return dto;
    }

    private FileResource require(UUID id) {
        FileResource row = fileResourceMapper.selectById(id);
        if (row == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_NOT_FOUND);
        }
        return row;
    }

    private void verifyOwner(FileResource row, UUID requesterId) {
        if (requesterId != null && row.getUploaderId() != null && !row.getUploaderId().equals(requesterId)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_NOT_FOUND);
        }
    }

    private void requireReady(FileResource row) {
        if (!"ready".equals(row.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_NOT_READY);
        }
    }

    private static String normalizePurpose(String purpose) {
        String normalized = StringUtils.hasText(purpose) ? purpose.trim().toLowerCase() : FilePurpose.GENERIC;
        if (!PURPOSE_LIMITS.containsKey(normalized)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_STATUS_NOT_ALLOWED);
        }
        return normalized;
    }

    private static boolean allowedByPurpose(String purpose, String ext) {
        return switch (purpose) {
            case FilePurpose.GENERIC, FilePurpose.BUG_ATTACHMENT -> AttachmentFileValidator.isAllowedExtension(ext);
            case FilePurpose.MARKDOWN_IMAGE -> IMAGE_EXTENSIONS.contains(ext);
            case FilePurpose.REQUIREMENT_IMPORT -> REQUIREMENT_IMPORT_EXTENSIONS.contains(ext);
            case FilePurpose.RUNNER_SCREENSHOT -> ".png".equals(ext);
            default -> false;
        };
    }

    private static String extractExtension(String fileName) {
        if (!StringUtils.hasText(fileName)) {
            return "";
        }
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex < 0 || fileName.length() - dotIndex > 20) {
            return "";
        }
        return fileName.substring(dotIndex).toLowerCase();
    }

    private static String contentTypeFor(String ext) {
        return CONTENT_TYPES.getOrDefault(ext, "application/octet-stream");
    }

    private static String resolvedContentType(FileResource row) {
        return StringUtils.hasText(row.getContentType())
                ? row.getContentType() : contentTypeFor(extractExtension(row.getFileName()));
    }

    private FileResourceRespDTO toRespDTO(FileResource row, String uploaderName) {
        FileResourceRespDTO dto = new FileResourceRespDTO();
        dto.setId(row.getId());
        dto.setFileName(row.getFileName());
        dto.setFileSize("ready".equals(row.getStatus()) && row.getFileSize() != null
                ? row.getFileSize() : row.getDeclaredSize());
        dto.setDeclaredSize(row.getDeclaredSize());
        dto.setContentType(row.getContentType());
        dto.setStatus(row.getStatus());
        dto.setErrorMsg(row.getErrorMsg());
        dto.setUploaderId(row.getUploaderId());
        dto.setUploaderName(uploaderName);
        dto.setCreatedAt(row.getCreatedAt());
        return dto;
    }
}
