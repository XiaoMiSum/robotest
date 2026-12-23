package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.framework.audit.AuditLogWriter;
import io.github.xiaomisum.robotest.framework.audit.ClientIpResolver;
import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.dto.request.file.StorageConfigUpdateReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.StorageConfigTestRespDTO;
import io.github.xiaomisum.robotest.model.entity.file.StorageConfig;
import io.github.xiaomisum.robotest.repository.file.StorageConfigMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import xyz.migoo.framework.common.exception.ServiceException;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 存储配置管理（文件管理详设 3.1）：密文加密落库、字段校验、连接测试与审计。
 */
@ExtendWith(MockitoExtension.class)
class StorageConfigAdminServiceTest {

    private static final byte[] KEY = Base64.getDecoder().decode(
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes()));

    @Mock
    private StorageConfigMapper configMapper;
    @Mock
    private S3StorageService storageService;
    @Mock
    private AuditLogWriter auditLogWriter;
    @Mock
    private ClientIpResolver clientIpResolver;

    private StorageConfigService configService;
    private StorageConfigAdminService adminService;

    @BeforeEach
    void setUp() {
        configService = new StorageConfigService(KEY, 30_000L);
        ReflectionTestUtils.setField(configService, "configMapper", configMapper);

        adminService = new StorageConfigAdminService();
        ReflectionTestUtils.setField(adminService, "configMapper", configMapper);
        ReflectionTestUtils.setField(adminService, "configService", configService);
        ReflectionTestUtils.setField(adminService, "storageService", storageService);
        ReflectionTestUtils.setField(adminService, "auditLogWriter", auditLogWriter);
        ReflectionTestUtils.setField(adminService, "clientIpResolver", clientIpResolver);
    }

    private StorageConfig validRow() {
        StorageConfig row = new StorageConfig();
        row.setEndpoint("http://localhost:9000");
        row.setPublicEndpoint("http://host.docker.internal:9000");
        row.setAccessKey("robotest");
        row.setSecretKeyEncrypted(SecretCryptoUtil.encrypt(KEY, "robotest-dev-secret"));
        row.setBucket("robotest");
        row.setPresignTtlSeconds(900);
        return row;
    }

    private StorageConfigUpdateReqDTO req() {
        StorageConfigUpdateReqDTO req = new StorageConfigUpdateReqDTO();
        req.setEndpoint("http://localhost:9000");
        req.setPublicEndpoint("http://host.docker.internal:9000");
        req.setAccessKey("robotest");
        req.setSecretKey("robotest-dev-secret");
        req.setBucket("robotest");
        req.setPresignTtlSeconds(900);
        return req;
    }

    @Test
    void update_newRow_encryptsSecretBeforeInsert() {
        when(configMapper.selectSingleton()).thenReturn(null);
        when(clientIpResolver.resolve(any())).thenReturn("127.0.0.1");

        adminService.update(req(), null, new MockHttpServletRequest());

        ArgumentCaptor<StorageConfig> captor = ArgumentCaptor.forClass(StorageConfig.class);
        verify(configMapper).insert(captor.capture());
        StorageConfig inserted = captor.getValue();
        assertEquals("robotest", inserted.getBucket());
        assertNotNull(inserted.getSecretKeyEncrypted());
        assertEquals("robotest-dev-secret", SecretCryptoUtil.decrypt(KEY, inserted.getSecretKeyEncrypted()));
    }

    @Test
    void update_missingSecret_isRejected() {
        when(configMapper.selectSingleton()).thenReturn(null);
        StorageConfigUpdateReqDTO req = req();
        req.setSecretKey(null);

        assertThrows(ServiceException.class,
                () -> adminService.update(req, null, new MockHttpServletRequest()));
        verify(configMapper, never()).insert(any(StorageConfig.class));
    }

    @Test
    void update_invalidEndpoint_isRejected() {
        when(configMapper.selectSingleton()).thenReturn(null);
        StorageConfigUpdateReqDTO req = req();
        req.setEndpoint("not-a-url");

        assertThrows(ServiceException.class,
                () -> adminService.update(req, null, new MockHttpServletRequest()));
    }

    @Test
    void test_connectionOk_returnsSuccess() {
        when(configMapper.selectSingleton()).thenReturn(validRow());
        when(clientIpResolver.resolve(any())).thenReturn("127.0.0.1");

        StorageConfigTestRespDTO result = adminService.test(null, new MockHttpServletRequest());

        assertTrue(Boolean.TRUE.equals(result.getSuccess()));
        verify(storageService).testConnection();
    }

    @Test
    void test_connectionFails_throws() {
        when(configMapper.selectSingleton()).thenReturn(validRow());
        when(clientIpResolver.resolve(any())).thenReturn("127.0.0.1");
        org.mockito.Mockito.doThrow(new IllegalStateException("Connection refused"))
                .when(storageService).testConnection();

        assertThrows(ServiceException.class,
                () -> adminService.test(null, new MockHttpServletRequest()));
    }
}
