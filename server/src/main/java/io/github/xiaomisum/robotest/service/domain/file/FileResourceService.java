package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.model.dto.request.file.FileMultipartCompleteReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.file.FilePageReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.file.FileUploadIntentReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileAccessUrlRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileCompleteRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileResourceRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileUploadIntentRespDTO;
import io.github.xiaomisum.robotest.model.entity.file.FileResource;
import xyz.migoo.framework.common.pojo.PageResult;

import java.util.List;
import java.util.UUID;

/**
 * 文件资源服务（文件管理详设 4）：presigned 直连上传 + 确认 + 换签。
 */
public interface FileResourceService {

    FileUploadIntentRespDTO createUploadIntent(FileUploadIntentReqDTO req, UUID uploaderId);

    /** 批量签发分片上传地址（详设 4.3） */
    java.util.Map<String, Object> getPresignUploadPartUrls(UUID id, List<Integer> partNumbers, UUID requesterId);

    /** 确认上传完成（详设 4.4）：单文件忽略请求体，分片提交 ETag 列表；ready 幂等返回资源信息 */
    FileCompleteRespDTO complete(UUID id, FileMultipartCompleteReqDTO req, UUID requesterId);

    void abort(UUID id, UUID requesterId);

    PageResult<FileResourceRespDTO> page(FilePageReqDTO query);

    FileAccessUrlRespDTO previewUrl(UUID id);

    FileAccessUrlRespDTO downloadUrl(UUID id);

    void delete(UUID id);

    /**
     * 迁移/回填专用内部能力（文件管理详设 7.2）：直接写入对象存储并创建 ready 的 file_resource。
     * 不属于对外上传通道；仅供 {@code FileResourceBackfillRunner} 及按需迁移场景使用。
     */
    FileResource store(String fileName, String contentType, long size, java.util.function.Supplier<java.io.InputStream> streamSupplier, UUID uploaderId);

    /** 读取文件字节与元信息（用于旧业务如缺陷附件下载/助手读取等） */
    FileContent readBytes(UUID id);
}
