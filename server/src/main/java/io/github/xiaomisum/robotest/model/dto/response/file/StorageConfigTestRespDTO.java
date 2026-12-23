package io.github.xiaomisum.robotest.model.dto.response.file;

import lombok.Data;

/**
 * 对象存储连接测试结果（POST /api/admin/storage-config/test，文件管理详设 3.1）。
 */
@Data
public class StorageConfigTestRespDTO {

    private Boolean success;

    private Integer latencyMs;

    private String msg;
}
