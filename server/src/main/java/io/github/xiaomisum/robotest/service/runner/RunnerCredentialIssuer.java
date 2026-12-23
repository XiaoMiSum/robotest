package io.github.xiaomisum.robotest.service.runner;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import xyz.migoo.framework.common.util.JsonUtils;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 一次性任务令牌与截图上传凭据签发 / 验签（Runner 详设 3.3.1、3.3.2）。
 * <p>两把 Ed25519 私钥独立加密存库（首次保存自动生成），签名在内存完成，令牌原文不写日志；
 * jti 原子消费与当前会话上传凭据跟踪为 V1 单节点内存态。
 */
@Component
public class RunnerCredentialIssuer {

    public static final String TASK_TOKEN_TYPE = "robotest-runner-task+jwt";
    public static final String TASK_TOKEN_AUDIENCE = "robotest-runner-task";
    public static final String UPLOAD_TOKEN_TYPE = "robotest-runner-upload+jwt";
    public static final String UPLOAD_TOKEN_AUDIENCE = "robotest-file-upload";
    public static final String UPLOAD_PURPOSE_SCREENSHOT = "runner-screenshot";

    private final ConcurrentHashMap<String, Long> consumedJtis = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ActiveUpload> activeUploads = new ConcurrentHashMap<>();

    /** 生成新的 Ed25519 密钥对，返回 Base64(PKCS8 私钥) 与 Base64(X509 公钥) 便于测试。 */
    public static String[] generateEd25519KeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
            KeyPair pair = generator.generateKeyPair();
            return new String[]{
                    Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()),
                    Base64.getEncoder().encodeToString(pair.getPublic().getEncoded())
            };
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 key generation failed", e);
        }
    }

    public String issueTaskToken(RunnerRuntimeConfig config, UUID taskId, UUID executionId,
                                 UUID jobId, UUID ownerId) {
        long now = Instant.now().getEpochSecond();
        int ttl = Math.min(Math.max(config.taskTokenTtlSeconds(), 1), 300);
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "EdDSA");
        header.put("typ", TASK_TOKEN_TYPE);
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", config.tokenIssuer());
        claims.put("aud", TASK_TOKEN_AUDIENCE);
        claims.put("iat", now);
        claims.put("exp", now + ttl);
        claims.put("taskId", taskId.toString());
        claims.put("executionId", executionId.toString());
        claims.put("jobId", jobId.toString());
        claims.put("ownerId", ownerId == null ? null : ownerId.toString());
        claims.put("jti", UUID.randomUUID().toString());
        return sign(config.taskTokenPrivateKey(), header, claims);
    }

    public UploadCredential issueUploadCredential(RunnerRuntimeConfig config, UUID taskId, UUID executionId,
                                                  UUID jobId, UUID sessionId) {
        long now = Instant.now().getEpochSecond();
        int ttl = Math.min(Math.max(config.uploadCredentialTtlSeconds(), 1), 600);
        String jti = UUID.randomUUID().toString();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "EdDSA");
        header.put("typ", UPLOAD_TOKEN_TYPE);
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", config.tokenIssuer());
        claims.put("aud", UPLOAD_TOKEN_AUDIENCE);
        claims.put("iat", now);
        claims.put("exp", now + ttl);
        claims.put("taskId", taskId.toString());
        claims.put("executionId", executionId.toString());
        claims.put("jobId", jobId.toString());
        claims.put("sessionId", sessionId.toString());
        claims.put("purpose", UPLOAD_PURPOSE_SCREENSHOT);
        claims.put("jti", jti);
        String token = sign(config.uploadCredentialPrivateKey(), header, claims);
        activeUploads.put(sessionId.toString(), new ActiveUpload(jti, now + ttl));
        return new UploadCredential(token, now + ttl);
    }

    /** 仅验签与声明校验，不消费 jti；调用方核对状态后再调用 {@link #consumeTaskToken}。 */
    public TaskTokenClaims verifyTaskToken(RunnerRuntimeConfig config, String token) {
        VerifiedJws verified = verify(config, config.taskTokenPublicKey(), token, TASK_TOKEN_TYPE,
                TASK_TOKEN_AUDIENCE, 300);
        if (verified == null) {
            return null;
        }
        JsonNode claims = verified.claims();
        String jti = text(claims, "jti");
        if (jti == null) {
            return null;
        }
        UUID taskId = uuid(claims, "taskId");
        UUID executionId = uuid(claims, "executionId");
        UUID jobId = uuid(claims, "jobId");
        String ownerText = text(claims, "ownerId");
        UUID ownerId = ownerText == null ? null : parseUuid(ownerText);
        if (taskId == null || executionId == null || jobId == null) {
            return null;
        }
        return new TaskTokenClaims(taskId, executionId, jobId, ownerId, jti, verified.iat(), verified.exp());
    }

    /** 原子消费 jti；重放返回 false。 */
    public boolean consumeTaskToken(TaskTokenClaims claims) {
        if (claims == null || claims.jti() == null) {
            return false;
        }
        long now = Instant.now().getEpochSecond();
        pruneConsumed(now);
        return consumedJtis.putIfAbsent(claims.jti(), claims.exp()) == null;
    }

    /** 核验任务令牌签名与声明后原子消费 jti；无效、过期、重放均返回 null。 */
    public TaskTokenClaims verifyAndConsumeTaskToken(RunnerRuntimeConfig config, String token) {
        TaskTokenClaims claims = verifyTaskToken(config, token);
        return claims != null && consumeTaskToken(claims) ? claims : null;
    }

    /** 核验截图上传凭据：仅接受当前会话最新签发且未过期的凭据。 */
    public UploadClaims verifyUploadCredential(String token) {
        RunnerRuntimeConfig config;
        try {
            config = configServiceCurrent();
        } catch (RuntimeException e) {
            return null;
        }
        if (config == null) {
            return null;
        }
        VerifiedJws verified = verify(config, config.uploadCredentialPublicKey(), token, UPLOAD_TOKEN_TYPE,
                UPLOAD_TOKEN_AUDIENCE, 600);
        if (verified == null) {
            return null;
        }
        JsonNode claims = verified.claims();
        if (!UPLOAD_PURPOSE_SCREENSHOT.equals(text(claims, "purpose"))) {
            return null;
        }
        UUID taskId = uuid(claims, "taskId");
        UUID executionId = uuid(claims, "executionId");
        UUID jobId = uuid(claims, "jobId");
        UUID sessionId = uuid(claims, "sessionId");
        String jti = text(claims, "jti");
        if (taskId == null || executionId == null || jobId == null || sessionId == null || jti == null) {
            return null;
        }
        ActiveUpload active = activeUploads.get(sessionId.toString());
        if (active == null || !active.jti().equals(jti) || active.expiresAt() <= Instant.now().getEpochSecond()) {
            return null;
        }
        return new UploadClaims(taskId, executionId, jobId, sessionId, jti, verified.exp());
    }

    public void invalidateSession(String sessionId) {
        if (sessionId != null) {
            activeUploads.remove(sessionId);
        }
    }

    /** 注入配置服务（避免在此处直接持有 Mapper）；由 Spring 注入。 */
    private AiRunnerConfigService configService;

    @org.springframework.beans.factory.annotation.Autowired
    public void setConfigService(AiRunnerConfigService configService) {
        this.configService = configService;
    }

    private RunnerRuntimeConfig configServiceCurrent() {
        return configService == null ? null : configService.currentOrNull();
    }

    private String sign(PrivateKey key, Map<String, Object> header, Map<String, Object> claims) {
        String headerEncoded = encode(JsonUtils.toJsonString(header).getBytes(StandardCharsets.UTF_8));
        String claimsEncoded = encode(JsonUtils.toJsonString(claims).getBytes(StandardCharsets.UTF_8));
        String signingInput = headerEncoded + "." + claimsEncoded;
        try {
            Signature signature = Signature.getInstance("Ed25519");
            signature.initSign(key);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + encode(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Runner token signing failed");
        }
    }

    private static VerifiedJws verify(RunnerRuntimeConfig config, PublicKey publicKey, String token,
                                      String expectedTyp, String expectedAud, int maxTtl) {
        if (token == null || token.isBlank() || publicKey == null) {
            return null;
        }
        // 统一只支持 EdDSA 紧凑 JWS 三段结构
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        try {
            byte[] headerBytes = Base64.getUrlDecoder().decode(parts[0]);
            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            byte[] signatureBytes = Base64.getUrlDecoder().decode(parts[2]);
            JsonNode header = JsonUtils.toJSON(new String(headerBytes, StandardCharsets.UTF_8));
            if (!"EdDSA".equals(text(header, "alg")) || !expectedTyp.equals(text(header, "typ"))) {
                return null;
            }
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey);
            verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!verifier.verify(signatureBytes)) {
                return null;
            }
            JsonNode claims = JsonUtils.toJSON(new String(payloadBytes, StandardCharsets.UTF_8));
            if (!expectedAud.equals(text(claims, "aud"))) {
                return null;
            }
            if (config.tokenIssuer() == null || !config.tokenIssuer().equals(text(claims, "iss"))) {
                return null;
            }
            long iat = longValue(claims.get("iat"));
            long exp = longValue(claims.get("exp"));
            long now = Instant.now().getEpochSecond();
            if (iat <= 0 || exp <= iat || exp - iat > maxTtl || now >= exp) {
                return null;
            }
            return new VerifiedJws(claims, iat, exp);
        } catch (GeneralSecurityException | RuntimeException ignored) {
            return null;
        }
    }

    /** 读取 JWS 头部 typ（不验签，仅用于把上传凭据与用户 access token 分流）；非法返回 null。 */
    public String tokenType(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        try {
            byte[] headerBytes = Base64.getUrlDecoder().decode(parts[0]);
            JsonNode header = JsonUtils.toJSON(new String(headerBytes, StandardCharsets.UTF_8));
            return text(header, "typ");
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private void pruneConsumed(long now) {
        if (consumedJtis.size() > 4096) {
            consumedJtis.entrySet().removeIf(entry -> entry.getValue() <= now);
        }
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.has(field)) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isString() || value.asString().isBlank()) {
            return null;
        }
        return value.asString();
    }

    private static UUID uuid(JsonNode node, String field) {
        return parseUuid(text(node, field));
    }

    private static UUID parseUuid(String value) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static long longValue(JsonNode value) {
        if (value == null || !value.isIntegralNumber()) {
            return 0;
        }
        return value.asLong();
    }

    /**
     * 构造用于验签的配置快照（单测 / 静态检查辅助）：给定私钥与 issuer 生成公钥。
     */
    public static PublicKey publicKeyOf(String base64Pkcs8HyphenPrivateKey) {
        PrivateKey privateKey = AiRunnerConfigService.parseEd25519PrivateKey(base64Pkcs8HyphenPrivateKey);
        if (privateKey == null) {
            return null;
        }
        byte[] seed = ((java.security.interfaces.EdECPrivateKey) privateKey).getBytes().orElse(null);
        if (seed == null) {
            return null;
        }
        org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters parameters =
                new org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters(seed, 0);
        try {
            // BC 的 getEncoded() 是 32 字节裸公钥，需转成 X.509 SubjectPublicKeyInfo DER 才能被 KeyFactory 解析
            byte[] publicEncoded = org.bouncycastle.crypto.util.SubjectPublicKeyInfoFactory
                    .createSubjectPublicKeyInfo(parameters.generatePublicKey()).getEncoded();
            return KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(publicEncoded));
        } catch (GeneralSecurityException | java.io.IOException e) {
            return null;
        }
    }

    public record UploadCredential(String token, long expiresAt) {
        @Override
        public String toString() {
            return "UploadCredential{expiresAt=" + expiresAt + "}";
        }
    }

    public record TaskTokenClaims(UUID taskId, UUID executionId, UUID jobId, UUID ownerId, String jti,
                                  long iat, long exp) {
    }

    public record UploadClaims(UUID taskId, UUID executionId, UUID jobId, UUID sessionId, String jti, long exp) {
    }

    private record ActiveUpload(String jti, long expiresAt) {
    }

    private record VerifiedJws(JsonNode claims, long iat, long exp) {
    }
}


