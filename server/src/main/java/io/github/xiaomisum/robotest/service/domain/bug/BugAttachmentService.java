package io.github.xiaomisum.robotest.service.domain.bug;

import io.github.xiaomisum.robotest.model.dto.request.file.FileUploadIntentReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.bug.BugAttachmentRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileAccessUrlRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileUploadIntentRespDTO;
import io.github.xiaomisum.robotest.model.entity.bug.BugAttachment;

import java.util.List;
import java.util.UUID;

public interface BugAttachmentService {

    /** 创建缺陷附件上传意向（presigned 直连，详设 4.9）。 */
    FileUploadIntentRespDTO createUploadIntent(UUID projectId, UUID bugId, UUID userId,
                                                FileUploadIntentReqDTO req);

    /** 绑定已上传完成的文件资源为缺陷附件。 */
    BugAttachmentRespDTO bindAttachment(UUID projectId, UUID bugId, UUID userId, UUID fileId);

    List<BugAttachmentRespDTO> getAttachments(UUID projectId, UUID bugId, UUID userId);

    /** 获取缺陷附件下载换签 URL（presigned）。 */
    FileAccessUrlRespDTO getDownloadUrl(UUID projectId, UUID attachmentId, UUID userId);

    /**
     * 读取附件字节（AI 截图入模等内部消费）：已回填读文件管理模块、未回填兼容本地历史文件。
     */
    byte[] readBytes(BugAttachment attachment);

    void deleteAttachment(UUID projectId, UUID attachmentId, UUID userId);
}
