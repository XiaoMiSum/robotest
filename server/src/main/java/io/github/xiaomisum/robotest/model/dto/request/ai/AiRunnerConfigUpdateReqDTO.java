package io.github.xiaomisum.robotest.model.dto.request.ai;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 保存执行端编排配置（PUT /api/ai/runner-config，AI UI 详设 3.11.2）。
 * <p>部分更新（C11）：未提供字段保持原值；敏感字段只写不回显，缺省或空串表示保持已存密文。</p>
 */
@Data
public class AiRunnerConfigUpdateReqDTO {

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

    private List<String> allowedOrigins;

    private String runnerWsUrl;

    private String runnerApiBaseUrl;

    private String runnerImage;

    private BigDecimal cpuLimit;

    private Integer memoryLimitMb;

    private Integer pidsLimit;

    private Docker docker;

    private Kubernetes kubernetes;

    /** 显式清除密文：dockerTlsCa / dockerTlsCert / dockerTlsKey / dockerRegistryPassword / kubeconfig */
    private List<String> clearSecrets;

    @Data
    public static class Docker {

        private String host;

        private Boolean tlsEnabled;

        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY)
        private String tlsCa;

        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY)
        private String tlsCert;

        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY)
        private String tlsKey;

        private String registryUrl;

        private String registryUsername;

        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY)
        private String registryPassword;
    }

    @Data
    public static class Kubernetes {

        private String namespace;

        private Boolean useInClusterSa;

        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY)
        private String kubeconfig;

        private Integer jobTtlSeconds;
    }
}
