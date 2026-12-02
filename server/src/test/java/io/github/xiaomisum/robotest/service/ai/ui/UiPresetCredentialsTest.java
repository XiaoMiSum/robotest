package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UiPresetCredentialsTest {
    @Test
    void grantsOnlyReferencedAliasForOwnedEnvironment() {
        var environments = mock(FtEnvironmentMapper.class);
        byte[] key = new byte[32];
        var credentials = new UiPresetCredentials(environments,
                Base64.getEncoder().encodeToString(key));
        UUID projectId = UUID.randomUUID();
        UUID environmentId = UUID.randomUUID();
        var environment = new FtEnvironment();
        environment.setAccounts(List.of(account("qa", SecretCryptoUtil.encrypt(key, "fixture-password")),
                account("other", "not consulted")));
        when(environments.findByProjectIdAndId(projectId, environmentId)).thenReturn(environment);
        Instant deadline = Instant.now().plusSeconds(30);

        assertEquals(Map.of("expiresAt", deadline.toString(), "credentials", Map.of("qa", "fixture-password")),
                credentials.grant(projectId, environmentId, Set.of("qa"), deadline));
        assertThrows(UiPresetCredentials.Unavailable.class,
                () -> credentials.grant(UUID.randomUUID(), environmentId, Set.of("qa"), deadline));
        assertThrows(UiPresetCredentials.Unavailable.class,
                () -> credentials.grant(projectId, environmentId, Set.of("missing"), deadline));
    }

    private static FtEnvironment.Account account(String alias, String ciphertext) {
        var account = new FtEnvironment.Account();
        account.setAlias(alias);
        account.setPassword(ciphertext);
        return account;
    }
}
