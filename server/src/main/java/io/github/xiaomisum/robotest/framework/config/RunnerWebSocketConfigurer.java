package io.github.xiaomisum.robotest.framework.config;

import io.github.xiaomisum.robotest.service.websocket.runner.RunnerHandshakeInterceptor;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerHandler;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * Runner 注册控制面独立端点（AI UI 详设 4.1）。
 * <p>不复用文档协作 WS 的配置、用户 JWT 拦截器或按用户路由的会话管理器；
 * 这里只注册 /ws/runner 与专用握手拦截器。
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
@EnableConfigurationProperties(RunnerProperties.class)
public class RunnerWebSocketConfigurer implements WebSocketConfigurer {

    public static final String ENDPOINT = "/ws/runner";

    private final RunnerProperties properties;
    private final RunnerHandler handler;
    private final RunnerHandshakeInterceptor interceptor;

    public RunnerWebSocketConfigurer(RunnerProperties properties, RunnerHandler handler,
                                     RunnerHandshakeInterceptor interceptor) {
        properties.validate();
        this.properties = properties;
        this.handler = handler;
        this.interceptor = interceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, ENDPOINT)
                .addInterceptors(interceptor)
                .setAllowedOrigins(properties.allowedOriginsArray());
    }
}
