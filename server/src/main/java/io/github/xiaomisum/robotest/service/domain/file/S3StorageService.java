package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedUploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.UploadPartPresignRequest;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * S3 对象存储封装（文件管理详设 3，AWS SDK v2）。
 */
@Component
public class S3StorageService {

    private static final Logger log = LoggerFactory.getLogger(S3StorageService.class);

    @Value("${robotest.s3.endpoint:http://localhost:9000}")
    private String endpoint;

    @Value("${robotest.s3.public-endpoint:}")
    private String publicEndpoint;

    @Value("${robotest.s3.access-key:robotest}")
    private String accessKey;

    @Value("${robotest.s3.secret-key:robotest-dev-secret}")
    private String secretKey;

    @Value("${robotest.s3.bucket:robotest}")
    private String bucket;

    @Value("${robotest.s3.presign-ttl-seconds:900}")
    private int presignTtlSeconds;

    private volatile S3Client client;
    private volatile S3Presigner presigner;
    private volatile S3Presigner publicPresigner;
    private volatile boolean bucketEnsured;

    public void put(String objectKey, InputStream in, long size, String contentType) {
        try {
            ensureBucket();
            String ct = StringUtils.hasText(contentType) ? contentType : "application/octet-stream";
            client().putObject(PutObjectRequest.builder()
                            .bucket(bucket)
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
        try {
            ensureBucket();
            return client().getObject(GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .build());
        } catch (Exception e) {
            log.warn("对象存储读取失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_DOWNLOAD_FAILED);
        }
    }

    public void remove(String objectKey) {
        try {
            ensureBucket();
            client().deleteObject(DeleteObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .build());
        } catch (Exception e) {
            log.warn("对象存储删除失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_DELETE_FAILED);
        }
    }

    public List<StoredObject> list(String prefix) {
        try {
            ensureBucket();
            List<StoredObject> objects = new ArrayList<>();
            String token = null;
            do {
                var reqBuilder = ListObjectsV2Request.builder()
                        .bucket(bucket)
                        .prefix(prefix);
                if (token != null) {
                    reqBuilder.continuationToken(token);
                }
                var resp = client().listObjectsV2(reqBuilder.build());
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
        try {
            ensureBucket();
            String disp = (inline ? "inline" : "attachment")
                    + "; filename=\"" + (fileName == null ? "file" : fileName).replace("\"", "") + "\"";
            GetObjectRequest.Builder builder = GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .responseContentDisposition(disp);
            if (StringUtils.hasText(contentType)) {
                builder.responseContentType(contentType);
            }
            GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofSeconds(presignTtlSeconds))
                    .getObjectRequest(builder.build())
                    .build();
            PresignedGetObjectRequest presigned = publicPresigner().presignGetObject(presignRequest);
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
        try {
            ensureBucket();
            String ct = StringUtils.hasText(contentType) ? contentType : "application/octet-stream";
            PutObjectRequest por = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .contentType(ct)
                    .build();
            PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofSeconds(presignTtlSeconds))
                    .putObjectRequest(por)
                    .build();
            PresignedPutObjectRequest presigned = publicPresigner().presignPutObject(presignRequest);
            return presigned.url().toString();
        } catch (Exception e) {
            log.warn("对象存储签发PUT地址失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_ACCESS_URL_FAILED);
        }
    }

    public String createMultipartUpload(String objectKey, String contentType) {
        try {
            ensureBucket();
            String ct = StringUtils.hasText(contentType) ? contentType : "application/octet-stream";
            CreateMultipartUploadResponse resp = client().createMultipartUpload(CreateMultipartUploadRequest.builder()
                    .bucket(bucket)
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
        try {
            ensureBucket();
            UploadPartRequest upr = UploadPartRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .uploadId(uploadId)
                    .partNumber(partNumber)
                    .build();
            UploadPartPresignRequest presignRequest = UploadPartPresignRequest.builder()
                    .signatureDuration(Duration.ofSeconds(presignTtlSeconds))
                    .uploadPartRequest(upr)
                    .build();
            PresignedUploadPartRequest presigned = publicPresigner().presignUploadPart(presignRequest);
            return presigned.url().toString();
        } catch (Exception e) {
            log.warn("签发分片URL失败 key={} part={}", objectKey, partNumber, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_ACCESS_URL_FAILED);
        }
    }

    public void completeMultipartUpload(String objectKey, String uploadId, List<CompletedPartInfo> parts) {
        try {
            ensureBucket();
            List<CompletedPart> completed = new ArrayList<>();
            for (CompletedPartInfo p : parts) {
                completed.add(CompletedPart.builder()
                        .partNumber(p.partNumber())
                        .eTag(p.etag())
                        .build());
            }
            client().completeMultipartUpload(b -> b.bucket(bucket).key(objectKey).uploadId(uploadId)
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
        try {
            ensureBucket();
            client().abortMultipartUpload(b -> b.bucket(bucket).key(objectKey).uploadId(uploadId));
        } catch (Exception e) {
            log.warn("中止分片上传失败 key={} uploadId={}", objectKey, uploadId, e);
        }
    }

    public long statObjectSize(String objectKey) {
        try {
            ensureBucket();
            var resp = client().headObject(HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .build());
            return resp.contentLength() != null ? resp.contentLength() : 0L;
        } catch (Exception e) {
            log.warn("stat对象失败 key={}", objectKey, e);
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FILE_DOWNLOAD_FAILED);
        }
    }

    public int getPresignTtlSeconds() {
        return presignTtlSeconds;
    }

    private S3Client client() {
        if (client == null) {
            synchronized (this) {
                if (client == null) {
                    client = buildClient();
                }
            }
        }
        return client;
    }

    private S3Presigner presigner() {
        if (presigner == null) {
            synchronized (this) {
                if (presigner == null) {
                    presigner = buildPresigner(endpoint);
                }
            }
        }
        return presigner;
    }

    private S3Presigner publicPresigner() {
        if (publicPresigner == null) {
            synchronized (this) {
                if (publicPresigner == null) {
                    String ep = StringUtils.hasText(publicEndpoint) ? publicEndpoint : endpoint;
                    publicPresigner = buildPresigner(ep);
                }
            }
        }
        return publicPresigner;
    }

    private S3Client buildClient() {
        return S3Client.builder()
                .region(Region.US_EAST_1)
                .endpointOverride(URI.create(endpoint))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    private S3Presigner buildPresigner(String ep) {
        return S3Presigner.builder()
                .region(Region.US_EAST_1)
                .endpointOverride(URI.create(ep))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    private void ensureBucket() {
        if (bucketEnsured) {
            return;
        }
        synchronized (this) {
            if (bucketEnsured) {
                return;
            }
            try {
                client().headBucket(b -> b.bucket(bucket));
                bucketEnsured = true;
            } catch (Exception e) {
                try {
                    client().createBucket(b -> b.bucket(bucket));
                    log.info("对象存储 bucket 不存在，已创建 bucket={}", bucket);
                    bucketEnsured = true;
                } catch (Exception ex) {
                    throw new IllegalStateException("对象存储 bucket 初始化失败 bucket=" + bucket, ex);
                }
            }
        }
    }
}
