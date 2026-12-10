package io.github.xiaomisum.robotest.model.dto.response.file;

import lombok.Data;

import java.util.UUID;

/**
 * 上传意向响应（文件管理详设 4.2）。
 */
@Data
public class FileUploadIntentRespDTO {

    private UUID fileId;

    private String fileName;

    private String status;

    private String uploadMode;

    /** 单文件直传 presigned PUT URL */
    private String uploadUrl;

    /** 分片上传 uploadId */
    private String uploadId;

    private Integer partSize;

    private Integer partCount;

    private Long expiresIn;
}
