package io.github.xiaomisum.robotest.model.dto.response.file;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 文件资源信息（上传响应与列表行共用，文件管理详设 4.2）。
 */
@Data
public class FileResourceRespDTO {

    private UUID id;

    private String fileName;

    private Long fileSize;

    private Long declaredSize;

    private String contentType;

    private String status;

    private String errorMsg;

    private UUID uploaderId;

    /** 列表查询回填（上传响应为 null） */
    private String uploaderName;

    private LocalDateTime createdAt;
}
