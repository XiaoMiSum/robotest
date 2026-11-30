package io.github.xiaomisum.robotest.service.websocket.runner;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerOwnerTokenRespDTO;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.exception.GlobalErrorCodeConstants;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;
import xyz.migoo.framework.security.config.SecurityProperties;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 桌面版执行端注册凭据签发（AI UI 详设 3.13）：复用框架 JWT 签名配置并按Runner握手口径设定声明。
 * <p>凭据只证明实例身份，不携带业务权限；重连需重新签发，握手时 jti 一次性消费。
 */
@Component
public class RunnerOwnerTokenIssuer {

    private static final String RUNNER_AUDIENCE = "runner";
    private static final String TOKEN_TYPE = "runner";
    private static final Duration TTL = Duration.ofMinutes(10);

    private final JwtEncoder jwtEncoder;

    public RunnerOwnerTokenIssuer(SecurityProperties securityProperties) {
        SecretKey key = new SecretKeySpec(
                securityProperties.getJwt().getSecretKey().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.jwtEncoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    /** 按当前登录用户签发短时凭据；未认证不签发。 */
    public RunnerOwnerTokenRespDTO issue(UUID ownerId) {
        if (ownerId == null) {
            throw ServiceExceptionUtil.get(GlobalErrorCodeConstants.UNAUTHORIZED);
        }

        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(ownerId.toString())
                .claim("userId", ownerId.toString())
                .claim("type", TOKEN_TYPE)
                .claim("mode", RunnerConstants.MODE_DESKTOP_HOSTED)
                .audience(List.of(RUNNER_AUDIENCE))
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(now.plus(TTL))
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();

        RunnerOwnerTokenRespDTO response = new RunnerOwnerTokenRespDTO();
        response.setToken(token);
        response.setExpiresIn((int) TTL.toSeconds());
        return response;
    }
}
