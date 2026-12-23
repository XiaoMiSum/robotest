package io.github.xiaomisum.robotest.service.runner;

import io.github.xiaomisum.robotest.framework.audit.AuditLogWriter;
import io.github.xiaomisum.robotest.framework.audit.ClientIpResolver;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiRunnerConfigTestReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiRunnerConfigUpdateReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiRunnerConfigRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiRunnerConfigTestRespDTO;
import io.github.xiaomisum.robotest.model.entity.admin.AuditLog;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerConfig;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerConfigMapper;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerJobMapper;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 执行端编排配置管理（AI UI 详设 3.11、4.1）：单例保存、字段与交叉校验、密文处理、
 * 签名私钥首次生成、只读连接测试与审计（仅变更摘要，不含任何明文 / 密文）。
 */
@Component
public class AiRunnerConfigAdminService {

    private static final Logger log = LoggerFactory.getLogger(AiRunnerConfigAdminService.class);

    private static final Set<String> SECRET_KEYS = Set.of(
            "dockerTlsCa", "dockerTlsCert", "dockerTlsKey", "dockerRegistryPassword", "kubeconfig");
    private static final String OPERATION_UPDATE = "update";
    private static final String OPERATION_TEST = "test";
    private static final String ENTITY_TYPE = "ai_runner_config";
    private static final long HEALTH_CACHE_TTL_MILLIS = 10_000L;
    private static final int TEST_MSG_MAX_LENGTH = 300;

    @Resource
    private AiRunnerConfigMapper configMapper;
    @Resource
    private AiRunnerJobMapper jobMapper;
    @Resource
    private AiRunnerConfigService configService;
    @Resource
    private AuditLogWriter auditLogWriter;
    @Resource
    private ClientIpResolver clientIpResolver;

    private final byte[] secretKey;
    private final List<RunnerOrchestrator> orchestrators;

    private volatile HealthCache healthCache;

    @Autowired
    public AiRunnerConfigAdminService(@Value("${robotest.env.secret-key:}") String base64SecretKey,
                                      List<RunnerOrchestrator> orchestrators) {
        this(SecretCryptoUtil.parseKey(base64SecretKey), orchestrators);
    }

    /** 测试构造：直接注入已解析密钥与编排器列表。 */
    AiRunnerConfigAdminService(byte[] secretKey, List<RunnerOrchestrator> orchestrators) {
        this.secretKey = secretKey;
        this.orchestrators = orchestrators == null ? List.of() : orchestrators;
    }

    /** 查询配置与运行状态（3.11.1）。 */
    public AiRunnerConfigRespDTO get() {
        AiRunnerConfig row = configMapper.selectSingleton();
        AiRunnerConfig view = row == null ? AiRunnerConfigService.defaultRow() : row;
        RunnerRuntimeConfig runtimeConfig = configService.currentOrNull();
        boolean configured = runtimeConfig != null;
        boolean available = configured && isAvailable(runtimeConfig);
        long running = jobMapper.countNonTerminal();
        return toResp(view, configured, available, running);
    }

    /** 保存配置（3.11.2，单例创建或部分更新，C11）；保存成功立即失效运行时缓存。 */
    @Transactional(rollbackFor = Exception.class)
    public AiRunnerConfigRespDTO update(AiRunnerConfigUpdateReqDTO req, LoginUser loginUser,
                                        HttpServletRequest request) {
        if (secretKey == null) {
            throw invalidConfig("业务加密主密钥未配置，无法保存执行端编排配置");
        }
        validateClearSecrets(req.getClearSecrets());

        AiRunnerConfig existing = configMapper.selectSingleton();
        AiRunnerConfig merged = existing == null ? AiRunnerConfigService.defaultRow() : copyOf(existing);
        Map<String, Object> changes = new LinkedHashMap<>();
        applyFields(merged, req, changes);
        byte[] taskKeyPlain = null;
        byte[] uploadKeyPlain = null;
        if (isBlank(merged.getTaskTokenPrivateKeyEncrypted())) {
            taskKeyPlain = generateEd25519PrivateKey();
            merged.setTaskTokenPrivateKeyEncrypted(encryptBase64(taskKeyPlain));
            changes.put("signingKeys.taskToken", "已生成");
        }
        if (isBlank(merged.getUploadCredentialPrivateKeyEncrypted())) {
            uploadKeyPlain = generateEd25519PrivateKey();
            merged.setUploadCredentialPrivateKeyEncrypted(encryptBase64(uploadKeyPlain));
            changes.put("signingKeys.uploadCredential", "已生成");
        }
        validateMerged(merged);

        if (existing == null) {
            merged.setUpdatedBy(loginUser == null ? null : loginUser.getId());
            configMapper.insert(merged);
        } else {
            updateChangedFields(existing, merged, req, changes, loginUser);
        }
        configService.invalidate();
        healthCache = null;

        UUID entityId = existing == null ? merged.getId() : existing.getId();
        writeAudit(OPERATION_UPDATE, entityId, loginUser, request, changes);
        return get();
    }

    /** 连接测试（3.11.3）：使用已保存配置只读探测，不修改配置；成功 / 失败均记审计。 */
    public AiRunnerConfigTestRespDTO test(AiRunnerConfigTestReqDTO req, LoginUser loginUser,
                                          HttpServletRequest request) {
        String target = req == null || req.getTarget() == null ? "" : req.getTarget().trim().toLowerCase();
        if (!AiRunnerConfigService.ORCHESTRATOR_DOCKER.equals(target)
                && !AiRunnerConfigService.ORCHESTRATOR_KUBERNETES.equals(target)) {
            throw invalidConfig("测试目标仅支持 docker / kubernetes");
        }
        RunnerRuntimeConfig runtimeConfig = configService.currentOrNull();
        if (runtimeConfig == null || !target.equals(runtimeConfig.orchestrator())) {
            throw invalidConfig("目标编排器尚未保存或凭据缺失");
        }
        RunnerOrchestrator orchestrator = orchestratorOf(target);
        if (orchestrator == null) {
            throw invalidConfig("目标编排器实现不可用");
        }
        RunnerOrchestrator.HealthResult result = orchestrator.health(runtimeConfig);
        Map<String, Object> auditChanges = new LinkedHashMap<>();
        auditChanges.put("target", target);
        auditChanges.put("success", result.ok());
        if (result.ok()) {
            healthCache = new HealthCache(System.currentTimeMillis() + HEALTH_CACHE_TTL_MILLIS,
                    fingerprint(runtimeConfig), true);
            auditChanges.put("latencyMs", result.latencyMs());
            writeAudit(OPERATION_TEST, configIdOrNull(), loginUser, request, auditChanges);
            AiRunnerConfigTestRespDTO resp = new AiRunnerConfigTestRespDTO();
            resp.setSuccess(true);
            resp.setLatencyMs((int) result.latencyMs());
            resp.setMsg("ok");
            return resp;
        }
        String reason = sanitizeMessage(result.message());
        auditChanges.put("reason", reason);
        writeAudit(OPERATION_TEST, configIdOrNull(), loginUser, request, auditChanges);
        throw ServiceExceptionUtil.get(ErrorCodeConstants.RUNNER_CONNECTION_TEST_FAILED, reason);
    }

    private void applyFields(AiRunnerConfig merged, AiRunnerConfigUpdateReqDTO req, Map<String, Object> changes) {
        if (req == null) {
            return;
        }
        if (req.getOrchestrator() != null) {
            merged.setOrchestrator(req.getOrchestrator().trim().toLowerCase());
            changes.put("orchestrator", merged.getOrchestrator());
        }
        setIfPresent(req.getMaxConcurrent(), merged::setMaxConcurrent, "maxConcurrent", changes);
        setIfPresent(req.getReadyTimeoutSeconds(), merged::setReadyTimeoutSeconds, "readyTimeoutSeconds", changes);
        setIfPresent(req.getSessionStartTimeoutSeconds(), merged::setSessionStartTimeoutSeconds,
                "sessionStartTimeoutSeconds", changes);
        setIfPresent(req.getHeartbeatIntervalSeconds(), merged::setHeartbeatIntervalSeconds,
                "heartbeatIntervalSeconds", changes);
        setIfPresent(req.getHeartbeatTimeoutSeconds(), merged::setHeartbeatTimeoutSeconds,
                "heartbeatTimeoutSeconds", changes);
        setIfPresent(req.getLeaseSeconds(), merged::setLeaseSeconds, "leaseSeconds", changes);
        setIfPresent(req.getSweepIntervalSeconds(), merged::setSweepIntervalSeconds, "sweepIntervalSeconds", changes);
        setIfPresent(req.getOrphanGraceSeconds(), merged::setOrphanGraceSeconds, "orphanGraceSeconds", changes);
        setIfPresent(req.getMaxFrameBytes(), merged::setMaxFrameBytes, "maxFrameBytes", changes);
        setIfPresent(req.getTaskTokenTtlSeconds(), merged::setTaskTokenTtlSeconds, "taskTokenTtlSeconds", changes);
        setIfPresent(req.getUploadCredentialTtlSeconds(), merged::setUploadCredentialTtlSeconds,
                "uploadCredentialTtlSeconds", changes);
        if (req.getTokenIssuer() != null) {
            merged.setTokenIssuer(req.getTokenIssuer().trim());
            changes.put("tokenIssuer", merged.getTokenIssuer());
        }
        if (req.getAllowedOrigins() != null) {
            List<String> origins = req.getAllowedOrigins().stream()
                    .map(item -> item == null ? null : item.trim())
                    .toList();
            String originsError = AiRunnerConfigService.validateAllowedOrigins(origins);
            if (originsError != null) {
                throw invalidConfig(originsError);
            }
            merged.setAllowedOrigins(AiRunnerConfigService.joinOrigins(origins));
            changes.put("allowedOrigins", origins);
        }
        if (req.getRunnerWsUrl() != null) {
            merged.setRunnerWsUrl(req.getRunnerWsUrl().trim());
            changes.put("runnerWsUrl", merged.getRunnerWsUrl());
        }
        if (req.getRunnerApiBaseUrl() != null) {
            merged.setRunnerApiBaseUrl(req.getRunnerApiBaseUrl().trim());
            changes.put("runnerApiBaseUrl", merged.getRunnerApiBaseUrl());
        }
        if (req.getRunnerImage() != null) {
            merged.setRunnerImage(req.getRunnerImage().trim());
            changes.put("runnerImage", merged.getRunnerImage());
        }
        if (req.getCpuLimit() != null) {
            if (req.getCpuLimit().compareTo(BigDecimal.ZERO) != 0) {
                merged.setCpuLimit(req.getCpuLimit().setScale(2, java.math.RoundingMode.DOWN));
            } else {
                merged.setCpuLimit(req.getCpuLimit());
            }
            changes.put("cpuLimit", merged.getCpuLimit());
        }
        setIfPresent(req.getMemoryLimitMb(), merged::setMemoryLimitMb, "memoryLimitMb", changes);
        setIfPresent(req.getPidsLimit(), merged::setPidsLimit, "pidsLimit", changes);

        AiRunnerConfigUpdateReqDTO.Docker docker = req.getDocker();
        if (docker != null) {
            if (docker.getHost() != null) {
                merged.setDockerHost(docker.getHost().trim());
                changes.put("docker.host", merged.getDockerHost());
            }
            if (docker.getTlsEnabled() != null) {
                merged.setDockerTlsEnabled(docker.getTlsEnabled());
                changes.put("docker.tlsEnabled", merged.getDockerTlsEnabled());
            }
            if (!isBlank(docker.getTlsCa())) {
                merged.setDockerTlsCaEncrypted(encrypt(docker.getTlsCa()));
                changes.put("docker.tlsCa", "已替换");
            }
            if (!isBlank(docker.getTlsCert())) {
                merged.setDockerTlsCertEncrypted(encrypt(docker.getTlsCert()));
                changes.put("docker.tlsCert", "已替换");
            }
            if (!isBlank(docker.getTlsKey())) {
                merged.setDockerTlsKeyEncrypted(encrypt(docker.getTlsKey()));
                changes.put("docker.tlsKey", "已替换");
            }
            if (docker.getRegistryUrl() != null) {
                merged.setDockerRegistryUrl(docker.getRegistryUrl().trim());
                changes.put("docker.registryUrl", merged.getDockerRegistryUrl());
            }
            if (docker.getRegistryUsername() != null) {
                merged.setDockerRegistryUsername(docker.getRegistryUsername().trim());
                changes.put("docker.registryUsername", merged.getDockerRegistryUsername());
            }
            if (!isBlank(docker.getRegistryPassword())) {
                merged.setDockerRegistryPasswordEncrypted(encrypt(docker.getRegistryPassword()));
                changes.put("docker.registryPassword", "已替换");
            }
        }
        AiRunnerConfigUpdateReqDTO.Kubernetes kubernetes = req.getKubernetes();
        if (kubernetes != null) {
            if (kubernetes.getNamespace() != null) {
                merged.setK8sNamespace(kubernetes.getNamespace().trim());
                changes.put("kubernetes.namespace", merged.getK8sNamespace());
            }
            if (kubernetes.getUseInClusterSa() != null) {
                merged.setK8sUseInClusterSa(kubernetes.getUseInClusterSa());
                changes.put("kubernetes.useInClusterSa", merged.getK8sUseInClusterSa());
            }
            if (!isBlank(kubernetes.getKubeconfig())) {
                merged.setK8sKubeconfigEncrypted(encrypt(kubernetes.getKubeconfig()));
                changes.put("kubernetes.kubeconfig", "已替换");
            }
            setIfPresent(kubernetes.getJobTtlSeconds(), merged::setK8sJobTtlSeconds,
                    "kubernetes.jobTtlSeconds", changes);
        }
        if (req.getClearSecrets() != null) {
            for (String key : req.getClearSecrets()) {
                applyClearSecret(merged, key, changes);
            }
        }
    }

    private void applyClearSecret(AiRunnerConfig merged, String key, Map<String, Object> changes) {
        switch (key) {
            case "dockerTlsCa" -> {
                merged.setDockerTlsCaEncrypted(null);
                changes.put("docker.tlsCa", "已清除");
            }
            case "dockerTlsCert" -> {
                merged.setDockerTlsCertEncrypted(null);
                changes.put("docker.tlsCert", "已清除");
            }
            case "dockerTlsKey" -> {
                merged.setDockerTlsKeyEncrypted(null);
                changes.put("docker.tlsKey", "已清除");
            }
            case "dockerRegistryPassword" -> {
                merged.setDockerRegistryPasswordEncrypted(null);
                changes.put("docker.registryPassword", "已清除");
            }
            case "kubeconfig" -> {
                merged.setK8sKubeconfigEncrypted(null);
                changes.put("kubernetes.kubeconfig", "已清除");
            }
            default -> throw invalidConfig("clearSecrets 包含非法项");
        }
    }

    private void validateClearSecrets(List<String> clearSecrets) {
        if (clearSecrets == null) {
            return;
        }
        for (String key : clearSecrets) {
            if (key == null || !SECRET_KEYS.contains(key)) {
                throw invalidConfig("clearSecrets 包含非法项");
            }
        }
    }

    private void validateMerged(AiRunnerConfig merged) {
        String error = AiRunnerConfigService.validateConfigFields(merged);
        if (error != null) {
            throw invalidConfig(error);
        }
        if (tooLong(merged.getTokenIssuer(), 200) || tooLong(merged.getAllowedOrigins(), 500)
                || tooLong(merged.getRunnerWsUrl(), 500) || tooLong(merged.getRunnerApiBaseUrl(), 500)
                || tooLong(merged.getRunnerImage(), 500) || tooLong(merged.getDockerHost(), 500)
                || tooLong(merged.getDockerRegistryUrl(), 255) || tooLong(merged.getDockerRegistryUsername(), 200)
                || tooLong(merged.getK8sNamespace(), 100)) {
            throw invalidConfig("配置字段长度超出限制");
        }
        if (AiRunnerConfigService.ORCHESTRATOR_DOCKER.equals(merged.getOrchestrator())
                && Boolean.TRUE.equals(merged.getDockerTlsEnabled())
                && (isBlank(merged.getDockerTlsCaEncrypted()) || isBlank(merged.getDockerTlsCertEncrypted())
                || isBlank(merged.getDockerTlsKeyEncrypted()))) {
            throw invalidConfig("Docker TLS 启用时须配置 CA 证书、客户端证书与私钥");
        }
        if (AiRunnerConfigService.ORCHESTRATOR_KUBERNETES.equals(merged.getOrchestrator())
                && Boolean.FALSE.equals(merged.getK8sUseInClusterSa())
                && isBlank(merged.getK8sKubeconfigEncrypted())) {
            throw invalidConfig("Kubernetes 未使用集群内 ServiceAccount 时须配置 kubeconfig");
        }
    }

    private void updateChangedFields(AiRunnerConfig existing, AiRunnerConfig merged, AiRunnerConfigUpdateReqDTO req,
                                     Map<String, Object> changes, LoginUser loginUser) {
        LambdaUpdateWrapper<AiRunnerConfig> wrapper = new LambdaUpdateWrapper<AiRunnerConfig>()
                .eq(AiRunnerConfig::getId, existing.getId())
                .set(AiRunnerConfig::getUpdatedAt, LocalDateTime.now());
        if (loginUser != null && loginUser.getId() != null) {
            wrapper.set(AiRunnerConfig::getUpdatedBy, loginUser.getId());
        }
        boolean any = false;
        if (req != null) {
            if (req.getOrchestrator() != null) {
                wrapper.set(AiRunnerConfig::getOrchestrator, merged.getOrchestrator());
                any = true;
            }
            any |= setInt(wrapper, req.getMaxConcurrent(), AiRunnerConfig::getMaxConcurrent, merged.getMaxConcurrent());
            any |= setInt(wrapper, req.getReadyTimeoutSeconds(), AiRunnerConfig::getReadyTimeoutSeconds,
                    merged.getReadyTimeoutSeconds());
            any |= setInt(wrapper, req.getSessionStartTimeoutSeconds(),
                    AiRunnerConfig::getSessionStartTimeoutSeconds, merged.getSessionStartTimeoutSeconds());
            any |= setInt(wrapper, req.getHeartbeatIntervalSeconds(),
                    AiRunnerConfig::getHeartbeatIntervalSeconds, merged.getHeartbeatIntervalSeconds());
            any |= setInt(wrapper, req.getHeartbeatTimeoutSeconds(),
                    AiRunnerConfig::getHeartbeatTimeoutSeconds, merged.getHeartbeatTimeoutSeconds());
            any |= setInt(wrapper, req.getLeaseSeconds(), AiRunnerConfig::getLeaseSeconds, merged.getLeaseSeconds());
            any |= setInt(wrapper, req.getSweepIntervalSeconds(), AiRunnerConfig::getSweepIntervalSeconds,
                    merged.getSweepIntervalSeconds());
            any |= setInt(wrapper, req.getOrphanGraceSeconds(), AiRunnerConfig::getOrphanGraceSeconds,
                    merged.getOrphanGraceSeconds());
            any |= setInt(wrapper, req.getMaxFrameBytes(), AiRunnerConfig::getMaxFrameBytes,
                    merged.getMaxFrameBytes());
            any |= setInt(wrapper, req.getTaskTokenTtlSeconds(), AiRunnerConfig::getTaskTokenTtlSeconds,
                    merged.getTaskTokenTtlSeconds());
            any |= setInt(wrapper, req.getUploadCredentialTtlSeconds(),
                    AiRunnerConfig::getUploadCredentialTtlSeconds, merged.getUploadCredentialTtlSeconds());
            if (req.getTokenIssuer() != null) {
                wrapper.set(AiRunnerConfig::getTokenIssuer, merged.getTokenIssuer());
                any = true;
            }
            if (req.getAllowedOrigins() != null) {
                wrapper.set(AiRunnerConfig::getAllowedOrigins, merged.getAllowedOrigins());
                any = true;
            }
            if (req.getRunnerWsUrl() != null) {
                wrapper.set(AiRunnerConfig::getRunnerWsUrl, merged.getRunnerWsUrl());
                any = true;
            }
            if (req.getRunnerApiBaseUrl() != null) {
                wrapper.set(AiRunnerConfig::getRunnerApiBaseUrl, merged.getRunnerApiBaseUrl());
                any = true;
            }
            if (req.getRunnerImage() != null) {
                wrapper.set(AiRunnerConfig::getRunnerImage, merged.getRunnerImage());
                any = true;
            }
            if (req.getCpuLimit() != null) {
                wrapper.set(AiRunnerConfig::getCpuLimit, merged.getCpuLimit());
                any = true;
            }
            any |= setInt(wrapper, req.getMemoryLimitMb(), AiRunnerConfig::getMemoryLimitMb,
                    merged.getMemoryLimitMb());
            any |= setInt(wrapper, req.getPidsLimit(), AiRunnerConfig::getPidsLimit, merged.getPidsLimit());
            AiRunnerConfigUpdateReqDTO.Docker docker = req.getDocker();
            if (docker != null) {
                if (docker.getHost() != null) {
                    wrapper.set(AiRunnerConfig::getDockerHost, merged.getDockerHost());
                    any = true;
                }
                if (docker.getTlsEnabled() != null) {
                    wrapper.set(AiRunnerConfig::getDockerTlsEnabled, merged.getDockerTlsEnabled());
                    any = true;
                }
                if (docker.getRegistryUrl() != null) {
                    wrapper.set(AiRunnerConfig::getDockerRegistryUrl, merged.getDockerRegistryUrl());
                    any = true;
                }
                if (docker.getRegistryUsername() != null) {
                    wrapper.set(AiRunnerConfig::getDockerRegistryUsername, merged.getDockerRegistryUsername());
                    any = true;
                }
            }
            AiRunnerConfigUpdateReqDTO.Kubernetes kubernetes = req.getKubernetes();
            if (kubernetes != null) {
                if (kubernetes.getNamespace() != null) {
                    wrapper.set(AiRunnerConfig::getK8sNamespace, merged.getK8sNamespace());
                    any = true;
                }
                if (kubernetes.getUseInClusterSa() != null) {
                    wrapper.set(AiRunnerConfig::getK8sUseInClusterSa, merged.getK8sUseInClusterSa());
                    any = true;
                }
                any |= setInt(wrapper, kubernetes.getJobTtlSeconds(), AiRunnerConfig::getK8sJobTtlSeconds,
                        merged.getK8sJobTtlSeconds());
            }
        }
        // 密文与签名私钥：替换 / 清除 / 首次生成，按值差异下发，不整行更新
        if (!java.util.Objects.equals(existing.getDockerTlsCaEncrypted(), merged.getDockerTlsCaEncrypted())) {
            wrapper.set(AiRunnerConfig::getDockerTlsCaEncrypted, merged.getDockerTlsCaEncrypted());
            any = true;
        }
        if (!java.util.Objects.equals(existing.getDockerTlsCertEncrypted(), merged.getDockerTlsCertEncrypted())) {
            wrapper.set(AiRunnerConfig::getDockerTlsCertEncrypted, merged.getDockerTlsCertEncrypted());
            any = true;
        }
        if (!java.util.Objects.equals(existing.getDockerTlsKeyEncrypted(), merged.getDockerTlsKeyEncrypted())) {
            wrapper.set(AiRunnerConfig::getDockerTlsKeyEncrypted, merged.getDockerTlsKeyEncrypted());
            any = true;
        }
        if (!java.util.Objects.equals(existing.getDockerRegistryPasswordEncrypted(),
                merged.getDockerRegistryPasswordEncrypted())) {
            wrapper.set(AiRunnerConfig::getDockerRegistryPasswordEncrypted,
                    merged.getDockerRegistryPasswordEncrypted());
            any = true;
        }
        if (!java.util.Objects.equals(existing.getK8sKubeconfigEncrypted(), merged.getK8sKubeconfigEncrypted())) {
            wrapper.set(AiRunnerConfig::getK8sKubeconfigEncrypted, merged.getK8sKubeconfigEncrypted());
            any = true;
        }
        if (!java.util.Objects.equals(existing.getTaskTokenPrivateKeyEncrypted(),
                merged.getTaskTokenPrivateKeyEncrypted())) {
            wrapper.set(AiRunnerConfig::getTaskTokenPrivateKeyEncrypted,
                    merged.getTaskTokenPrivateKeyEncrypted());
            any = true;
        }
        if (!java.util.Objects.equals(existing.getUploadCredentialPrivateKeyEncrypted(),
                merged.getUploadCredentialPrivateKeyEncrypted())) {
            wrapper.set(AiRunnerConfig::getUploadCredentialPrivateKeyEncrypted,
                    merged.getUploadCredentialPrivateKeyEncrypted());
            any = true;
        }
        if (!any) {
            wrapper.set(AiRunnerConfig::getUpdatedBy, merged.getUpdatedBy());
        }
        configMapper.update(null, wrapper);
    }

    private boolean isAvailable(RunnerRuntimeConfig runtimeConfig) {
        long now = System.currentTimeMillis();
        String fingerprint = fingerprint(runtimeConfig);
        HealthCache cache = healthCache;
        if (cache != null && cache.expiresAt() > now && cache.fingerprint().equals(fingerprint)) {
            return cache.available();
        }
        RunnerOrchestrator orchestrator = orchestratorOf(runtimeConfig.orchestrator());
        if (orchestrator == null) {
            return false;
        }
        RunnerOrchestrator.HealthResult result;
        try {
            result = orchestrator.health(runtimeConfig);
        } catch (RuntimeException e) {
            log.warn("[RunnerConfig] health check failed: {}", e.getClass().getSimpleName());
            result = null;
        }
        boolean ok = result != null && result.ok();
        healthCache = new HealthCache(now + HEALTH_CACHE_TTL_MILLIS, fingerprint, ok);
        return ok;
    }

    private RunnerOrchestrator orchestratorOf(String type) {
        for (RunnerOrchestrator orchestrator : orchestrators) {
            if (type != null && type.equals(orchestrator.type())) {
                return orchestrator;
            }
        }
        return null;
    }

    private AiRunnerConfigRespDTO toResp(AiRunnerConfig row, boolean configured, boolean available, long running) {
        AiRunnerConfigRespDTO dto = new AiRunnerConfigRespDTO();
        dto.setConfigured(configured);
        dto.setAvailable(available);
        dto.setOrchestrator(row.getOrchestrator());
        dto.setMaxConcurrent(row.getMaxConcurrent());
        dto.setReadyTimeoutSeconds(row.getReadyTimeoutSeconds());
        dto.setSessionStartTimeoutSeconds(row.getSessionStartTimeoutSeconds());
        dto.setHeartbeatIntervalSeconds(row.getHeartbeatIntervalSeconds());
        dto.setHeartbeatTimeoutSeconds(row.getHeartbeatTimeoutSeconds());
        dto.setLeaseSeconds(row.getLeaseSeconds());
        dto.setSweepIntervalSeconds(row.getSweepIntervalSeconds());
        dto.setOrphanGraceSeconds(row.getOrphanGraceSeconds());
        dto.setMaxFrameBytes(row.getMaxFrameBytes());
        dto.setTaskTokenTtlSeconds(row.getTaskTokenTtlSeconds());
        dto.setUploadCredentialTtlSeconds(row.getUploadCredentialTtlSeconds());
        dto.setTokenIssuer(row.getTokenIssuer());
        dto.setAllowedOrigins(AiRunnerConfigService.parseOrigins(row.getAllowedOrigins()));
        dto.setRunnerWsUrl(nullToEmpty(row.getRunnerWsUrl()));
        dto.setRunnerApiBaseUrl(nullToEmpty(row.getRunnerApiBaseUrl()));
        dto.setRunnerImage(nullToEmpty(row.getRunnerImage()));
        dto.setCpuLimit(row.getCpuLimit());
        dto.setMemoryLimitMb(row.getMemoryLimitMb());
        dto.setPidsLimit(row.getPidsLimit());

        AiRunnerConfigRespDTO.Docker docker = new AiRunnerConfigRespDTO.Docker();
        docker.setHost(row.getDockerHost());
        docker.setTlsEnabled(Boolean.TRUE.equals(row.getDockerTlsEnabled()));
        docker.setTlsCaConfigured(!isBlank(row.getDockerTlsCaEncrypted()));
        docker.setTlsCertConfigured(!isBlank(row.getDockerTlsCertEncrypted()));
        docker.setTlsKeyConfigured(!isBlank(row.getDockerTlsKeyEncrypted()));
        docker.setRegistryUrl(row.getDockerRegistryUrl());
        docker.setRegistryUsername(row.getDockerRegistryUsername());
        docker.setRegistryPasswordConfigured(!isBlank(row.getDockerRegistryPasswordEncrypted()));
        dto.setDocker(docker);

        AiRunnerConfigRespDTO.Kubernetes kubernetes = new AiRunnerConfigRespDTO.Kubernetes();
        kubernetes.setNamespace(row.getK8sNamespace());
        kubernetes.setUseInClusterSa(!Boolean.FALSE.equals(row.getK8sUseInClusterSa()));
        kubernetes.setKubeconfigConfigured(!isBlank(row.getK8sKubeconfigEncrypted()));
        kubernetes.setJobTtlSeconds(row.getK8sJobTtlSeconds());
        dto.setKubernetes(kubernetes);

        AiRunnerConfigRespDTO.SigningKeys signingKeys = new AiRunnerConfigRespDTO.SigningKeys();
        signingKeys.setTaskTokenGenerated(!isBlank(row.getTaskTokenPrivateKeyEncrypted()));
        signingKeys.setUploadCredentialGenerated(!isBlank(row.getUploadCredentialPrivateKeyEncrypted()));
        dto.setSigningKeys(signingKeys);

        AiRunnerConfigRespDTO.Runtime runtime = new AiRunnerConfigRespDTO.Runtime();
        runtime.setRunning(running);
        runtime.setMaxConcurrent(row.getMaxConcurrent());
        dto.setRuntime(runtime);
        return dto;
    }

    private byte[] generateEd25519PrivateKey() {
        String[] pair = RunnerCredentialIssuer.generateEd25519KeyPair();
        return java.util.Base64.getDecoder().decode(pair[0]);
    }

    private String encryptBase64(byte[] privateKeyEncoded) {
        return SecretCryptoUtil.encrypt(secretKey, java.util.Base64.getEncoder().encodeToString(privateKeyEncoded));
    }

    private String encrypt(String plainText) {
        return SecretCryptoUtil.encrypt(secretKey, plainText);
    }

    private UUID configIdOrNull() {
        AiRunnerConfig row = configMapper.selectSingleton();
        return row == null ? null : row.getId();
    }

    private static AiRunnerConfig copyOf(AiRunnerConfig source) {
        AiRunnerConfig copy = new AiRunnerConfig();
        copy.setId(source.getId());
        copy.setOrchestrator(source.getOrchestrator());
        copy.setMaxConcurrent(source.getMaxConcurrent());
        copy.setReadyTimeoutSeconds(source.getReadyTimeoutSeconds());
        copy.setSessionStartTimeoutSeconds(source.getSessionStartTimeoutSeconds());
        copy.setHeartbeatIntervalSeconds(source.getHeartbeatIntervalSeconds());
        copy.setHeartbeatTimeoutSeconds(source.getHeartbeatTimeoutSeconds());
        copy.setLeaseSeconds(source.getLeaseSeconds());
        copy.setSweepIntervalSeconds(source.getSweepIntervalSeconds());
        copy.setOrphanGraceSeconds(source.getOrphanGraceSeconds());
        copy.setMaxFrameBytes(source.getMaxFrameBytes());
        copy.setTaskTokenTtlSeconds(source.getTaskTokenTtlSeconds());
        copy.setUploadCredentialTtlSeconds(source.getUploadCredentialTtlSeconds());
        copy.setTokenIssuer(source.getTokenIssuer());
        copy.setAllowedOrigins(source.getAllowedOrigins());
        copy.setRunnerWsUrl(source.getRunnerWsUrl());
        copy.setRunnerApiBaseUrl(source.getRunnerApiBaseUrl());
        copy.setRunnerImage(source.getRunnerImage());
        copy.setCpuLimit(source.getCpuLimit());
        copy.setMemoryLimitMb(source.getMemoryLimitMb());
        copy.setPidsLimit(source.getPidsLimit());
        copy.setDockerHost(source.getDockerHost());
        copy.setDockerTlsEnabled(source.getDockerTlsEnabled());
        copy.setDockerTlsCaEncrypted(source.getDockerTlsCaEncrypted());
        copy.setDockerTlsCertEncrypted(source.getDockerTlsCertEncrypted());
        copy.setDockerTlsKeyEncrypted(source.getDockerTlsKeyEncrypted());
        copy.setDockerRegistryUrl(source.getDockerRegistryUrl());
        copy.setDockerRegistryUsername(source.getDockerRegistryUsername());
        copy.setDockerRegistryPasswordEncrypted(source.getDockerRegistryPasswordEncrypted());
        copy.setK8sNamespace(source.getK8sNamespace());
        copy.setK8sUseInClusterSa(source.getK8sUseInClusterSa());
        copy.setK8sKubeconfigEncrypted(source.getK8sKubeconfigEncrypted());
        copy.setK8sJobTtlSeconds(source.getK8sJobTtlSeconds());
        copy.setTaskTokenPrivateKeyEncrypted(source.getTaskTokenPrivateKeyEncrypted());
        copy.setUploadCredentialPrivateKeyEncrypted(source.getUploadCredentialPrivateKeyEncrypted());
        copy.setUpdatedBy(source.getUpdatedBy());
        return copy;
    }

    private void writeAudit(String operation, UUID entityId, LoginUser loginUser,
                            HttpServletRequest request, Map<String, Object> changes) {
        AuditLog record = new AuditLog();
        record.setOperation(operation);
        record.setEntityType(ENTITY_TYPE);
        record.setEntityId(entityId);
        record.setOperatorId(loginUser == null ? null : loginUser.getId());
        record.setOperatorName(loginUser == null ? null : loginUser.getUsername());
        record.setRequestIp(clientIpResolver.resolve(request));
        record.setChanges(changes);
        auditLogWriter.write(record);
    }

    private static String fingerprint(RunnerRuntimeConfig config) {
        return config.orchestrator() + "|" + config.dockerHost() + "|" + config.dockerTlsEnabled() + "|"
                + config.k8sNamespace() + "|" + config.k8sUseInClusterSa() + "|" + config.runnerWsUrl();
    }

    private static String sanitizeMessage(String message) {
        if (message == null || message.isBlank()) {
            return "orchestrator unavailable";
        }
        String singleLine = message.replaceAll("[\\r\\n]+", " ").trim();
        return singleLine.length() <= TEST_MSG_MAX_LENGTH
                ? singleLine : singleLine.substring(0, TEST_MSG_MAX_LENGTH);
    }

    private static RuntimeException invalidConfig(String message) {
        return ServiceExceptionUtil.get(ErrorCodeConstants.RUNNER_CONFIG_INVALID, message);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean tooLong(String value, int max) {
        return value != null && value.length() > max;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static <T> void setIfPresent(T value, java.util.function.Consumer<T> setter, String key,
                                         Map<String, Object> changes) {
        if (value != null) {
            setter.accept(value);
            changes.put(key, value);
        }
    }

    private static <T> boolean setInt(LambdaUpdateWrapper<AiRunnerConfig> wrapper, Integer guard,
                                      com.baomidou.mybatisplus.core.toolkit.support.SFunction<AiRunnerConfig, ?>
                                              column, Object value) {
        if (guard == null) {
            return false;
        }
        wrapper.set(column, value);
        return true;
    }

    private record HealthCache(long expiresAt, String fingerprint, boolean available) {
    }
}
