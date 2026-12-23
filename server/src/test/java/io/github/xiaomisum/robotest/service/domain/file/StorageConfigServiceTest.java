package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.entity.file.StorageConfig;
import io.github.xiaomisum.robotest.repository.file.StorageConfigMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import xyz.migoo.framework.common.exception.ServiceException;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

/**
 * 存储配置运行时读取（文件管理详设 3.1）：数据库唯一来源、短 TTL 缓存、密文解密、fail-closed。
 */
@ExtendWith(MockitoExtension.class)
class StorageConfigServiceTest {

    private static final byte[] KEY = Base64.getDecoder().decode(
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes()));

    @Mock
    private StorageConfigMapper configMapper;

    private StorageConfigService service;

    @BeforeEach
    void setUp() {
        service = new StorageConfigService(KEY, 30_000L);
        ReflectionTestUtils.setField(service, "configMapper", configMapper);
    }

    private StorageConfig row() {
        StorageConfig row = new StorageConfig();
        row.setEndpoint("http://localhost:9000");
        row.setPublicEndpoint("http://host.docker.internal:9000");
        row.setAccessKey("robotest");
        row.setSecretKeyEncrypted(SecretCryptoUtil.encrypt(KEY, "robotest-dev-secret"));
        row.setBucket("robotest");
        row.setPresignTtlSeconds(900);
        return row;
    }

    @Test
    void current_returnsDecryptedRuntimeConfig() {
        when(configMapper.selectSingleton()).thenReturn(row());

        StorageConfigService.StorageRuntimeConfig cfg = service.current();

        assertEquals("http://localhost:9000", cfg.endpoint());
        assertEquals("http://host.docker.internal:9000", cfg.publicEndpoint());
        assertEquals("robotest", cfg.accessKey());
        assertEquals("robotest-dev-secret", cfg.secretKey());
        assertEquals("robotest", cfg.bucket());
        assertEquals(900, cfg.presignTtlSeconds());
    }

    @Test
    void currentOrNull_missingRow_returnsNull() {
        when(configMapper.selectSingleton()).thenReturn(null);

        assertNull(service.currentOrNull());
    }

    @Test
    void current_missingRow_throwsFailClosed() {
        when(configMapper.selectSingleton()).thenReturn(null);

        assertThrows(ServiceException.class, () -> service.current());
    }

    @Test
    void currentOrNull_undecryptableSecret_failClosed() {
        StorageConfig row = row();
        row.setSecretKeyEncrypted("not-a-valid-ciphertext");
        when(configMapper.selectSingleton()).thenReturn(row);

        assertNull(service.currentOrNull());
    }

    @Test
    void currentOrNull_invalidEndpoint_failClosed() {
        StorageConfig row = row();
        row.setEndpoint("not-a-url");
        when(configMapper.selectSingleton()).thenReturn(row);

        assertNull(service.currentOrNull());
    }

    @Test
    void currentOrNull_blankPublicEndpoint_returnsNullPublicEndpoint() {
        StorageConfig row = row();
        row.setPublicEndpoint("   ");
        when(configMapper.selectSingleton()).thenReturn(row);

        StorageConfigService.StorageRuntimeConfig cfg = service.currentOrNull();
        assertNotNull(cfg);
        assertNull(cfg.publicEndpoint());
    }

    @Test
    void validateFields_rejectsMissingSecret() {
        StorageConfig row = row();
        row.setSecretKeyEncrypted(null);

        assertEquals("Secret Key 不能为空", StorageConfigService.validateFields(row));
    }

    @Test
    void validateFields_rejectsOutOfRangeTtl() {
        StorageConfig row = row();
        row.setPresignTtlSeconds(0);

        assertEquals("签名有效期须在 1–86400 秒", StorageConfigService.validateFields(row));
    }

    @Test
    void validateFields_passesForValidRow() {
        assertNull(StorageConfigService.validateFields(row()));
    }
}
