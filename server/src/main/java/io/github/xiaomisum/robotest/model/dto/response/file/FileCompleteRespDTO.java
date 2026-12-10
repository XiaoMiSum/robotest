package io.github.xiaomisum.robotest.model.dto.response.file;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 确认上传完成响应（文件管理详设 4.4）：资源信息 + 预览/下载 presigned URL。
 */
@Data
public class FileCompleteRespDTO {

    private UUID id;

    private String fileName;

    private Long fileSize;

    private String contentType;

    private String status;

    /** 稳定内容引用（相对路径，正文与业务关联使用） */
    private String contentPath;

    private String previewUrl;

    private String downloadUrl;

    private Long expiresIn;

    private LocalDateTime createdAt;
}
