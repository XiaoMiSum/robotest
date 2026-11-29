package io.github.xiaomisum.robotest.framework.config;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 安全规范 6.2 桌面端 CORS 例外：只放行 app://robotest，且不改变其他 Origin 的既有行为。
 */
class DesktopCorsConfigurationTest {

    private final UrlBasedCorsConfigurationSource source = DesktopCorsConfiguration.corsConfigurationSource();
    private final DesktopCorsFilter filter = new DesktopCorsFilter(source, DesktopCorsConfiguration.DESKTOP_ORIGIN);

    @Test
    void configurationIsNarrow() {
        CorsConfiguration configuration = DesktopCorsConfiguration.desktopCorsConfiguration();

        assertEquals(DesktopCorsConfiguration.DESKTOP_ORIGIN, configuration.checkOrigin(DesktopCorsConfiguration.DESKTOP_ORIGIN));
        assertNull(configuration.checkOrigin("https://evil.example"));
        assertNull(configuration.checkOrigin("null"));
        assertFalse(configuration.getAllowedOrigins().contains("*"));
        assertFalse(configuration.getAllowedOrigins().contains("null"));
        assertTrue(configuration.getAllowedMethods().containsAll(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")));
        assertFalse(configuration.getAllowedMethods().contains("*"));
        assertTrue(configuration.getAllowedHeaders().containsAll(List.of(
                HttpHeaders.CONTENT_TYPE, HttpHeaders.AUTHORIZATION,
                "X-Active-Workspace", "X-Active-Project", "X-Refresh-Token")));
        assertTrue(configuration.getExposedHeaders().contains(HttpHeaders.CONTENT_DISPOSITION));
        assertEquals(Boolean.FALSE, configuration.getAllowCredentials());
    }

    @Test
    void preflightForTrustedOriginIsAllowed() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", "/api/auth/login");
        request.addHeader(HttpHeaders.ORIGIN, DesktopCorsConfiguration.DESKTOP_ORIGIN);
        request.addHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST");
        request.addHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                "content-type,authorization,x-active-workspace,x-active-project,x-refresh-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNull(chain.getRequest(), "预检应由 CORS 过滤器直接响应，不进入安全链");
        assertEquals(DesktopCorsConfiguration.DESKTOP_ORIGIN,
                response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        assertTrue(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS).contains("POST"));
        assertTrue(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS).contains("OPTIONS"));
        for (String header : List.of("content-type", "authorization", "x-active-workspace", "x-active-project", "x-refresh-token")) {
            assertTrue(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS).contains(header), header);
        }
        assertNull(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }

    @Test
    void actualRequestForTrustedOriginGetsHeadersAndContinues() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/files/1/download");
        request.addHeader(HttpHeaders.ORIGIN, DesktopCorsConfiguration.DESKTOP_ORIGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest());
        assertEquals(DesktopCorsConfiguration.DESKTOP_ORIGIN,
                response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        assertTrue(response.getHeader(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS)
                .contains(HttpHeaders.CONTENT_DISPOSITION));
        assertNull(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }

    @Test
    void otherOriginsPassThroughWithoutCorsHeaders() throws Exception {
        for (String origin : new String[]{"https://evil.example", "null", "http://localhost:5173", null}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/auth/login");
            if (origin != null) {
                request.addHeader(HttpHeaders.ORIGIN, origin);
            }
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(request, response, chain);

            assertNotNull(chain.getRequest(), "非受信 Origin 必须原样透传：" + origin);
            assertNull(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN), "不得许可：" + origin);
        }
    }

    @Test
    void screenshotUploadDoesNotGrantDesktopCors() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", "/api/ai/runner/screenshots");
        request.addHeader(HttpHeaders.ORIGIN, DesktopCorsConfiguration.DESKTOP_ORIGIN);
        request.addHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest());
        assertNull(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void onlyApiPathsAreCorsHandled() {
        assertNotNull(source.getCorsConfiguration(new MockHttpServletRequest("GET", "/api/auth/login")));
        assertNull(source.getCorsConfiguration(new MockHttpServletRequest("GET", "/ws/documents/room")));
        assertNull(source.getCorsConfiguration(new MockHttpServletRequest("GET", "/index.html")));
    }
}
