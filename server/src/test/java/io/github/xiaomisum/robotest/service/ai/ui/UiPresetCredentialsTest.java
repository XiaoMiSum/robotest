package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UiPresetCredentialsTest {
    @Test
    void grantsSingleEnvironmentAccountForRequestedAlias() {
        var environments = mock(FtEnvironmentMapper.class);
        byte[] key = new byte[32];
        var credentials = new UiPresetCredentials(environments,
                Base64.getEncoder().encodeToString(key));
        UUID projectId = UUID.randomUUID();
        UUID environmentId = UUID.randomUUID();
        var environment = new FtEnvironment();
        environment.setAccount(account(SecretCryptoUtil.encrypt(key, "fixture-password")));
        when(environments.findByProjectIdAndId(projectId, environmentId)).thenReturn(environment);
        Instant before = Instant.now();

        Map<String, Object> grant = credentials.grant(projectId, environmentId, Set.of("default"));

        Instant expiresAt = Instant.parse(String.valueOf(grant.get("expiresAt")));
        // 令牌有效期固定 600s，不再被批次时长截断
        assertTrue(!expiresAt.isBefore(before.plusSeconds(600)) && !expiresAt.isAfter(Instant.now().plusSeconds(600)));
        assertEquals(Map.of("default", "fixture-password"), grant.get("credentials"));
        assertThrows(UiPresetCredentials.Unavailable.class,
                () -> credentials.grant(UUID.randomUUID(), environmentId, Set.of("default")));
    }

    @Test
    void unconfiguredAccountIsUnavailable() {
        var environments = mock(FtEnvironmentMapper.class);
        var credentials = new UiPresetCredentials(environments,
                Base64.getEncoder().encodeToString(new byte[32]));
        UUID projectId = UUID.randomUUID();
        UUID environmentId = UUID.randomUUID();
        when(environments.findByProjectIdAndId(projectId, environmentId)).thenReturn(new FtEnvironment());

        assertThrows(UiPresetCredentials.Unavailable.class,
                () -> credentials.grant(projectId, environmentId, Set.of("default")));
    }

    private static FtEnvironment.Account account(String ciphertext) {
        var account = new FtEnvironment.Account();
        account.setPassword(ciphertext);
        return account;
    }
}
