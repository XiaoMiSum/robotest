package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
class UiPresetCredentials {
    private final FtEnvironmentMapper environments;
    private final String secretKey;

    UiPresetCredentials(FtEnvironmentMapper environments, @Value("${robotest.env.secret-key:}") String secretKey) {
        this.environments = environments;
        this.secretKey = secretKey;
    }

    Map<String, Object> grant(UUID projectId, UUID environmentId, Set<String> aliases, Instant deadline) {
        var environment = environments.findByProjectIdAndId(projectId, environmentId);
        if (environment == null || environment.getAccount() == null) {
            throw new Unavailable();
        }
        byte[] key = SecretCryptoUtil.parseKey(secretKey);
        if (key == null) {
            throw new Unavailable();
        }
        try {
            var account = environment.getAccount();
            String plain = SecretCryptoUtil.decrypt(key, account.getPassword());
            if (plain == null || plain.isEmpty()) {
                throw new Unavailable();
            }
            // 环境只保留唯一账号：按执行端请求的别名统一映射到该账号
            Map<String, String> secrets = new LinkedHashMap<>();
            for (String alias : aliases) {
                secrets.put(alias, plain);
            }
            Instant now = Instant.now();
            Instant expires = now.plusSeconds(600);
            if (deadline.isBefore(expires)) {
                expires = deadline;
            }
            if (!expires.isAfter(now)) {
                throw new Unavailable();
            }
            return Map.of("expiresAt", expires.toString(), "credentials", secrets);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    static final class Unavailable extends RuntimeException {}
}
