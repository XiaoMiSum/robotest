package io.github.xiaomisum.robotest.model.dto.response.file;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 对象存储配置视图（GET/PUT /api/admin/storage-config，文件管理详设 3.1）。
 * <p>Secret Key 永不回显，仅回 secretConfigured 标记。</p>
 */
@Data
@Schema(description = "对象存储配置视图")
public class StorageConfigRespDTO {

    /** 是否已配置且可用（fail-closed 时为 false） */
    private boolean configured;

    /** 连接是否可用（最近一次探活结果，短 TTL 缓存） */
    private boolean available;

    private String endpoint;

    private String publicEndpoint;

    private String accessKey;

    private String bucket;

    private Integer presignTtlSeconds;

    private Boolean secretConfigured;

    private String updatedAt;
}
