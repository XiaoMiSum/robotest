package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.entity.file.StorageConfig;
import io.github.xiaomisum.robotest.repository.file.StorageConfigMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import xyz.migoo.framework.common.exception.ServiceException;

import java.io.ByteArrayInputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * S3 存储封装单测（文件管理详设 3）：bucket 懒确保、SDK 异常到 10 位错误码的映射。
 * client / presigner 由注入的 StorageConfigService 快照驱动，测试按配置指纹预置 mock 以复用客户端。
 */
@ExtendWith(MockitoExtension.class)
class S3StorageServiceTest {

    private static final byte[] KEY = Base64.getDecoder().decode(
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes()));
    private static final String CLIENT_FINGERPRINT = "http://localhost:9000|robotest|robotest-dev-secret|robotest";
    private static final String PRESIGNER_FINGERPRINT = "http://localhost:9000|robotest|robotest-dev-secret";

    @Mock
    private S3Client client;

    @Mock
    private S3Presigner presigner;

    @Mock
    private StorageConfigMapper configMapper;

    private StorageConfigService configService;
    private S3StorageService service;

    @BeforeEach
    void setUp() throws Exception {
        StorageConfig row = new StorageConfig();
        row.setEndpoint("http://localhost:9000");
        row.setPublicEndpoint(null);
        row.setAccessKey("robotest");
        row.setSecretKeyEncrypted(SecretCryptoUtil.encrypt(KEY, "robotest-dev-secret"));
        row.setBucket("robotest");
        row.setPresignTtlSeconds(900);

        configService = new StorageConfigService(KEY, 30_000L);
        ReflectionTestUtils.setField(configService, "configMapper", configMapper);
        lenient().when(configMapper.selectSingleton()).thenReturn(row);

        service = new S3StorageService();
        ReflectionTestUtils.setField(service, "configService", configService);
        ReflectionTestUtils.setField(service, "client", client);
        ReflectionTestUtils.setField(service, "clientFingerprint", CLIENT_FINGERPRINT);
        ReflectionTestUtils.setField(service, "publicPresigner", presigner);
        ReflectionTestUtils.setField(service, "publicPresignerFingerprint", PRESIGNER_FINGERPRINT);
        lenient().when(client.headBucket(any(HeadBucketRequest.class))).thenReturn(null);
    }

    @Test
    void put_ensuresBucketThenUploads() throws Exception {
        service.put("objects/a.txt", new ByteArrayInputStream("x".getBytes(StandardCharsets.UTF_8)), 1, "text/plain");
        verify(client).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void put_sdkFailure_mapsUploadCode() throws Exception {
        doThrow(new RuntimeException("connection refused")).when(client).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.put("objects/a.txt", new ByteArrayInputStream(new byte[]{1}), 1, null));
        assertEquals(ErrorCodeConstants.FILE_UPLOAD_FAILED.code(), ex.getCode());
    }

    @Test
    void presign_returnsSignedUrl() throws Exception {
        PresignedGetObjectRequest presigned = org.mockito.Mockito.mock(PresignedGetObjectRequest.class);
        when(presigned.url()).thenReturn(new URL("http://localhost:9000/robotest/objects/a.txt?X-Amz-Signature=x"));
        when(presigner.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(presigned);
        assertEquals("http://localhost:9000/robotest/objects/a.txt?X-Amz-Signature=x", service.presign("objects/a.txt"));
        assertEquals(900, service.getPresignTtlSeconds());
    }

    @Test
    void withUtf8Charset_appendsForTextTypesOnly() {
        assertEquals("text/markdown; charset=utf-8", S3StorageService.withUtf8Charset("text/markdown"));
        assertEquals("text/plain; charset=utf-8", S3StorageService.withUtf8Charset("text/plain"));
        assertEquals("application/json; charset=utf-8", S3StorageService.withUtf8Charset("application/json"));
        assertEquals("image/png", S3StorageService.withUtf8Charset("image/png"));
        assertEquals("text/plain; charset=gbk", S3StorageService.withUtf8Charset("text/plain; charset=gbk"));
        assertNull(S3StorageService.withUtf8Charset(null));
    }

    @Test
    void presign_textContentType_appendsUtf8Charset() throws Exception {
        PresignedGetObjectRequest presigned = org.mockito.Mockito.mock(PresignedGetObjectRequest.class);
        when(presigned.url()).thenReturn(new URL("http://localhost:9000/robotest/objects/a.md?X-Amz-Signature=x"));
        ArgumentCaptor<GetObjectPresignRequest> captor = ArgumentCaptor.forClass(GetObjectPresignRequest.class);
        when(presigner.presignGetObject(captor.capture())).thenReturn(presigned);

        service.presignGet("objects/a.md", "a.md", true, "text/markdown");

        assertEquals("text/markdown; charset=utf-8",
                captor.getValue().getObjectRequest().responseContentType());
    }
}
