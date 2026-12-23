package io.github.xiaomisum.robotest.service.domain.file;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.github.xiaomisum.robotest.framework.audit.AuditLogWriter;
import io.github.xiaomisum.robotest.framework.audit.ClientIpResolver;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.model.dto.request.file.StorageConfigUpdateReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.StorageConfigRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.StorageConfigTestRespDTO;
import io.github.xiaomisum.robotest.model.entity.admin.AuditLog;
import io.github.xiaomisum.robotest.model.entity.file.StorageConfig;
import io.github.xiaomisum.robotest.repository.file.StorageConfigMapper;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 对象存储配置管理（文件管理详设 3.1）：单例保存、字段校验、密文处理、只读连接测试与审计
 * （审计仅记变更摘要与结果，不含任何明文 / 密文）。
 */
@Component
public class StorageConfigAdminService {

    private static final String OPERATION_UPDATE = "update";
    private static final String OPERATION_TEST = "test";
    private static final String ENTITY_TYPE = "storage_config";
    private static final long HEALTH_CACHE_TTL_MILLIS = 10_000L;
    private static final int TEST_MSG_MAX_LENGTH = 300;

    @Resource
    private StorageConfigMapper configMapper;
    @Resource
    private StorageConfigService configService;
    @Resource
    private S3StorageService storageService;
    @Resource
    private AuditLogWriter auditLogWriter;
    @Resource
    private ClientIpResolver clientIpResolver;

    private volatile HealthCache healthCache;

    /** 查询配置与连接状态。 */
    public StorageConfigRespDTO get() {
        StorageConfig row = configMapper.selectSingleton();
        StorageConfigService.StorageRuntimeConfig runtime = configService.currentOrNull();
        boolean configured = runtime != null;
        boolean available = configured && isAvailable(runtime);
        return toResp(row, configured, available);
    }

    /** 保存配置（单例创建或部分更新，C11）；成功后立即失效运行时缓存。 */
    @Transactional(rollbackFor = Exception.class)
    public StorageConfigRespDTO update(StorageConfigUpdateReqDTO req, LoginUser loginUser,
                                       HttpServletRequest request) {
        if (configService.secretKeyBytes() == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.STORAGE_CONFIG_INVALID, "业务加密主密钥未配置，无法保存存储配置");
        }
        if (req == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.STORAGE_CONFIG_INVALID, "配置不能为空");
        }
        StorageConfig existing = configMapper.selectSingleton();
        StorageConfig merged = existing == null ? defaultRow() : copyOf(existing);
        Map<String, Object> changes = new LinkedHashMap<>();

        if (req.getEndpoint() != null) {
            merged.setEndpoint(req.getEndpoint().trim());
            changes.put("endpoint", merged.getEndpoint());
        }
        if (req.getPublicEndpoint() != null) {
            String publicEndpoint = req.getPublicEndpoint().trim();
            merged.setPublicEndpoint(publicEndpoint.isEmpty() ? null : publicEndpoint);
            changes.put("publicEndpoint", merged.getPublicEndpoint());
        }
        if (req.getAccessKey() != null) {
            merged.setAccessKey(req.getAccessKey().trim());
            changes.put("accessKey", merged.getAccessKey());
        }
        if (req.getBucket() != null) {
            merged.setBucket(req.getBucket().trim());
            changes.put("bucket", merged.getBucket());
        }
        if (req.getPresignTtlSeconds() != null) {
            merged.setPresignTtlSeconds(req.getPresignTtlSeconds());
            changes.put("presignTtlSeconds", merged.getPresignTtlSeconds());
        }
        if (req.getSecretKey() != null && !req.getSecretKey().isBlank()) {
            merged.setSecretKeyEncrypted(configService.encryptSecret(req.getSecretKey()));
            changes.put("secretKey", "已替换");
        }

        String error = StorageConfigService.validateFields(merged);
        if (error != null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.STORAGE_CONFIG_INVALID, error);
        }

        if (existing == null) {
            merged.setUpdatedBy(loginUser == null ? null : loginUser.getId());
            configMapper.insert(merged);
        } else {
            updateChangedFields(existing, merged, req, loginUser);
        }
        configService.invalidate();
        healthCache = null;

        UUID entityId = existing == null ? merged.getId() : existing.getId();
        writeAudit(OPERATION_UPDATE, entityId, loginUser, request, changes);
        return get();
    }

    /** 连接测试：使用已保存配置只读探活，不修改配置；成功 / 失败均记审计。 */
    public StorageConfigTestRespDTO test(LoginUser loginUser, HttpServletRequest request) {
        StorageConfigService.StorageRuntimeConfig runtime = configService.currentOrNull();
        if (runtime == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.STORAGE_CONFIG_INVALID, "配置缺失或无效，无法测试");
        }
        Map<String, Object> auditChanges = new LinkedHashMap<>();
        long start = System.currentTimeMillis();
        try {
            storageService.testConnection();
        } catch (RuntimeException e) {
            String reason = sanitizeMessage(e.getMessage());
            auditChanges.put("success", false);
            auditChanges.put("reason", reason);
            writeAudit(OPERATION_TEST, configIdOrNull(), loginUser, request, auditChanges);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.STORAGE_CONNECTION_TEST_FAILED, reason);
        }
        long latencyMs = System.currentTimeMillis() - start;
        healthCache = new HealthCache(System.currentTimeMillis() + HEALTH_CACHE_TTL_MILLIS, fingerprint(runtime), true);
        auditChanges.put("success", true);
        auditChanges.put("latencyMs", latencyMs);
        writeAudit(OPERATION_TEST, configIdOrNull(), loginUser, request, auditChanges);
        StorageConfigTestRespDTO resp = new StorageConfigTestRespDTO();
        resp.setSuccess(true);
        resp.setLatencyMs((int) latencyMs);
        resp.setMsg("ok");
        return resp;
    }

    private void updateChangedFields(StorageConfig existing, StorageConfig merged, StorageConfigUpdateReqDTO req,
                                     LoginUser loginUser) {
        LambdaUpdateWrapper<StorageConfig> wrapper = new LambdaUpdateWrapper<StorageConfig>()
                .eq(StorageConfig::getId, existing.getId())
                .set(StorageConfig::getUpdatedAt, LocalDateTime.now());
        if (loginUser != null && loginUser.getId() != null) {
            wrapper.set(StorageConfig::getUpdatedBy, loginUser.getId());
        }
        boolean any = false;
        if (req.getEndpoint() != null) {
            wrapper.set(StorageConfig::getEndpoint, merged.getEndpoint());
            any = true;
        }
        if (req.getPublicEndpoint() != null) {
            // 允许显式清空为 null（回退 endpoint）
            wrapper.set(StorageConfig::getPublicEndpoint, merged.getPublicEndpoint());
            any = true;
        }
        if (req.getAccessKey() != null) {
            wrapper.set(StorageConfig::getAccessKey, merged.getAccessKey());
            any = true;
        }
        if (req.getBucket() != null) {
            wrapper.set(StorageConfig::getBucket, merged.getBucket());
            any = true;
        }
        if (req.getPresignTtlSeconds() != null) {
            wrapper.set(StorageConfig::getPresignTtlSeconds, merged.getPresignTtlSeconds());
            any = true;
        }
        if (req.getSecretKey() != null && !req.getSecretKey().isBlank()) {
            wrapper.set(StorageConfig::getSecretKeyEncrypted, merged.getSecretKeyEncrypted());
            any = true;
        }
        if (!any) {
            wrapper.set(StorageConfig::getUpdatedBy, merged.getUpdatedBy());
        }
        configMapper.update(null, wrapper);
    }

    private boolean isAvailable(StorageConfigService.StorageRuntimeConfig runtime) {
        long now = System.currentTimeMillis();
        String fingerprint = fingerprint(runtime);
        HealthCache cache = healthCache;
        if (cache != null && cache.expiresAt() > now && cache.fingerprint().equals(fingerprint)) {
            return cache.available();
        }
        boolean ok;
        try {
            storageService.testConnection();
            ok = true;
        } catch (RuntimeException e) {
            ok = false;
        }
        healthCache = new HealthCache(now + HEALTH_CACHE_TTL_MILLIS, fingerprint, ok);
        return ok;
    }

    private StorageConfigRespDTO toResp(StorageConfig row, boolean configured, boolean available) {
        StorageConfig view = row == null ? defaultRow() : row;
        StorageConfigRespDTO dto = new StorageConfigRespDTO();
        dto.setConfigured(configured);
        dto.setAvailable(available);
        dto.setEndpoint(view.getEndpoint());
        dto.setPublicEndpoint(view.getPublicEndpoint());
        dto.setAccessKey(view.getAccessKey());
        dto.setBucket(view.getBucket());
        dto.setPresignTtlSeconds(view.getPresignTtlSeconds());
        dto.setSecretConfigured(row != null && row.getSecretKeyEncrypted() != null
                && !row.getSecretKeyEncrypted().isBlank());
        dto.setUpdatedAt(row == null || row.getUpdatedAt() == null ? null : row.getUpdatedAt().toString());
        return dto;
    }

    private UUID configIdOrNull() {
        StorageConfig row = configMapper.selectSingleton();
        return row == null ? null : row.getId();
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

    private static String fingerprint(StorageConfigService.StorageRuntimeConfig config) {
        return config.endpoint() + "|" + config.publicEndpoint() + "|" + config.accessKey() + "|"
                + config.bucket() + "|" + config.presignTtlSeconds();
    }

    private static String sanitizeMessage(String message) {
        if (message == null || message.isBlank()) {
            return "对象存储不可达";
        }
        String singleLine = message.replaceAll("[\\r\\n]+", " ").trim();
        return singleLine.length() <= TEST_MSG_MAX_LENGTH
                ? singleLine : singleLine.substring(0, TEST_MSG_MAX_LENGTH);
    }

    private static StorageConfig copyOf(StorageConfig source) {
        StorageConfig copy = new StorageConfig();
        copy.setId(source.getId());
        copy.setEndpoint(source.getEndpoint());
        copy.setPublicEndpoint(source.getPublicEndpoint());
        copy.setAccessKey(source.getAccessKey());
        copy.setSecretKeyEncrypted(source.getSecretKeyEncrypted());
        copy.setBucket(source.getBucket());
        copy.setPresignTtlSeconds(source.getPresignTtlSeconds());
        copy.setUpdatedBy(source.getUpdatedBy());
        return copy;
    }

    /** 默认行（未配置时的初始表单值）。 */
    private static StorageConfig defaultRow() {
        StorageConfig row = new StorageConfig();
        row.setEndpoint("http://localhost:9000");
        row.setPublicEndpoint(null);
        row.setAccessKey("robotest");
        row.setBucket("robotest");
        row.setPresignTtlSeconds(900);
        return row;
    }

    private record HealthCache(long expiresAt, String fingerprint, boolean available) {
    }
}
