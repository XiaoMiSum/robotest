package io.github.xiaomisum.robotest.model.dto.response.ai;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 执行端编排配置与运行状态（GET/PUT /api/ai/runner-config，AI UI 详设 3.11.1）。
 * <p>敏感字段与签名私钥永不返回，仅回 *Configured / *Generated 标记。</p>
 */
@Data
@Schema(description = "执行端编排配置与运行状态")
public class AiRunnerConfigRespDTO {

    private boolean configured;

    private boolean available;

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

    private SigningKeys signingKeys;

    private Runtime runtime;

    @Data
    public static class Docker {
        private String host;
        private Boolean tlsEnabled;
        private Boolean tlsCaConfigured;
        private Boolean tlsCertConfigured;
        private Boolean tlsKeyConfigured;
        private String registryUrl;
        private String registryUsername;
        private Boolean registryPasswordConfigured;
    }

    @Data
    public static class Kubernetes {
        private String namespace;
        private Boolean useInClusterSa;
        private Boolean kubeconfigConfigured;
        private Integer jobTtlSeconds;
    }

    @Data
    public static class SigningKeys {
        private Boolean taskTokenGenerated;
        private Boolean uploadCredentialGenerated;
    }

    @Data
    public static class Runtime {
        private Long running;
        private Integer maxConcurrent;
    }
}
