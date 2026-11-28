package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.config.RunnerProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.Jwt;
import xyz.migoo.framework.security.core.authentication.JwtTokenProvider;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** 握手凭据安全回归：业务 token 隔离、受众/TTL/一次性 jti、sharedKey 常量时间比对与吊销。 */
@ExtendWith(MockitoExtension.class)
class RunnerCredentialAuthenticatorTest {

    @Mock
    private JwtTokenProvider jwtTokenProvider;

    private RunnerProperties properties;
    private RunnerTokenRevocationStore revocationStore;
    private RunnerCredentialAuthenticator authenticator;

    @BeforeEach
    void setUp() {
        properties = new RunnerProperties();
        properties.setSharedKey("runner-shared-key-0123456789abcdef");
        revocationStore = new RunnerTokenRevocationStore();
        authenticator = new RunnerCredentialAuthenticator(jwtTokenProvider, properties, revocationStore);
    }

    @Test
    void ownerToken_valid_isAcceptedAndJtiConsumed() {
        UUID owner = UUID.randomUUID();
        stubJwt(jwt("owner.token.1", owner, "runner", "runner", "desktop-hosted", 600, "jti-1"));

        assertTrue(authenticator.authenticate("Bearer owner.token.1").isPresent());
        assertFalse(authenticator.authenticate("Bearer owner.token.1").isPresent(), "jti 重放必须被拒绝");
    }

    @Test
    void businessAccessToken_isRejectedEvenIfAudienceMatches() {
        UUID owner = UUID.randomUUID();
        // 业务 access token：aud=runner 但 type=access，不得当作 runner 凭据
        stubJwt(jwt("business.token.1", owner, "runner", "access", "desktop-hosted", 600, "jti-business.token.1"));

        assertTrue(authenticator.authenticate("Bearer business.token.1").isEmpty());
    }

    @Test
    void wrongAudienceOrMode_isRejected() {
        UUID owner = UUID.randomUUID();
        stubJwt(jwt("wrong.aud.1", owner, "web", "runner", "desktop-hosted", 600, "jti-aud"));

        assertTrue(authenticator.authenticate("Bearer wrong.aud.1").isEmpty());

        stubJwt(jwt("wrong.mode.1", owner, "runner", "runner", "cli", 600, "jti-mode"));
        assertTrue(authenticator.authenticate("Bearer wrong.mode.1").isEmpty());
    }

    @Test
    void ownerToken_ttlOverLimit_isRejected() {
        UUID owner = UUID.randomUUID();
        stubJwt(jwt("long.ttl.1", owner, "runner", "runner", "desktop-hosted", 601, "jti-ttl"));

        assertTrue(authenticator.authenticate("Bearer long.ttl.1").isEmpty());
    }

    @Test
    void revokedOwner_isRejectedAndInvalidatesLiveConnection() {
        UUID owner = UUID.randomUUID();
        stubJwt(jwt("revoked.token.1", owner, "runner", "runner", "desktop-hosted", 600, "jti-revoked.token.1"));
        RunnerIdentity identity = authenticator.authenticate("Bearer revoked.token.1").orElseThrow();
        assertTrue(authenticator.isStillValid(identity));

        revocationStore.revokeOwner(owner);
        assertFalse(authenticator.isStillValid(identity));
    }

    @Test
    void sharedKey_validIsAcceptedAndRevokedIsRejected() {
        RunnerIdentity identity = authenticator.authenticate(
                "Bearer " + properties.getSharedKey()).orElseThrow();
        assertTrue(identity.isShared());
        assertTrue(authenticator.isStillValid(identity));

        assertTrue(authenticator.authenticate("Bearer wrong-shared-key").isEmpty());
        properties.setSharedKeyRevoked(true);
        assertTrue(authenticator.authenticate("Bearer " + properties.getSharedKey()).isEmpty());
        assertFalse(authenticator.isStillValid(identity));
    }

    @Test
    void emptySharedKey_failsClosed() {
        properties.setSharedKey("");
        assertTrue(authenticator.authenticate("Bearer anything").isEmpty());
        assertTrue(authenticator.authenticate(null).isEmpty());
    }

    private void stubJwt(Jwt jwt) {
        when(jwtTokenProvider.parseToken(anyString())).thenReturn(jwt);
    }

    private static Jwt jwt(String tokenValue, UUID owner, String audience, String type,
                           String mode, int ttlSeconds, String jti) {
        Instant issuedAt = Instant.now().minusSeconds(1);
        Instant expiresAt = issuedAt.plusSeconds(ttlSeconds);
        Map<String, Object> claims = Map.of(
                "sub", owner.toString(),
                "aud", audience,
                "type", type,
                "mode", mode,
                "jti", jti);
        return new Jwt(tokenValue, issuedAt, expiresAt, Map.of("alg", "HS256"), claims);
    }
}
