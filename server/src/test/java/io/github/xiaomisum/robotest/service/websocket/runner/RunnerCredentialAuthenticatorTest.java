package io.github.xiaomisum.robotest.service.websocket.runner;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.Jwt;
import xyz.migoo.framework.security.core.authentication.JwtTokenProvider;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** 握手凭据回归：公共 CLI 免凭据；桌面实例只接受业务 access token 并取 userId 归属。 */
@ExtendWith(MockitoExtension.class)
class RunnerCredentialAuthenticatorTest {

    @Mock
    private JwtTokenProvider jwtTokenProvider;

    private RunnerCredentialAuthenticator authenticator;

    @BeforeEach
    void setUp() {
        authenticator = new RunnerCredentialAuthenticator(jwtTokenProvider);
    }

    @Test
    void noCredential_isSharedCli() {
        RunnerIdentity identity = authenticator.authenticate(null).orElseThrow();
        assertTrue(identity.isShared());
        assertEquals(null, identity.ownerId());
        assertTrue(authenticator.isStillValid(identity));
    }

    @Test
    void businessAccessToken_isDesktopHostedWithUserIdOwner() {
        UUID owner = UUID.randomUUID();
        when(jwtTokenProvider.parseToken("business.token.1"))
                .thenReturn(jwt("business.token.1", owner, "access"));

        RunnerIdentity identity = authenticator.authenticate("Bearer business.token.1").orElseThrow();
        assertEquals(RunnerConstants.MODE_DESKTOP_HOSTED, identity.expectedMode());
        assertEquals(owner, identity.ownerId());
        assertTrue(authenticator.isStillValid(identity));
    }

    @Test
    void nonAccessToken_isRejected() {
        when(jwtTokenProvider.parseToken("bad.token"))
                .thenReturn(jwt("bad.token", UUID.randomUUID(), "refresh"));

        assertTrue(authenticator.authenticate("Bearer bad.token").isEmpty());
    }

    @Test
    void missingOwner_isRejected() {
        Map<String, Object> claims = Map.of("type", "access");
        Instant now = Instant.now();
        when(jwtTokenProvider.parseToken("no.owner"))
                .thenReturn(new Jwt("no.owner", now, now.plusSeconds(600), Map.of("alg", "HS256"), claims));

        assertTrue(authenticator.authenticate("Bearer no.owner").isEmpty());
    }

    @Test
    void invalidToken_isRejectedWithoutThrowing() {
        when(jwtTokenProvider.parseToken(anyString())).thenThrow(new RuntimeException("invalid"));

        assertFalse(authenticator.authenticate("Bearer broken").isPresent());
    }

    @Test
    void malformedIdentity_isNotStillValid() {
        assertFalse(authenticator.isStillValid(null));
        assertFalse(authenticator.isStillValid(new RunnerIdentity(RunnerConstants.MODE_CLI, UUID.randomUUID())));
        assertFalse(authenticator.isStillValid(new RunnerIdentity(RunnerConstants.MODE_DESKTOP_HOSTED, null)));
    }

    private static Jwt jwt(String tokenValue, UUID owner, String type) {
        Instant issuedAt = Instant.now().minusSeconds(1);
        Instant expiresAt = issuedAt.plusSeconds(3600);
        Map<String, Object> claims = Map.of("sub", owner.toString(), "userId", owner.toString(), "type", type);
        return new Jwt(tokenValue, issuedAt, expiresAt, Map.of("alg", "HS256"), claims);
    }
}
