package io.github.xiaomisum.robotest.model.dto.request.file;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 保存对象存储配置（PUT /api/admin/storage-config，文件管理详设 3.1）。
 * <p>部分更新（C11）：未提供字段保持原值；Secret Key 只写不回显，缺省或空串表示保持已存密文。</p>
 */
@Data
public class StorageConfigUpdateReqDTO {

    private String endpoint;

    /** 传空串表示清空（回退 endpoint），null 表示保持原值 */
    private String publicEndpoint;

    private String accessKey;

    @Schema(description = "Secret Key 明文，仅写入", accessMode = Schema.AccessMode.WRITE_ONLY)
    private String secretKey;

    private String bucket;

    private Integer presignTtlSeconds;
}
