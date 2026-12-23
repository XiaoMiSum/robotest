package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.entity.file.StorageConfig;
import io.github.xiaomisum.robotest.repository.file.StorageConfigMapper;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * 对象存储运行时配置读取（文件管理详设 3.1）：数据库唯一来源，短 TTL 缓存（≤30s），保存后失效；
 * 行缺失 / 字段非法 / 密文解密失败一律 fail-closed（STORAGE_CONFIG_INVALID）。
 */
@Component
public class StorageConfigService {

    public static final int MIN_PRESIGN_TTL = 1;
    public static final int MAX_PRESIGN_TTL = 86400;
    private static final long CACHE_TTL_MILLIS = 30_000L;

    @Resource
    private StorageConfigMapper configMapper;

    private final byte[] secretKey;
    private final long cacheTtlMillis;
    private volatile Cached cached;

    @Autowired
    public StorageConfigService(@Value("${robotest.env.secret-key:}") String base64SecretKey) {
        this(SecretCryptoUtil.parseKey(base64SecretKey), CACHE_TTL_MILLIS);
    }

    /** 测试构造：直接注入已解析密钥与自定义缓存 TTL。 */
    public StorageConfigService(byte[] secretKey, long cacheTtlMillis) {
        this.secretKey = secretKey;
        this.cacheTtlMillis = cacheTtlMillis;
    }

    /** 运行时快照；未配置 / 不完整 / 解密失败按对象存储不可用 fail-closed。 */
    public StorageRuntimeConfig current() {
        StorageRuntimeConfig value = currentOrNull();
        if (value == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.STORAGE_CONFIG_INVALID);
        }
        return value;
    }

    /** 运行时快照（可空）：供管理端查询 configured / available。 */
    public StorageRuntimeConfig currentOrNull() {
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
            StorageRuntimeConfig loaded = loadFromDatabase();
            cached = new Cached(now + cacheTtlMillis, loaded);
            return loaded;
        }
    }

    /** 保存配置后立即失效缓存，新签发的地址即时使用新参数。 */
    public void invalidate() {
        cached = null;
    }

    byte[] secretKeyBytes() {
        return secretKey;
    }

    /** 加密 Secret Key；主密钥缺失时上层应先拦截。 */
    public String encryptSecret(String plainText) {
        return SecretCryptoUtil.encrypt(secretKey, plainText);
    }

    /** 密文解密；明文为空返回 null，密钥缺失或解密失败同样返回 null。 */
    String decryptOptional(String cipherText) {
        if (cipherText == null || cipherText.isBlank() || secretKey == null) {
            return null;
        }
        return SecretCryptoUtil.decrypt(secretKey, cipherText);
    }

    private StorageRuntimeConfig loadFromDatabase() {
        StorageConfig row = configMapper.selectSingleton();
        if (row == null || !isStructurallyValid(row)) {
            return null;
        }
        String secret = decryptOptional(row.getSecretKeyEncrypted());
        if (row.getSecretKeyEncrypted() != null && secret == null) {
            // 密文存在但解不开（密钥轮换 / 损坏）按未配置处理，避免带病签发
            return null;
        }
        return new StorageRuntimeConfig(
                row.getEndpoint().trim(),
                trimToNull(row.getPublicEndpoint()),
                row.getAccessKey().trim(),
                secret == null ? "" : secret,
                row.getBucket().trim(),
                row.getPresignTtlSeconds());
    }

    static boolean isStructurallyValid(StorageConfig row) {
        if (row == null) {
            return false;
        }
        if (!isHttpUrl(row.getEndpoint()) || !isBlankOrHttpUrl(row.getPublicEndpoint())) {
            return false;
        }
        if (isBlank(row.getAccessKey()) || isBlank(row.getBucket())) {
            return false;
        }
        return inRange(row.getPresignTtlSeconds(), MIN_PRESIGN_TTL, MAX_PRESIGN_TTL);
    }

    /**
     * 字段口径校验（管理端保存与运行时共用）：返回错误说明，通过时返回 null。
     * 不含敏感值，错误信息可安全展示与写审计。
     */
    public static String validateFields(StorageConfig row) {
        if (row == null) {
            return "配置不能为空";
        }
        if (!isHttpUrl(row.getEndpoint())) {
            return "服务端访问地址须为合法的 http:// 或 https:// 地址";
        }
        if (!isBlankOrHttpUrl(row.getPublicEndpoint())) {
            return "签名地址须为空或合法的 http:// / https:// 地址";
        }
        if (isBlank(row.getAccessKey()) || tooLong(row.getAccessKey(), 255)) {
            return "Access Key 不能为空且不超过 255 字符";
        }
        if (isBlank(row.getBucket()) || tooLong(row.getBucket(), 255)) {
            return "Bucket 不能为空且不超过 255 字符";
        }
        if (isBlank(row.getSecretKeyEncrypted())) {
            return "Secret Key 不能为空";
        }
        if (!inRange(row.getPresignTtlSeconds(), MIN_PRESIGN_TTL, MAX_PRESIGN_TTL)) {
            return "签名有效期须在 1–86400 秒";
        }
        return null;
    }

    static boolean isHttpUrl(String url) {
        return isSchemeUrl(url, "http", "https");
    }

    private static boolean isBlankOrHttpUrl(String url) {
        return isBlank(url) || isSchemeUrl(url, "http", "https");
    }

    private static boolean isSchemeUrl(String url, String... schemes) {
        if (isBlank(url)) {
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

    private static boolean inRange(Integer value, int min, int max) {
        return value != null && value >= min && value <= max;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean tooLong(String value, int max) {
        return value != null && value.length() > max;
    }

    private static String trimToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private record Cached(long expiresAt, StorageRuntimeConfig value) {
    }

    /** 运行时使用的对象存储连接快照；publicEndpoint 为空表示回退 endpoint。 */
    public record StorageRuntimeConfig(String endpoint, String publicEndpoint, String accessKey,
                                       String secretKey, String bucket, int presignTtlSeconds) {
    }
}
