package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.config.RunnerProperties;
import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerAdmissionMapper;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService.DispatchResult;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerConstants;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
class UiPresetCredentials {
    private final FtEnvironmentMapper environments;
    private final AiRunnerAdmissionMapper admissions;
    private final RunnerProperties properties;
    private final String secretKey;

    UiPresetCredentials(FtEnvironmentMapper environments, AiRunnerAdmissionMapper admissions,
                        RunnerProperties properties, @Value("${robotest.env.secret-key:}") String secretKey) {
        this.environments = environments;
        this.admissions = admissions;
        this.properties = properties;
        this.secretKey = secretKey;
    }

    Map<String, Object> grant(UUID projectId, UUID environmentId, DispatchResult dispatch, Set<String> aliases,
                              Instant deadline) {
        var environment = environments.findByProjectIdAndId(projectId, environmentId);
        if (environment == null || environment.getAccounts() == null) {
            throw new Unavailable();
        }
        if (RunnerConstants.MODE_CLI.equals(dispatch.mode())) {
            String domain = properties.getTrustDomain();
            LocalDateTime now = LocalDateTime.now();
            if (environment.getExecParams() != null && Boolean.FALSE.equals(environment.getExecParams().getReadOnly())
                    || domain == null || domain.isBlank() || aliases.stream().anyMatch(alias ->
                    admissions.countValid(dispatch.runnerId(), environmentId, alias, domain, now) == 0)) {
                throw new Unavailable();
            }
        }
        byte[] key = SecretCryptoUtil.parseKey(secretKey);
        if (key == null) {
            throw new Unavailable();
        }
        try {
            Map<String, String> secrets = new LinkedHashMap<>();
            for (String alias : aliases) {
                var account = environment.getAccounts().stream().filter(item -> alias.equals(item.getAlias()))
                        .findFirst().orElseThrow(Unavailable::new);
                String plain = SecretCryptoUtil.decrypt(key, account.getPassword());
                if (plain == null || plain.isEmpty()) {
                    throw new Unavailable();
                }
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
