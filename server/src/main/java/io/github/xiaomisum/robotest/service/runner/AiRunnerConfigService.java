package io.github.xiaomisum.robotest.service.runner;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerConfig;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerConfigMapper;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 执行端编排运行时配置读取（AI UI 详设 2.1.6、4.1）：数据库唯一来源，短 TTL 缓存（≤30s），保存后失效；
 * 行缺失、字段非法、密文解密失败一律 fail-closed（1000011042）。
 */
@Component
public class AiRunnerConfigService {

    public static final String ORCHESTRATOR_DOCKER = "docker";
    public static final String ORCHESTRATOR_KUBERNETES = "kubernetes";
    public static final int MIN_FRAME_BYTES = 256 * 1024;
    public static final int MAX_FRAME_BYTES = 8 * 1024 * 1024;
    private static final long CACHE_TTL_MILLIS = 30_000L;

    @Resource
    private AiRunnerConfigMapper configMapper;

    private final byte[] secretKey;
    private final long cacheTtlMillis;
    private volatile Cached cached;

    @Autowired
    public AiRunnerConfigService(@Value("${robotest.env.secret-key:}") String base64SecretKey) {
        this(SecretCryptoUtil.parseKey(base64SecretKey), CACHE_TTL_MILLIS);
    }

    /** 测试构造：直接注入已解析密钥与自定义缓存 TTL。 */
    public AiRunnerConfigService(byte[] secretKey, long cacheTtlMillis) {
        this.secretKey = secretKey;
        this.cacheTtlMillis = cacheTtlMillis;
    }

    /** 运行时快照；未配置 / 不完整 / 解密失败按编排服务不可用 fail-closed。 */
    public RunnerRuntimeConfig current() {
        RunnerRuntimeConfig value = currentOrNull();
        if (value == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.RUNNER_NOT_AVAILABLE);
        }
        return value;
    }

    /** 运行时快照（可空）：供管理端查询 configured / available 与预检判定。 */
    public RunnerRuntimeConfig currentOrNull() {
        long now = System.currentTimeMillis();
        Cached hit = cached;
        if (hit != null && hit.expiresAt() > now) {
            return hit.value();
        }
        synchronized (this) {
            hit = cached;
            if (hit != null && hit.expiresAt() > now) {
                return hit.value();
            }
            RunnerRuntimeConfig loaded = loadFromDatabase();
            cached = new Cached(now + cacheTtlMillis, loaded);
            return loaded;
        }
    }

    /** 保存配置后立即失效缓存，新批次即时生效。 */
    public void invalidate() {
        cached = null;
    }

    /** 供令牌签发等仅需密钥与 issuer 的调用使用。 */
    public RunnerRuntimeConfig requireRuntime() {
        return current();
    }

    private RunnerRuntimeConfig loadFromDatabase() {
        AiRunnerConfig row = configMapper.selectSingleton();
        if (row == null) {
            return null;
        }
        try {
            if (!isStructurallyValid(row)) {
                return null;
            }
            String tlsCa = decryptOptional(row.getDockerTlsCaEncrypted());
            String tlsCert = decryptOptional(row.getDockerTlsCertEncrypted());
            String tlsKey = decryptOptional(row.getDockerTlsKeyEncrypted());
            String registryPassword = decryptOptional(row.getDockerRegistryPasswordEncrypted());
            if (row.getDockerTlsCaEncrypted() != null && tlsCa == null) {
                return null;
            }
            if (row.getDockerTlsCertEncrypted() != null && tlsCert == null) {
                return null;
            }
            if (row.getDockerTlsKeyEncrypted() != null && tlsKey == null) {
                return null;
            }
            if (row.getDockerRegistryPasswordEncrypted() != null && registryPassword == null) {
                return null;
            }
            String kubeconfig = decryptOptional(row.getK8sKubeconfigEncrypted());
            if (row.getK8sKubeconfigEncrypted() != null && kubeconfig == null) {
                return null;
            }
            if (Boolean.TRUE.equals(row.getDockerTlsEnabled())
                    && AiRunnerConfigService.ORCHESTRATOR_DOCKER.equals(row.getOrchestrator())
                    && (tlsCa == null || tlsCert == null || tlsKey == null)) {
                return null;
            }
            if (Boolean.FALSE.equals(row.getK8sUseInClusterSa()) && kubeconfig == null) {
                return null;
            }
            String taskKeyPlain = decryptOptional(row.getTaskTokenPrivateKeyEncrypted());
            String uploadKeyPlain = decryptOptional(row.getUploadCredentialPrivateKeyEncrypted());
            KeyPairMaterial taskKey = parseKeyPair(taskKeyPlain);
            KeyPairMaterial uploadKey = parseKeyPair(uploadKeyPlain);
            if (taskKey == null || uploadKey == null) {
                return null;
            }
            return new RunnerRuntimeConfig(
                    row.getOrchestrator(), row.getMaxConcurrent(), row.getReadyTimeoutSeconds(),
                    row.getSessionStartTimeoutSeconds(), row.getHeartbeatIntervalSeconds(),
                    row.getHeartbeatTimeoutSeconds(), row.getLeaseSeconds(), row.getSweepIntervalSeconds(),
                    row.getOrphanGraceSeconds(), row.getMaxFrameBytes(), row.getTaskTokenTtlSeconds(),
                    row.getUploadCredentialTtlSeconds(), row.getTokenIssuer(),
                    parseOrigins(row.getAllowedOrigins()), row.getRunnerWsUrl(), row.getRunnerApiBaseUrl(),
                    row.getRunnerImage(), row.getCpuLimit(), row.getMemoryLimitMb(), row.getPidsLimit(),
                    row.getDockerHost(), Boolean.TRUE.equals(row.getDockerTlsEnabled()), tlsCa, tlsCert, tlsKey,
                    row.getDockerRegistryUrl(), row.getDockerRegistryUsername(), registryPassword,
                    row.getK8sNamespace(), !Boolean.FALSE.equals(row.getK8sUseInClusterSa()), kubeconfig,
                    row.getK8sJobTtlSeconds(), taskKey.privateKey(), taskKey.publicKey(),
                    uploadKey.privateKey(), uploadKey.publicKey());
        } catch (RuntimeException ignored) {
            // 解密 / 解析异常不输出密文内容
            return null;
        }
    }

    /** 密文解密；明文为空返回 null，密钥缺失或解密失败同样返回 null。 */
    String decryptOptional(String cipherText) {
        if (cipherText == null || cipherText.isBlank()) {
            return null;
        }
        if (secretKey == null) {
            return null;
        }
        return SecretCryptoUtil.decrypt(secretKey, cipherText);
    }

    byte[] secretKey() {
        return secretKey;
    }

    private static boolean isStructurallyValid(AiRunnerConfig row) {
        if (!ORCHESTRATOR_DOCKER.equals(row.getOrchestrator())
                && !ORCHESTRATOR_KUBERNETES.equals(row.getOrchestrator())) {
            return false;
        }
        if (!isPositive(row.getMaxConcurrent()) || !isPositive(row.getReadyTimeoutSeconds())
                || !isPositive(row.getSessionStartTimeoutSeconds()) || !isPositive(row.getHeartbeatIntervalSeconds())
                || !isPositive(row.getHeartbeatTimeoutSeconds()) || !isPositive(row.getLeaseSeconds())
                || !isPositive(row.getSweepIntervalSeconds()) || !isPositive(row.getOrphanGraceSeconds())
                || !isPositive(row.getMaxFrameBytes()) || !isPositive(row.getTaskTokenTtlSeconds())
                || !isPositive(row.getUploadCredentialTtlSeconds()) || !isPositive(row.getMemoryLimitMb())
                || !isPositive(row.getPidsLimit()) || !isPositive(row.getK8sJobTtlSeconds())) {
            return false;
        }
        if (row.getCpuLimit() == null || !isValid(runtimeValidations(row))) {
            return false;
        }
        String dockerHost = row.getDockerHost() == null ? "" : row.getDockerHost();
        if (ORCHESTRATOR_DOCKER.equals(row.getOrchestrator())
                && (dockerHost.isBlank() || Boolean.TRUE.equals(row.getDockerTlsEnabled())
                && (row.getDockerTlsCaEncrypted() == null || row.getDockerTlsCertEncrypted() == null
                || row.getDockerTlsKeyEncrypted() == null))) {
            return false;
        }
        if (ORCHESTRATOR_KUBERNETES.equals(row.getOrchestrator())
                && (row.getK8sNamespace() == null || row.getK8sNamespace().isBlank())) {
            return false;
        }
        return true;
    }

    /**
     * 字段口径校验（管理端保存与运行时共用）：返回错误说明，通过时返回 null。
     * 不含敏感值，错误信息可安全展示与写审计。
     */
    public static String validateConfigFields(AiRunnerConfig row) {
        if (!ORCHESTRATOR_DOCKER.equals(row.getOrchestrator())
                && !ORCHESTRATOR_KUBERNETES.equals(row.getOrchestrator())) {
            return "编排器仅支持 docker / kubernetes";
        }
        String range = runtimeValidations(row);
        if (range != null) {
            return range;
        }
        if (row.getTokenIssuer() == null || row.getTokenIssuer().isBlank() || row.getTokenIssuer().length() > 200) {
            return "令牌签发方不能为空且不超过 200 字符";
        }
        String originsError = validateAllowedOrigins(parseOrigins(row.getAllowedOrigins()));
        if (originsError != null) {
            return originsError;
        }
        if (!isValidWsUrl(row.getRunnerWsUrl())) {
            return "Runner 通道地址须为合法的 ws:// 或 wss:// 地址";
        }
        if (!isValidHttpUrl(row.getRunnerApiBaseUrl())) {
            return "Runner API 基础地址须为合法的 http:// 或 https:// 地址";
        }
        if (row.getRunnerImage() == null || row.getRunnerImage().isBlank() || row.getRunnerImage().length() > 500) {
            return "Runner 镜像不能为空";
        }
        if (ORCHESTRATOR_DOCKER.equals(row.getOrchestrator())
                && (row.getDockerHost() == null || row.getDockerHost().isBlank())) {
            return "Docker 引擎地址不能为空";
        }
        if (ORCHESTRATOR_KUBERNETES.equals(row.getOrchestrator())
                && (row.getK8sNamespace() == null || row.getK8sNamespace().isBlank())) {
            return "Kubernetes 命名空间不能为空";
        }
        return null;
    }

    private static String runtimeValidations(AiRunnerConfig row) {
        if (!inRange(row.getMaxConcurrent(), 1, 50)) return "最大并发须在 1–50";
        if (!inRange(row.getReadyTimeoutSeconds(), 10, 300)) return "资源就绪超时须在 10–300 秒";
        if (!inRange(row.getSessionStartTimeoutSeconds(), 5, 60)) return "会话启动超时须在 5–60 秒";
        if (!inRange(row.getHeartbeatIntervalSeconds(), 5, 60)) return "心跳间隔须在 5–60 秒";
        if (!inRange(row.getHeartbeatTimeoutSeconds(), 5, 600)) return "心跳失活阈值须不超过 600 秒";
        if (row.getHeartbeatTimeoutSeconds() < 2 * row.getHeartbeatIntervalSeconds()) {
            return "心跳失活阈值须不小于 2 倍心跳间隔";
        }
        if (!inRange(row.getLeaseSeconds(), 5, 1800)) return "会话租约须不超过 1800 秒";
        if (row.getLeaseSeconds() < row.getHeartbeatTimeoutSeconds()) {
            return "会话租约须不小于心跳失活阈值";
        }
        if (!inRange(row.getSweepIntervalSeconds(), 5, 300)) return "清扫周期须在 5–300 秒";
        if (!inRange(row.getOrphanGraceSeconds(), 60, 86400)) return "孤儿宽限须在 60–86400 秒";
        if (!inRange(row.getMaxFrameBytes(), MIN_FRAME_BYTES, MAX_FRAME_BYTES)) return "单帧上限须在 256KB–8MB";
        if (!inRange(row.getTaskTokenTtlSeconds(), 30, 300)) return "任务令牌有效期须在 30–300 秒";
        if (!inRange(row.getUploadCredentialTtlSeconds(), 60, 600)) return "上传凭据有效期须在 60–600 秒";
        BigDecimal cpu = row.getCpuLimit();
        if (cpu == null || cpu.compareTo(new BigDecimal("0.1")) < 0 || cpu.compareTo(new BigDecimal("64")) > 0
                || cpu.scale() > 2) {
            return "CPU 上限须在 0.1–64 且最多两位小数";
        }
        if (!inRange(row.getMemoryLimitMb(), 128, 65536)) return "内存上限须在 128–65536 MB";
        if (!inRange(row.getPidsLimit(), 64, 4096)) return "PID 上限须在 64–4096";
        if (!inRange(row.getK8sJobTtlSeconds(), 60, 86400)) return "Job 完成清理保留时间须在 60–86400 秒";
        return null;
    }

    private static boolean isValid(String error) {
        return error == null;
    }

    public static String validateAllowedOrigins(List<String> origins) {
        if (origins == null) {
            return null;
        }
        for (String origin : origins) {
            if (origin == null || origin.isBlank()) {
                return "Origin 白名单不能包含空值";
            }
            if (!isExactOrigin(origin)) {
                return "Origin 白名单仅允许精确 origin（不支持通配或 null）";
            }
        }
        return null;
    }

    public static boolean isExactOrigin(String origin) {
        if ("*".equals(origin) || "null".equalsIgnoreCase(origin)) {
            return false;
        }
        try {
            URI uri = new URI(origin);
            if (uri.getScheme() == null || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null) {
                return false;
            }
            if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            String path = uri.getPath();
            return path == null || path.isEmpty() || "/".equals(path);
        } catch (URISyntaxException e) {
            return false;
        }
    }

    public static boolean isValidWsUrl(String url) {
        return isValidSchemeUrl(url, "ws", "wss");
    }

    public static boolean isValidHttpUrl(String url) {
        return isValidSchemeUrl(url, "http", "https");
    }

    private static boolean isValidSchemeUrl(String url, String... schemes) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = new URI(url.trim());
            if (uri.getScheme() == null || uri.getHost() == null) {
                return false;
            }
            for (String scheme : schemes) {
                if (scheme.equalsIgnoreCase(uri.getScheme())) {
                    return true;
                }
            }
            return false;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    public static List<String> parseOrigins(String allowedOrigins) {
        if (allowedOrigins == null || allowedOrigins.isBlank()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String part : allowedOrigins.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    public static String joinOrigins(List<String> origins) {
        if (origins == null || origins.isEmpty()) {
            return null;
        }
        return origins.stream().map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.joining(","));
    }

    static PrivateKey parseEd25519PrivateKey(String base64Pkcs8) {
        if (base64Pkcs8 == null || base64Pkcs8.isBlank()) {
            return null;
        }
        try {
            byte[] encoded = Base64.getDecoder().decode(base64Pkcs8.trim());
            return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(encoded));
        } catch (GeneralSecurityException | IllegalArgumentException ignored) {
            return null;
        }
    }

    /** 从私钥派生 Ed25519 公钥用于验签（数据库仅存私钥密文，不额外存公钥）。 */
    static KeyPairMaterial parseKeyPair(String base64Pkcs8) {
        PrivateKey privateKey = parseEd25519PrivateKey(base64Pkcs8);
        if (privateKey == null) {
            return null;
        }
        try {
            byte[] seed = ((java.security.interfaces.EdECPrivateKey) privateKey).getBytes().orElse(null);
            if (seed == null) {
                return null;
            }
            org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters parameters =
                    new org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters(seed, 0);
            // BC 的 getEncoded() 是 32 字节裸公钥，需转成 X.509 SubjectPublicKeyInfo DER 才能被 KeyFactory 解析
            byte[] publicEncoded = org.bouncycastle.crypto.util.SubjectPublicKeyInfoFactory
                    .createSubjectPublicKeyInfo(parameters.generatePublicKey()).getEncoded();
            PublicKey publicKey = KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(publicEncoded));
            return new KeyPairMaterial(privateKey, publicKey);
        } catch (GeneralSecurityException | java.io.IOException | RuntimeException ignored) {
            return null;
        }
    }

    record KeyPairMaterial(PrivateKey privateKey, PublicKey publicKey) {
    }

    private static boolean isPositive(Integer value) {
        return value != null && value > 0;
    }

    private static boolean inRange(Integer value, int min, int max) {
        return value != null && value >= min && value <= max;
    }

    private record Cached(long expiresAt, RunnerRuntimeConfig value) {
    }

    /** 供单测 / 管理端构造默认行使用：默认值严格对齐 2.1.6。 */
    public static AiRunnerConfig defaultRow() {
        AiRunnerConfig row = new AiRunnerConfig();
        row.setOrchestrator(ORCHESTRATOR_DOCKER);
        row.setMaxConcurrent(4);
        row.setReadyTimeoutSeconds(60);
        row.setSessionStartTimeoutSeconds(10);
        row.setHeartbeatIntervalSeconds(15);
        row.setHeartbeatTimeoutSeconds(60);
        row.setLeaseSeconds(120);
        row.setSweepIntervalSeconds(15);
        row.setOrphanGraceSeconds(600);
        row.setMaxFrameBytes(524288);
        row.setTaskTokenTtlSeconds(300);
        row.setUploadCredentialTtlSeconds(600);
        row.setTokenIssuer("robotest");
        row.setRunnerWsUrl("");
        row.setRunnerApiBaseUrl("");
        row.setRunnerImage("");
        row.setCpuLimit(new BigDecimal("1.00"));
        row.setMemoryLimitMb(1024);
        row.setPidsLimit(256);
        row.setDockerTlsEnabled(false);
        row.setK8sUseInClusterSa(true);
        row.setK8sJobTtlSeconds(3600);
        return row;
    }
}

