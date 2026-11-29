package io.github.xiaomisum.robotest.framework.config;

import io.github.xiaomisum.robotest.service.websocket.runner.RunnerScreenshotService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.io.IOException;

/**
 * 只对受信桌面端 Origin 生效的 CORS 过滤器：其余 Origin（同源、Vite 代理、未知来源）
 * 完全透传，保持既有认证、授权与响应行为不变。
 */
final class DesktopCorsFilter extends CorsFilter {

    private final String trustedOrigin;

    DesktopCorsFilter(CorsConfigurationSource source, String trustedOrigin) {
        super(source);
        this.trustedOrigin = trustedOrigin;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!trustedOrigin.equals(request.getHeader(HttpHeaders.ORIGIN))
                || request.getRequestURI().equals(request.getContextPath() + RunnerScreenshotService.PATH)) {
            chain.doFilter(request, response);
            return;
        }
        super.doFilterInternal(request, response, chain);
    }
}
