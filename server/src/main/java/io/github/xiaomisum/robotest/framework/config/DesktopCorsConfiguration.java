package io.github.xiaomisum.robotest.framework.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * 桌面端 CORS 例外（安全规范 6.2）：Electron 内置前端使用 app://robotest 协议，无法沿用同源部署。
 * 仅对该精确 Origin 的 /api/** 业务 HTTP 返回许可头；框架安全链与 Bearer 认证保持不变。
 */
@Configuration(proxyBeanMethods = false)
public class DesktopCorsConfiguration {

    public static final String DESKTOP_ORIGIN = "app://robotest";
    static final String API_PATH_PATTERN = "/api/**";

    @Bean
    FilterRegistrationBean<DesktopCorsFilter> desktopCorsFilterRegistration() {
        DesktopCorsFilter filter = new DesktopCorsFilter(corsConfigurationSource(), DESKTOP_ORIGIN);
        FilterRegistrationBean<DesktopCorsFilter> registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/api/*");
        // 预检必须在安全链的认证拦截之前完成，否则匿名 OPTIONS 无法到达 Spring MVC
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    static UrlBasedCorsConfigurationSource corsConfigurationSource() {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration(API_PATH_PATTERN, desktopCorsConfiguration());
        return source;
    }

    static CorsConfiguration desktopCorsConfiguration() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(List.of(DESKTOP_ORIGIN));
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of(
                HttpHeaders.CONTENT_TYPE,
                HttpHeaders.AUTHORIZATION,
                "X-Active-Workspace",
                "X-Active-Project",
                "X-Refresh-Token"));
        configuration.setExposedHeaders(List.of(
                HttpHeaders.CONTENT_DISPOSITION,
                HttpHeaders.CONTENT_LENGTH,
                HttpHeaders.ETAG,
                HttpHeaders.LAST_MODIFIED));
        configuration.setAllowCredentials(false);
        configuration.setMaxAge(1800L);
        return configuration;
    }
}
