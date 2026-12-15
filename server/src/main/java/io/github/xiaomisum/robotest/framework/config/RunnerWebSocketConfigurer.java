package io.github.xiaomisum.robotest.framework.config;

import io.github.xiaomisum.robotest.service.websocket.runner.RunnerHandshakeInterceptor;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerHandler;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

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

    /**
     * 容器默认单帧 8KB，而 observe.result 携带的元素快照按 128KB 裁剪，
     * 超限即 1009 断连并连带释放批次租约（表现为「Runner 会话不可用」），故按部署配置抬高上限。
     * 该设置是容器级默认值，对同容器其他端点同样生效。
     */
    @Bean
    public ServletServerContainerFactoryBean webSocketContainer(RunnerProperties properties) {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(properties.getMaxFrameBytes());
        container.setMaxBinaryMessageBufferSize(properties.getMaxFrameBytes());
        return container;
    }
}
