package io.github.xiaomisum.robotest.framework.config;

import io.github.xiaomisum.robotest.service.websocket.runner.RunnerConstants;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerHandler;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerHandshakeInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

/**
 * Runner 单次会话端点（AI UI 详设 4.1）。
 * <p>不复用文档协作 WS 的配置、用户 JWT 拦截器或按用户路由的会话管理器。Origin 白名单来自数据库
 * 编排配置，在握手拦截器内精确匹配；此地以通配放行交由拦截器裁决，避免配置变更需要重启。
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
public class RunnerWebSocketConfigurer implements WebSocketConfigurer {

    public static final String ENDPOINT = "/ws/runner";

    private final RunnerHandler handler;
    private final RunnerHandshakeInterceptor interceptor;

    public RunnerWebSocketConfigurer(RunnerHandler handler, RunnerHandshakeInterceptor interceptor) {
        this.handler = handler;
        this.interceptor = interceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // 不注册 Spring 自带 Origin 拦截器（allowedOrigins 留空）；Origin 白名单来自数据库配置，
        // 由 RunnerHandshakeInterceptor 精确匹配，配置变更无需重启。
        registry.addHandler(handler, ENDPOINT)
                .addInterceptors(interceptor);
    }

    /**
     * 通道容器层单帧硬上限固定为保护值（8MB）；真正业务上限按数据库 {@code max_frame_bytes} 在
     * {@link RunnerHandler} 内校验。该设置是容器级默认值，对同容器其他端点同样生效。
     */
    @Bean
    public ServletServerContainerFactoryBean webSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(RunnerConstants.CONTAINER_MAX_FRAME_BYTES);
        container.setMaxBinaryMessageBufferSize(RunnerConstants.CONTAINER_MAX_FRAME_BYTES);
        return container;
    }
}
