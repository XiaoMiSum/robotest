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
        Instant deadline = Instant.now().plusSeconds(30);

        assertEquals(Map.of("expiresAt", deadline.toString(), "credentials", Map.of("default", "fixture-password")),
                credentials.grant(projectId, environmentId, Set.of("default"), deadline));
        assertThrows(UiPresetCredentials.Unavailable.class,
                () -> credentials.grant(UUID.randomUUID(), environmentId, Set.of("default"), deadline));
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
                () -> credentials.grant(projectId, environmentId, Set.of("default"), Instant.now().plusSeconds(30)));
    }

    private static FtEnvironment.Account account(String ciphertext) {
        var account = new FtEnvironment.Account();
        account.setPassword(ciphertext);
        return account;
    }
}
