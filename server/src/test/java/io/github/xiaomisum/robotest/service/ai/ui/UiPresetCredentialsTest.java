package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.config.RunnerProperties;
import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerAdmissionMapper;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService.DispatchResult;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UiPresetCredentialsTest {
    @Test
    void grantsOnlyReferencedAliasAndRechecksSharedAdmission() {
        var environments = mock(FtEnvironmentMapper.class);
        var admissions = mock(AiRunnerAdmissionMapper.class);
        var properties = new RunnerProperties();
        properties.setTrustDomain("fixture-domain");
        byte[] key = new byte[32];
        var credentials = new UiPresetCredentials(environments, admissions, properties,
                Base64.getEncoder().encodeToString(key));
        UUID projectId = UUID.randomUUID();
        UUID environmentId = UUID.randomUUID();
        var environment = new FtEnvironment();
        environment.setAccounts(List.of(account("qa", SecretCryptoUtil.encrypt(key, "fixture-password")),
                account("other", "not consulted")));
        when(environments.findByProjectIdAndId(projectId, environmentId)).thenReturn(environment);
        var dispatch = new DispatchResult("runner", "cli", null, null, "connection");
        Instant deadline = Instant.now().plusSeconds(30);

        assertThrows(UiPresetCredentials.Unavailable.class,
                () -> credentials.grant(projectId, environmentId, dispatch, Set.of("qa"), deadline));
        when(admissions.countValid(eq("runner"), eq(environmentId), eq("qa"), eq("fixture-domain"), any()))
                .thenReturn(1L);
        assertEquals(Map.of("expiresAt", deadline.toString(), "credentials", Map.of("qa", "fixture-password")),
                credentials.grant(projectId, environmentId, dispatch, Set.of("qa"), deadline));
        assertThrows(UiPresetCredentials.Unavailable.class,
                () -> credentials.grant(UUID.randomUUID(), environmentId, dispatch, Set.of("qa"), deadline));
        verify(admissions, org.mockito.Mockito.never()).countValid(any(), any(), eq("other"), any(), any());
    }

    private static FtEnvironment.Account account(String alias, String ciphertext) {
        var account = new FtEnvironment.Account();
        account.setAlias(alias);
        account.setPassword(ciphertext);
        return account;
    }
}
