package io.github.xiaomisum.robotest.model.entity.ai;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import xyz.migoo.framework.mybatis.core.dataobject.BaseUuidDO;
import xyz.migoo.framework.mybatis.core.handler.UUIDTypeHandler;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * AI 执行端编排配置（单例行，AI UI 详设 2.1.6）：全局唯一配置来源，不归属工作空间；
 * 敏感值与签名私钥仅存密文，服务端运行时读取，不读取配置文件或环境变量。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_runner_config")
public class AiRunnerConfig extends BaseUuidDO<AiRunnerConfig> {

    private String orchestrator;

    private Integer maxConcurrent;

    private Integer readyTimeoutSeconds;

    private Integer sessionStartTimeoutSeconds;

    private Integer heartbeatIntervalSeconds;

    private Integer heartbeatTimeoutSeconds;

    private Integer leaseSeconds;

    private Integer sweepIntervalSeconds;

    private Integer orphanGraceSeconds;

    private Integer maxFrameBytes;

    private Integer taskTokenTtlSeconds;

    private Integer uploadCredentialTtlSeconds;

    private String tokenIssuer;

    private String allowedOrigins;

    private String runnerWsUrl;

    private String runnerApiBaseUrl;

    private String runnerImage;

    private BigDecimal cpuLimit;

    private Integer memoryLimitMb;

    private Integer pidsLimit;

    private String dockerHost;

    private Boolean dockerTlsEnabled;

    private String dockerTlsCaEncrypted;

    private String dockerTlsCertEncrypted;

    private String dockerTlsKeyEncrypted;

    private String dockerRegistryUrl;

    private String dockerRegistryUsername;

    private String dockerRegistryPasswordEncrypted;

    private String k8sNamespace;

    private Boolean k8sUseInClusterSa;

    private String k8sKubeconfigEncrypted;

    private Integer k8sJobTtlSeconds;

    private String taskTokenPrivateKeyEncrypted;

    private String uploadCredentialPrivateKeyEncrypted;

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID updatedBy;
}
