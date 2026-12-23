package io.github.xiaomisum.robotest.service.runner;

import java.math.BigDecimal;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.List;

/**
 * 执行端编排运行时快照（AI UI 详设 4.1）：只读不可变，由 {@link AiRunnerConfigService} 从数据库解密构造，
 * 供编排器、令牌签发、WS 通道与清扫器共用。toString 脱敏，绝不输出密文或密钥。
 */
public final class RunnerRuntimeConfig {

    private final String orchestrator;
    private final int maxConcurrent;
    private final int readyTimeoutSeconds;
    private final int sessionStartTimeoutSeconds;
    private final int heartbeatIntervalSeconds;
    private final int heartbeatTimeoutSeconds;
    private final int leaseSeconds;
    private final int sweepIntervalSeconds;
    private final int orphanGraceSeconds;
    private final int maxFrameBytes;
    private final int taskTokenTtlSeconds;
    private final int uploadCredentialTtlSeconds;
    private final String tokenIssuer;
    private final List<String> allowedOrigins;
    private final String runnerWsUrl;
    private final String runnerApiBaseUrl;
    private final String runnerImage;
    private final BigDecimal cpuLimit;
    private final int memoryLimitMb;
    private final int pidsLimit;
    private final String dockerHost;
    private final boolean dockerTlsEnabled;
    private final String dockerTlsCa;
    private final String dockerTlsCert;
    private final String dockerTlsKey;
    private final String dockerRegistryUrl;
    private final String dockerRegistryUsername;
    private final String dockerRegistryPassword;
    private final String k8sNamespace;
    private final boolean k8sUseInClusterSa;
    private final String k8sKubeconfig;
    private final int k8sJobTtlSeconds;
    private final PrivateKey taskTokenPrivateKey;
    private final PublicKey taskTokenPublicKey;
    private final PrivateKey uploadCredentialPrivateKey;
    private final PublicKey uploadCredentialPublicKey;

    public RunnerRuntimeConfig(String orchestrator, int maxConcurrent, int readyTimeoutSeconds,
                               int sessionStartTimeoutSeconds, int heartbeatIntervalSeconds,
                               int heartbeatTimeoutSeconds, int leaseSeconds, int sweepIntervalSeconds,
                               int orphanGraceSeconds, int maxFrameBytes, int taskTokenTtlSeconds,
                               int uploadCredentialTtlSeconds, String tokenIssuer, List<String> allowedOrigins,
                               String runnerWsUrl, String runnerApiBaseUrl, String runnerImage,
                               BigDecimal cpuLimit, int memoryLimitMb, int pidsLimit, String dockerHost,
                               boolean dockerTlsEnabled, String dockerTlsCa, String dockerTlsCert, String dockerTlsKey,
                               String dockerRegistryUrl, String dockerRegistryUsername, String dockerRegistryPassword,
                               String k8sNamespace, boolean k8sUseInClusterSa, String k8sKubeconfig,
                               int k8sJobTtlSeconds, PrivateKey taskTokenPrivateKey, PublicKey taskTokenPublicKey,
                               PrivateKey uploadCredentialPrivateKey, PublicKey uploadCredentialPublicKey) {
        this.orchestrator = orchestrator;
        this.maxConcurrent = maxConcurrent;
        this.readyTimeoutSeconds = readyTimeoutSeconds;
        this.sessionStartTimeoutSeconds = sessionStartTimeoutSeconds;
        this.heartbeatIntervalSeconds = heartbeatIntervalSeconds;
        this.heartbeatTimeoutSeconds = heartbeatTimeoutSeconds;
        this.leaseSeconds = leaseSeconds;
        this.sweepIntervalSeconds = sweepIntervalSeconds;
        this.orphanGraceSeconds = orphanGraceSeconds;
        this.maxFrameBytes = maxFrameBytes;
        this.taskTokenTtlSeconds = taskTokenTtlSeconds;
        this.uploadCredentialTtlSeconds = uploadCredentialTtlSeconds;
        this.tokenIssuer = tokenIssuer;
        this.allowedOrigins = List.copyOf(allowedOrigins);
        this.runnerWsUrl = runnerWsUrl;
        this.runnerApiBaseUrl = runnerApiBaseUrl;
        this.runnerImage = runnerImage;
        this.cpuLimit = cpuLimit;
        this.memoryLimitMb = memoryLimitMb;
        this.pidsLimit = pidsLimit;
        this.dockerHost = dockerHost;
        this.dockerTlsEnabled = dockerTlsEnabled;
        this.dockerTlsCa = dockerTlsCa;
        this.dockerTlsCert = dockerTlsCert;
        this.dockerTlsKey = dockerTlsKey;
        this.dockerRegistryUrl = dockerRegistryUrl;
        this.dockerRegistryUsername = dockerRegistryUsername;
        this.dockerRegistryPassword = dockerRegistryPassword;
        this.k8sNamespace = k8sNamespace;
        this.k8sUseInClusterSa = k8sUseInClusterSa;
        this.k8sKubeconfig = k8sKubeconfig;
        this.k8sJobTtlSeconds = k8sJobTtlSeconds;
        this.taskTokenPrivateKey = taskTokenPrivateKey;
        this.taskTokenPublicKey = taskTokenPublicKey;
        this.uploadCredentialPrivateKey = uploadCredentialPrivateKey;
        this.uploadCredentialPublicKey = uploadCredentialPublicKey;
    }

    public String orchestrator() { return orchestrator; }
    public int maxConcurrent() { return maxConcurrent; }
    public int readyTimeoutSeconds() { return readyTimeoutSeconds; }
    public int sessionStartTimeoutSeconds() { return sessionStartTimeoutSeconds; }
    public int heartbeatIntervalSeconds() { return heartbeatIntervalSeconds; }
    public int heartbeatTimeoutSeconds() { return heartbeatTimeoutSeconds; }
    public int leaseSeconds() { return leaseSeconds; }
    public int sweepIntervalSeconds() { return sweepIntervalSeconds; }
    public int orphanGraceSeconds() { return orphanGraceSeconds; }
    public int maxFrameBytes() { return maxFrameBytes; }
    public int taskTokenTtlSeconds() { return taskTokenTtlSeconds; }
    public int uploadCredentialTtlSeconds() { return uploadCredentialTtlSeconds; }
    public String tokenIssuer() { return tokenIssuer; }
    public List<String> allowedOrigins() { return allowedOrigins; }
    public String runnerWsUrl() { return runnerWsUrl; }
    public String runnerApiBaseUrl() { return runnerApiBaseUrl; }
    public String runnerImage() { return runnerImage; }
    public BigDecimal cpuLimit() { return cpuLimit; }
    public int memoryLimitMb() { return memoryLimitMb; }
    public int pidsLimit() { return pidsLimit; }
    public String dockerHost() { return dockerHost; }
    public boolean dockerTlsEnabled() { return dockerTlsEnabled; }
    public String dockerTlsCa() { return dockerTlsCa; }
    public String dockerTlsCert() { return dockerTlsCert; }
    public String dockerTlsKey() { return dockerTlsKey; }
    public String dockerRegistryUrl() { return dockerRegistryUrl; }
    public String dockerRegistryUsername() { return dockerRegistryUsername; }
    public String dockerRegistryPassword() { return dockerRegistryPassword; }
    public String k8sNamespace() { return k8sNamespace; }
    public boolean k8sUseInClusterSa() { return k8sUseInClusterSa; }
    public String k8sKubeconfig() { return k8sKubeconfig; }
    public int k8sJobTtlSeconds() { return k8sJobTtlSeconds; }
    public PrivateKey taskTokenPrivateKey() { return taskTokenPrivateKey; }
    public PublicKey taskTokenPublicKey() { return taskTokenPublicKey; }
    public PrivateKey uploadCredentialPrivateKey() { return uploadCredentialPrivateKey; }
    public PublicKey uploadCredentialPublicKey() { return uploadCredentialPublicKey; }

    /** 非浏览器 Runner 允许没有 Origin；出现 Origin 时必须精确命中数据库白名单，空白名单放行。 */
    public boolean isOriginAllowed(String origin) {
        if (origin == null || origin.isBlank() || allowedOrigins.isEmpty()) {
            return true;
        }
        return allowedOrigins.contains(origin);
    }

    @Override
    public String toString() {
        return "RunnerRuntimeConfig{orchestrator=" + orchestrator + ", maxConcurrent=" + maxConcurrent
                + ", runnerImage=" + runnerImage + "}";
    }
}
