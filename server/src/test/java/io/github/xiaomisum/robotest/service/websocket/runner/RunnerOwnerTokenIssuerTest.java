package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerOwnerTokenRespDTO;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import xyz.migoo.framework.common.exception.GlobalErrorCodeConstants;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.security.config.SecurityProperties;
import xyz.migoo.framework.security.core.authentication.JJwtTokenProvider;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ownerToken 只证明 desktop-hosted 实例身份，受众与 TTL 须与握手校验一致（详设 3.13）。 */
class RunnerOwnerTokenIssuerTest {

    private static final String SECRET = "runner-owner-token-test-secret-1234567890";

    private RunnerOwnerTokenIssuer issuer() {
        return new RunnerOwnerTokenIssuer(securityProperties());
    }

    @Test
    void issue_createsRunnerScopedOneTimeToken() {
        UUID owner = UUID.randomUUID();

        RunnerOwnerTokenRespDTO response = issuer().issue(owner);
        Jwt parsed = new JJwtTokenProvider(securityProperties()).parseToken(response.getToken());

        assertEquals(owner.toString(), parsed.getSubject());
        assertTrue(parsed.getAudience().contains("runner"));
        assertEquals("runner", parsed.getClaimAsString("type"));
        assertEquals("desktop-hosted", parsed.getClaimAsString("mode"));
        assertNotNull(parsed.getId());
        assertTrue(Duration.between(parsed.getIssuedAt(), parsed.getExpiresAt()).equals(Duration.ofMinutes(10)));
        assertEquals(600, response.getExpiresIn());
    }

    @Test
    void issue_withoutOwner_isRejected() {
        ServiceException exception = assertThrows(ServiceException.class, () -> issuer().issue(null));

        assertEquals(GlobalErrorCodeConstants.UNAUTHORIZED.code(), exception.getCode());
    }

    private SecurityProperties securityProperties() {
        SecurityProperties properties = new SecurityProperties();
        SecurityProperties.Jwt jwt = new SecurityProperties.Jwt();
        jwt.setSecretKey(SECRET);
        properties.setJwt(jwt);
        return properties;
    }
}
