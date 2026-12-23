package io.github.xiaomisum.robotest.model.entity.file;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import xyz.migoo.framework.mybatis.core.dataobject.BaseUuidDO;
import xyz.migoo.framework.mybatis.core.handler.UUIDTypeHandler;

import java.util.UUID;

/**
 * 对象存储连接配置（单例行，文件管理详设 3.1）：全局唯一配置来源，不归属工作空间；
 * Secret Key 仅存密文，服务端运行时读取，不读取配置文件或环境变量。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("storage_config")
public class StorageConfig extends BaseUuidDO<StorageConfig> {

    /** 服务端访问对象存储的地址（读取、删除、分片合并、签名） */
    private String endpoint;

    /** presigned 签名地址（浏览器 / 执行端可达）；为空时回退 endpoint */
    private String publicEndpoint;

    private String accessKey;

    /** Secret Key 密文（AES-256-GCM），只写不回显 */
    private String secretKeyEncrypted;

    private String bucket;

    /** presigned 地址时效（秒） */
    private Integer presignTtlSeconds;

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID updatedBy;
}
