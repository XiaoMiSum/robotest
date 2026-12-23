package io.github.xiaomisum.robotest.framework.security;

import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.service.runner.RunnerCredentialIssuer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import xyz.migoo.framework.security.core.AuthUserDetails;
import xyz.migoo.framework.security.core.authentication.AuthUserDetailsFetcher;

/**
 * Runner 截图上传凭据鉴权装配（文件管理详设 4.12、5.1）。
 * <p>仅对三个文件端点生效。过滤器排在安全过滤链之后（匿名上下文已建立），设置登录用户后可被方法级安全读取；
 * 对应 URL 在 {@code migoo.security.permit-all-urls} 中放行，由本过滤器负责鉴权收口。
 */
@Configuration(proxyBeanMethods = false)
public class RunnerUploadAuthConfiguration {

    @Bean
    public FilterRegistrationBean<RunnerUploadAuthFilter> runnerUploadAuthFilter(
            RunnerCredentialIssuer credentials, AiTaskMapper taskMapper,
            AuthUserDetailsFetcher<? extends AuthUserDetails<?, ?>> userDetailsFetcher) {
        FilterRegistrationBean<RunnerUploadAuthFilter> registration = new FilterRegistrationBean<>(
                new RunnerUploadAuthFilter(credentials, taskMapper, userDetailsFetcher));
        // servlet URL 模式不支持路径中段通配符（如 /api/files/*/abort），故按前缀注册，
        // 由过滤器内部仅对三个上传端点收口，其余文件接口直接透传（详设 4.12）
        registration.addUrlPatterns("/api/files/*");
        registration.setName("runnerUploadAuthFilter");
        // 必须晚于安全过滤链（默认 -100），否则上下文会被 SecurityContextHolderFilter 重置
        registration.setOrder(Ordered.LOWEST_PRECEDENCE);
        return registration;
    }
}
