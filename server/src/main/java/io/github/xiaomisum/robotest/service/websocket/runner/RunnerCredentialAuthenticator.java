package io.github.xiaomisum.robotest.service.websocket.runner;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.security.core.authentication.JwtTokenProvider;

import java.util.Optional;
import java.util.UUID;

/**
 * Runner 握手身份解析（Runner 详设 3.1）。
 * <p>公共 CLI 实例不带凭据；desktop-hosted 复用登录态业务 access token 验签，
 * 仅取其 userId 作为实例归属。凭据原文不写日志、不进 attributes。
 */
@Component
public class RunnerCredentialAuthenticator {

    private static final String BUSINESS_ACCESS_TOKEN_TYPE = "access";

    private final JwtTokenProvider jwtTokenProvider;

    public RunnerCredentialAuthenticator(JwtTokenProvider jwtTokenProvider) {
        this.jwtTokenProvider = jwtTokenProvider;
    }

    /** 建连前解析；无 Authorization 视为公共 CLI，有凭据则必须是有效业务 access token。 */
    public Optional<RunnerIdentity> authenticate(String authorizationHeader) {
        String credential = stripBearer(authorizationHeader);
        if (credential == null) {
            return Optional.of(new RunnerIdentity(RunnerConstants.MODE_CLI, null));
        }
        try {
            Jwt jwt = jwtTokenProvider.parseToken(credential);
            if (!BUSINESS_ACCESS_TOKEN_TYPE.equals(jwt.getClaimAsString("type"))) {
                return Optional.empty();
            }
            UUID ownerId = parseUuid(jwt.getClaimAsString("userId"));
            if (ownerId == null) {
                ownerId = parseUuid(jwt.getSubject());
            }
            if (ownerId == null) {
                return Optional.empty();
            }
            return Optional.of(new RunnerIdentity(RunnerConstants.MODE_DESKTOP_HOSTED, ownerId));
        } catch (RuntimeException ignored) {
            // 凭据原文不进入日志或异常堆栈（安全规范 6.4）
            return Optional.empty();
        }
    }

    /** 连接存续期只复核身份形态；业务 token 的登出撤销由框架按请求处理。 */
    public boolean isStillValid(RunnerIdentity identity) {
        if (identity == null) {
            return false;
        }
        return identity.isShared() ? identity.ownerId() == null : identity.ownerId() != null;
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
}
