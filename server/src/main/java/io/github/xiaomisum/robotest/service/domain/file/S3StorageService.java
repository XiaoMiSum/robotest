package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.service.domain.file.StorageConfigService.StorageRuntimeConfig;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedUploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.UploadPartPresignRequest;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * S3 对象存储封装（文件管理详设 3、AWS SDK v2）。
 * <p>连接参数来自数据库单例 {@link StorageConfigService}（运行时快照），
 * client / presigner 按配置指纹懒重建，保存配置后即时生效。</p>
 */
@Component
public class S3StorageService {

    private static final Logger log = LoggerFactory.getLogger(S3StorageService.class);

    @Resource
    private StorageConfigService configService;

    private volatile S3Client client;
    private volatile String clientFingerprint;

    private volatile S3Presigner publicPresigner;
    private volatile String publicPresignerFingerprint;

    private volatile String bucketEnsuredFingerprint;

    public void put(String objectKey, InputStream in, long size, String contentType) {
        StorageRuntimeConfig cfg = configService.current();
        try {
            ensureBucket(cfg);
            String ct = StringUtils.hasText(contentType) ? contentType : "application/octet-stream";
            client(cfg).putObject(PutObjectRequest.builder()
                            .bucket(cfg.bucket())
                            .key(objectKey)
                            .contentType(ct)
                            .build(),
                    RequestBody.fromInputStream(in, size));
        } catch (Exception e) {
            log.warn("对象存储上传失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_UPLOAD_FAILED);
        }
    }

    public InputStream get(String objectKey) {
        StorageRuntimeConfig cfg = configService.current();
        try {
            ensureBucket(cfg);
            return client(cfg).getObject(GetObjectRequest.builder()
                    .bucket(cfg.bucket())
                    .key(objectKey)
                    .build());
        } catch (Exception e) {
            log.warn("对象存储读取失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_DOWNLOAD_FAILED);
        }
    }

    public void remove(String objectKey) {
        StorageRuntimeConfig cfg = configService.current();
        try {
            ensureBucket(cfg);
            client(cfg).deleteObject(DeleteObjectRequest.builder()
                    .bucket(cfg.bucket())
                    .key(objectKey)
                    .build());
        } catch (Exception e) {
            log.warn("对象存储删除失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_DELETE_FAILED);
        }
    }

    public List<StoredObject> list(String prefix) {
        StorageRuntimeConfig cfg = configService.current();
        try {
            ensureBucket(cfg);
            List<StoredObject> objects = new ArrayList<>();
            String token = null;
            do {
                var reqBuilder = ListObjectsV2Request.builder()
                        .bucket(cfg.bucket())
                        .prefix(prefix);
                if (token != null) {
                    reqBuilder.continuationToken(token);
                }
                var resp = client(cfg).listObjectsV2(reqBuilder.build());
                if (resp.contents() != null) {
                    for (var obj : resp.contents()) {
                        objects.add(new StoredObject(obj.key(), obj.lastModified() != null ? obj.lastModified() : Instant.EPOCH));
                    }
                }
                token = resp.isTruncated() != null && resp.isTruncated() ? resp.nextContinuationToken() : null;
            } while (token != null);
            return objects;
        } catch (Exception e) {
            log.warn("对象存储列举失败 prefix={}", prefix, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_DOWNLOAD_FAILED);
        }
    }

    public record StoredObject(String key, Instant lastModified) {
    }

    public String presignGet(String objectKey, String fileName, boolean inline) {
        return presignGet(objectKey, fileName, inline, null);
    }

    /** 预览 / 下载换签：响应覆盖 Content-Disposition 与服务端归一化后的安全 Content-Type（详设 4.6） */
    public String presignGet(String objectKey, String fileName, boolean inline, String contentType) {
        StorageRuntimeConfig cfg = configService.current();
        try {
            ensureBucket(cfg);
            String disp = (inline ? "inline" : "attachment")
                    + "; filename=\"" + (fileName == null ? "file" : fileName).replace("\"", "") + "\"";
            GetObjectRequest.Builder builder = GetObjectRequest.builder()
                    .bucket(cfg.bucket())
                    .key(objectKey)
                    .responseContentDisposition(disp);
            // 文本类补充 charset=utf-8，否则浏览器按默认编码解析 UTF-8 中文会出现乱码
            String responseContentType = withUtf8Charset(contentType);
            if (StringUtils.hasText(responseContentType)) {
                builder.responseContentType(responseContentType);
            }
            GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofSeconds(cfg.presignTtlSeconds()))
                    .getObjectRequest(builder.build())
                    .build();
            PresignedGetObjectRequest presigned = publicPresigner(cfg).presignGetObject(presignRequest);
            return presigned.url().toString();
        } catch (Exception e) {
            log.warn("对象存储签发访问地址失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_ACCESS_URL_FAILED);
        }
    }

    public String presign(String objectKey) {
        return presignGet(objectKey, null, true);
    }

    public String presignPut(String objectKey, String contentType) {
        StorageRuntimeConfig cfg = configService.current();
        try {
            ensureBucket(cfg);
            String ct = StringUtils.hasText(contentType) ? contentType : "application/octet-stream";
            PutObjectRequest por = PutObjectRequest.builder()
                    .bucket(cfg.bucket())
                    .key(objectKey)
                    .contentType(ct)
                    .build();
            PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofSeconds(cfg.presignTtlSeconds()))
                    .putObjectRequest(por)
                    .build();
            PresignedPutObjectRequest presigned = publicPresigner(cfg).presignPutObject(presignRequest);
            return presigned.url().toString();
        } catch (Exception e) {
            log.warn("对象存储签发PUT地址失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_ACCESS_URL_FAILED);
        }
    }

    public String createMultipartUpload(String objectKey, String contentType) {
        StorageRuntimeConfig cfg = configService.current();
        try {
            ensureBucket(cfg);
            String ct = StringUtils.hasText(contentType) ? contentType : "application/octet-stream";
            CreateMultipartUploadResponse resp = client(cfg).createMultipartUpload(CreateMultipartUploadRequest.builder()
                    .bucket(cfg.bucket())
                    .key(objectKey)
                    .contentType(ct)
                    .build());
            return resp.uploadId();
        } catch (Exception e) {
            log.warn("创建分片上传失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_UPLOAD_FAILED);
        }
    }

    public String presignUploadPart(String objectKey, String uploadId, int partNumber) {
        StorageRuntimeConfig cfg = configService.current();
        try {
            ensureBucket(cfg);
            UploadPartRequest upr = UploadPartRequest.builder()
                    .bucket(cfg.bucket())
                    .key(objectKey)
                    .uploadId(uploadId)
                    .partNumber(partNumber)
                    .build();
            UploadPartPresignRequest presignRequest = UploadPartPresignRequest.builder()
                    .signatureDuration(Duration.ofSeconds(cfg.presignTtlSeconds()))
                    .uploadPartRequest(upr)
                    .build();
            PresignedUploadPartRequest presigned = publicPresigner(cfg).presignUploadPart(presignRequest);
            return presigned.url().toString();
        } catch (Exception e) {
            log.warn("签发分片URL失败 key={} part={}", objectKey, partNumber, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_ACCESS_URL_FAILED);
        }
    }

    public void completeMultipartUpload(String objectKey, String uploadId, List<CompletedPartInfo> parts) {
        StorageRuntimeConfig cfg = configService.current();
        try {
            ensureBucket(cfg);
            List<CompletedPart> completed = new ArrayList<>();
            for (CompletedPartInfo p : parts) {
                completed.add(CompletedPart.builder()
                        .partNumber(p.partNumber())
                        .eTag(p.etag())
                        .build());
            }
            client(cfg).completeMultipartUpload(b -> b.bucket(cfg.bucket()).key(objectKey).uploadId(uploadId)
                    .multipartUpload(CompletedMultipartUpload.builder().parts(completed).build()));
        } catch (Exception e) {
            log.warn("完成分片上传失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_UPLOAD_FAILED);
        }
    }

    public record CompletedPartInfo(int partNumber, String etag) {
    }

    public void abortMultipartUpload(String objectKey, String uploadId) {
        if (!StringUtils.hasText(uploadId)) {
            return;
        }
        StorageRuntimeConfig cfg = configService.current();
        try {
            ensureBucket(cfg);
            client(cfg).abortMultipartUpload(b -> b.bucket(cfg.bucket()).key(objectKey).uploadId(uploadId));
        } catch (Exception e) {
            log.warn("中止分片上传失败 key={} uploadId={}", objectKey, uploadId, e);
        }
    }

    public long statObjectSize(String objectKey) {
        StorageRuntimeConfig cfg = configService.current();
        try {
            ensureBucket(cfg);
            var resp = client(cfg).headObject(HeadObjectRequest.builder()
                    .bucket(cfg.bucket())
                    .key(objectKey)
                    .build());
            return resp.contentLength() != null ? resp.contentLength() : 0L;
        } catch (Exception e) {
            log.warn("stat对象失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_DOWNLOAD_FAILED);
        }
    }

    /** 只读探活：校验连接与 bucket 可达（管理端连接测试用）。 */
    public void testConnection() {
        StorageRuntimeConfig cfg = configService.current();
        ensureBucket(cfg);
    }

    public int getPresignTtlSeconds() {
        return configService.current().presignTtlSeconds();
    }

    /**
     * 文本类 Content-Type 补 charset=utf-8：浏览器对无 charset 的文本按默认编码解析 UTF-8 中文会乱码，
     * 统一在换签响应上补齐即可覆盖预览与下载，无需改动已存元数据。
     */
    static String withUtf8Charset(String contentType) {
        if (!StringUtils.hasText(contentType)) {
            return contentType;
        }
        String lower = contentType.toLowerCase();
        if (lower.contains("charset=")) {
            return contentType;
        }
        boolean textual = lower.startsWith("text/")
                || lower.equals("application/json")
                || lower.equals("application/xml")
                || lower.endsWith("+json")
                || lower.endsWith("+xml")
                || lower.equals("application/javascript")
                || lower.equals("application/x-javascript");
        return textual ? contentType + "; charset=utf-8" : contentType;
    }

    private S3Client client(StorageRuntimeConfig cfg) {
        String fingerprint = fingerprint(cfg);
        S3Client local = client;
        if (local == null || !fingerprint.equals(clientFingerprint)) {
            synchronized (this) {
                if (client == null || !fingerprint.equals(clientFingerprint)) {
                    client = buildClient(cfg, cfg.endpoint());
                    clientFingerprint = fingerprint;
                    // 端点 / 凭据 / bucket 变化后需重新校验 bucket
                    bucketEnsuredFingerprint = null;
                }
                local = client;
            }
        }
        return local;
    }

    private S3Presigner publicPresigner(StorageRuntimeConfig cfg) {
        String endpoint = StringUtils.hasText(cfg.publicEndpoint()) ? cfg.publicEndpoint() : cfg.endpoint();
        String fingerprint = endpoint + "|" + cfg.accessKey() + "|" + cfg.secretKey();
        S3Presigner local = publicPresigner;
        if (local == null || !fingerprint.equals(publicPresignerFingerprint)) {
            synchronized (this) {
                if (publicPresigner == null || !fingerprint.equals(publicPresignerFingerprint)) {
                    publicPresigner = buildPresigner(cfg, endpoint);
                    publicPresignerFingerprint = fingerprint;
                }
                local = publicPresigner;
            }
        }
        return local;
    }

    private static String fingerprint(StorageRuntimeConfig cfg) {
        return cfg.endpoint() + "|" + cfg.accessKey() + "|" + cfg.secretKey() + "|" + cfg.bucket();
    }

    private S3Client buildClient(StorageRuntimeConfig cfg, String endpoint) {
        return S3Client.builder()
                .region(Region.US_EAST_1)
                .endpointOverride(URI.create(endpoint))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(cfg.accessKey(), cfg.secretKey())))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    private S3Presigner buildPresigner(StorageRuntimeConfig cfg, String endpoint) {
        return S3Presigner.builder()
                .region(Region.US_EAST_1)
                .endpointOverride(URI.create(endpoint))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(cfg.accessKey(), cfg.secretKey())))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    private void ensureBucket(StorageRuntimeConfig cfg) {
        String fingerprint = fingerprint(cfg);
        if (fingerprint.equals(bucketEnsuredFingerprint)) {
            return;
        }
        synchronized (this) {
            if (fingerprint.equals(bucketEnsuredFingerprint)) {
                return;
            }
            try {
                client(cfg).headBucket(b -> b.bucket(cfg.bucket()));
                bucketEnsuredFingerprint = fingerprint;
            } catch (Exception e) {
                try {
                    client(cfg).createBucket(b -> b.bucket(cfg.bucket()));
                    log.info("对象存储 bucket 不存在，已创建 bucket={}", cfg.bucket());
                    bucketEnsuredFingerprint = fingerprint;
                } catch (Exception ex) {
                    throw new IllegalStateException("对象存储 bucket 初始化失败 bucket=" + cfg.bucket(), ex);
                }
            }
        }
    }
}
