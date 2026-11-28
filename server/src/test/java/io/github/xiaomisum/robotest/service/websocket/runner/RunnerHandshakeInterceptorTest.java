package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.config.RunnerProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 建连前鉴权回归：失败不建连、凭据不进 attributes 原文、Origin 白名单。 */
@ExtendWith(MockitoExtension.class)
class RunnerHandshakeInterceptorTest {

    @Mock
    private RunnerCredentialAuthenticator authenticator;
    @Mock
    private ServerHttpRequest request;
    @Mock
    private ServerHttpResponse response;
    @Mock
    private WebSocketHandler wsHandler;

    private RunnerProperties properties;
    private RunnerHandshakeInterceptor interceptor;

    @BeforeEach
    void setUp() {
        properties = new RunnerProperties();
        interceptor = new RunnerHandshakeInterceptor(authenticator, properties);
    }

    @Test
    void validCredential_writesIdentityOnly() {
        UUID owner = UUID.randomUUID();
        RunnerIdentity identity = new RunnerIdentity("ownerToken", RunnerConstants.MODE_DESKTOP_HOSTED,
                owner, "jti-1");
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer owner-token-value");
        when(request.getHeaders()).thenReturn(headers);
        when(authenticator.authenticate("Bearer owner-token-value")).thenReturn(Optional.of(identity));

        Map<String, Object> attributes = new HashMap<>();
        assertEquals(true, interceptor.beforeHandshake(request, response, wsHandler, attributes));
        assertEquals(identity, attributes.get(RunnerHandshakeInterceptor.IDENTITY_ATTRIBUTE));
        assertFalse(attributes.toString().contains("owner-token-value"));
        verify(response, never()).setStatusCode(org.mockito.ArgumentMatchers.any(HttpStatusCode.class));
    }

    @Test
    void invalidCredential_rejectsBeforeHandshake() {
        HttpHeaders headers = new HttpHeaders();
        when(request.getHeaders()).thenReturn(headers);
        when(authenticator.authenticate(null)).thenReturn(Optional.empty());

        Map<String, Object> attributes = new HashMap<>();
        assertFalse(interceptor.beforeHandshake(request, response, wsHandler, attributes));
        verify(response).setStatusCode(HttpStatus.UNAUTHORIZED);
        assertEquals(0, attributes.size());
    }

    @Test
    void originOutsideWhitelist_rejectsWithoutAuthenticating() {
        properties.setAllowedOrigins(java.util.List.of("https://allowed.example.com"));
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.ORIGIN, "https://evil.example.com");
        when(request.getHeaders()).thenReturn(headers);

        Map<String, Object> attributes = new HashMap<>();
        assertFalse(interceptor.beforeHandshake(request, response, wsHandler, attributes));
        verify(response).setStatusCode(HttpStatus.FORBIDDEN);
        verify(authenticator, never()).authenticate(anyString());
    }

    @Test
    void missingOrigin_isAllowedForNonBrowserClient() {
        properties.setAllowedOrigins(java.util.List.of("https://allowed.example.com"));
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "shared-key");
        when(request.getHeaders()).thenReturn(headers);
        when(authenticator.authenticate("shared-key")).thenReturn(Optional.of(
                new RunnerIdentity("sharedKey", RunnerConstants.MODE_CLI, null, "shared")));

        Map<String, Object> attributes = new HashMap<>();
        assertTrue(interceptor.beforeHandshake(request, response, wsHandler, attributes));
        assertInstanceOf(RunnerIdentity.class,
                attributes.get(RunnerHandshakeInterceptor.IDENTITY_ATTRIBUTE));
    }
}
