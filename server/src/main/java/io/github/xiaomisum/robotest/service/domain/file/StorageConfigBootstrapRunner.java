package io.github.xiaomisum.robotest.service.domain.file;

import io.github.xiaomisum.robotest.model.entity.file.StorageConfig;
import io.github.xiaomisum.robotest.repository.file.StorageConfigMapper;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 存储配置首次初始化（文件管理详设 3.1）：仅当 storage_config 为空时，用既有 S3_* 环境变量一次性落库，
 * 供 docker compose / 既有部署升级后零手工迁移；此后一律以数据库为准，不再读取环境变量。
 * 幂等（以单例行是否存在为驱动）、不阻塞启动。
 */
@Component
public class StorageConfigBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StorageConfigBootstrapRunner.class);

    @Resource
    private StorageConfigMapper configMapper;
    @Resource
    private StorageConfigService configService;
    @Resource
    private Environment environment;

    @Override
    public void run(ApplicationArguments args) {
        try {
            if (configMapper.selectSingleton() != null) {
                return;
            }
            if (configService.secretKeyBytes() == null) {
                // 无业务加密主密钥时无法安全落库，交由管理端显式配置
                return;
            }
            String secret = env("S3_SECRET_KEY", "robotest-dev-secret");
            if (secret == null || secret.isBlank()) {
                return;
            }
            StorageConfig row = new StorageConfig();
            row.setEndpoint(env("S3_ENDPOINT", "http://localhost:9000"));
            String publicEndpoint = env("S3_PUBLIC_ENDPOINT", "");
            row.setPublicEndpoint(publicEndpoint == null || publicEndpoint.isBlank() ? null : publicEndpoint);
            row.setAccessKey(env("S3_ACCESS_KEY", "robotest"));
            row.setBucket(env("S3_BUCKET", "robotest"));
            row.setPresignTtlSeconds(parseInt(env("S3_PRESIGN_TTL", "900"), 900));
            row.setSecretKeyEncrypted(configService.encryptSecret(secret));
            configMapper.insert(row);
            configService.invalidate();
            log.info("[StorageConfig] 已用 S3_* 环境变量初始化存储配置（bucket={}）", row.getBucket());
        } catch (Exception e) {
            // 初始化失败不阻塞启动：管理端仍可显式配置
            log.warn("[StorageConfig] 存储配置初始化跳过：{}", e.getClass().getSimpleName());
        }
    }

    private String env(String key, String defaultValue) {
        String value = environment.getProperty(key);
        return value == null || value.isBlank() ? defaultValue : value.trim();
    }

    private static int parseInt(String value, int defaultValue) {
        try {
            return Integer.parseInt(value.trim());
        } catch (RuntimeException e) {
            return defaultValue;
        }
    }
}
