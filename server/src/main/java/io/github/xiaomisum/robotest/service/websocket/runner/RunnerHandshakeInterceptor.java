package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.config.RunnerProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;
import java.util.Optional;

/**
 * Runner 独立通道握手鉴权（Runner 详设 3.1）。
 * <p>凭据校验发生在建连前；失败只写 HTTP 状态，不建立 WebSocket 会话、不回 error 帧。
 * 首帧 mode 与凭据允许模式的交叉校验在 {@link RunnerHandler} 完成。
 */
@Slf4j
@Component
public class RunnerHandshakeInterceptor implements HandshakeInterceptor {

    public static final String IDENTITY_ATTRIBUTE = "runnerIdentity";

    private final RunnerCredentialAuthenticator authenticator;
    private final RunnerProperties properties;

    public RunnerHandshakeInterceptor(RunnerCredentialAuthenticator authenticator, RunnerProperties properties) {
        this.authenticator = authenticator;
        this.properties = properties;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        String origin = request.getHeaders().getFirst(HttpHeaders.ORIGIN);
        if (!properties.isOriginAllowed(origin)) {
            log.warn("[RunnerHandshake][Origin 不在白名单，拒绝握手]");
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }

        Optional<RunnerIdentity> identity =
                authenticator.authenticate(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
        if (identity.isEmpty()) {
            log.warn("[RunnerHandshake][注册凭据校验失败，拒绝握手]");
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        RunnerIdentity resolved = identity.get();
        attributes.put(IDENTITY_ATTRIBUTE, resolved);
        // 只记录身份元数据，凭据原文不进日志
        log.info("[RunnerHandshake][握手成功][mode={}, owner={}]",
                resolved.expectedMode(), resolved.ownerId());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // 凭据已在 beforeHandshake 完成校验，此处不补鉴权
    }
}
