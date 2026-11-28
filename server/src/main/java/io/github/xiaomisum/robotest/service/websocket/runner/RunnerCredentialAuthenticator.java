package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.config.RunnerProperties;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.security.core.authentication.JwtTokenProvider;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Runner 注册凭据校验（Runner 详设 3.1）。
 * <p>凭据只在握手头出现；本类不写日志凭据、不把业务 access token 当作 runner 凭据。
 * ownerToken 的受众、TTL、一次性 jti 与撤销状态在此收口；sharedKey 只证明实例身份。
 */
@Component
public class RunnerCredentialAuthenticator {

    private static final String CREDENTIAL_OWNER = "ownerToken";
    private static final String CREDENTIAL_SHARED = "sharedKey";
    private static final String SHARED_CREDENTIAL_KEY = "shared";
    private static final String RUNNER_AUDIENCE = "runner";
    private static final String RUNNER_TOKEN_TYPE = "runner";
    private static final Duration MAX_OWNER_TOKEN_TTL = Duration.ofMinutes(10);
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

    private final JwtTokenProvider jwtTokenProvider;
    private final RunnerProperties properties;
    private final RunnerTokenRevocationStore revocationStore;

    public RunnerCredentialAuthenticator(JwtTokenProvider jwtTokenProvider,
                                         RunnerProperties properties,
                                         RunnerTokenRevocationStore revocationStore) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.properties = properties;
        this.revocationStore = revocationStore;
    }

    /** 建连前校验；返回空即拒绝握手。 */
    public Optional<RunnerIdentity> authenticate(String authorizationHeader) {
        String credential = stripBearer(authorizationHeader);
        if (credential == null || credential.isEmpty()) {
            return Optional.empty();
        }
        return isJwtShape(credential)
                ? authenticateOwnerToken(credential)
                : authenticateSharedKey(credential);
    }

    /** 连接存续期的吊销复查：sharedKey 即时吊销，ownerToken 可按 jti / 用户撤销。 */
    public boolean isStillValid(RunnerIdentity identity) {
        if (identity == null) {
            return false;
        }
        if (identity.isShared()) {
            String key = properties.getSharedKey();
            return key != null && !key.isBlank() && !properties.isSharedKeyRevoked();
        }
        return !revocationStore.isRevoked(identity.credentialKey(), identity.ownerId());
    }

    private Optional<RunnerIdentity> authenticateOwnerToken(String token) {
        try {
            Jwt jwt = jwtTokenProvider.parseToken(token);
            if (!hasRunnerAudience(jwt) || !hasRunnerTokenType(jwt)) {
                return Optional.empty();
            }
            if (!RunnerConstants.MODE_DESKTOP_HOSTED.equals(jwt.getClaimAsString("mode"))) {
                return Optional.empty();
            }
            UUID ownerId = parseUuid(jwt.getSubject());
            String jti = jwt.getId();
            Instant issuedAt = jwt.getIssuedAt();
            Instant expiresAt = jwt.getExpiresAt();
            if (ownerId == null || jti == null || jti.isBlank() || issuedAt == null || expiresAt == null) {
                return Optional.empty();
            }
            Instant now = Instant.now();
            if (issuedAt.isAfter(now.plus(CLOCK_SKEW)) || !expiresAt.isAfter(now)) {
                return Optional.empty();
            }
            Duration ttl = Duration.between(issuedAt, expiresAt);
            if (ttl.isZero() || ttl.isNegative() || ttl.compareTo(MAX_OWNER_TOKEN_TTL) > 0) {
                return Optional.empty();
            }
            if (!revocationStore.consume(jti)) {
                return Optional.empty();
            }
            return Optional.of(new RunnerIdentity(CREDENTIAL_OWNER,
                    RunnerConstants.MODE_DESKTOP_HOSTED, ownerId, jti));
        } catch (RuntimeException ignored) {
            // 凭据原文不进入日志或异常堆栈（安全规范 6.4）
            return Optional.empty();
        }
    }

    private Optional<RunnerIdentity> authenticateSharedKey(String credential) {
        String expected = properties.getSharedKey();
        if (expected == null || expected.isBlank() || properties.isSharedKeyRevoked()) {
            return Optional.empty();
        }
        if (!constantTimeEquals(expected, credential)) {
            return Optional.empty();
        }
        return Optional.of(new RunnerIdentity(CREDENTIAL_SHARED,
                RunnerConstants.MODE_CLI, null, SHARED_CREDENTIAL_KEY));
    }

    private static boolean hasRunnerAudience(Jwt jwt) {
        if (jwt.getAudience() != null && jwt.getAudience().contains(RUNNER_AUDIENCE)) {
            return true;
        }
        return RUNNER_AUDIENCE.equals(jwt.getClaimAsString("aud"));
    }

    /** 业务 access / refresh token 的 type 分别为 access / refresh，必须隔离。 */
    private static boolean hasRunnerTokenType(Jwt jwt) {
        String type = jwt.getClaimAsString("type");
        return type == null || RUNNER_TOKEN_TYPE.equals(type);
    }

    private static UUID parseUuid(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String stripBearer(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            value = value.substring(7).trim();
        }
        return value.isEmpty() ? null : value;
    }

    private static boolean isJwtShape(String credential) {
        int dots = 0;
        for (int i = 0; i < credential.length(); i++) {
            if (credential.charAt(i) == '.') {
                dots++;
                if (dots > 2) {
                    return false;
                }
            }
        }
        return dots == 2;
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] left = digest.digest(expected.getBytes(StandardCharsets.UTF_8));
            byte[] right = digest.digest(actual.getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(left, right);
        } catch (NoSuchAlgorithmException ignored) {
            return false;
        }
    }
}
