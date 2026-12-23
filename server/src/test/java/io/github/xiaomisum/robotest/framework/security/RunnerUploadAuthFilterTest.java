package io.github.xiaomisum.robotest.framework.security;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.service.runner.RunnerCredentialIssuer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import xyz.migoo.framework.common.exception.GlobalErrorCodeConstants;
import xyz.migoo.framework.security.core.AuthUserDetails;
import xyz.migoo.framework.security.core.authentication.AuthUserDetailsFetcher;

import jakarta.servlet.FilterChain;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Runner 上传凭据过滤器路由（详设 4.12）：上传凭据仅对三个上传端点生效；
 * 其它文件接口透传，避免越权；上传端点对用户登录态兜底鉴权。
 */
@ExtendWith(MockitoExtension.class)
class RunnerUploadAuthFilterTest {

    private static final String CRED = "upcred";
    private static final String USER_TOKEN = "usertoken";

    @Mock
    private RunnerCredentialIssuer credentials;
    @Mock
    private AiTaskMapper taskMapper;

    @SuppressWarnings("rawtypes")
    private AuthUserDetailsFetcher userDetailsFetcher;

    private RunnerUploadAuthFilter filter;
    private final AtomicBoolean chainCalled = new AtomicBoolean(false);
    private final FilterChain chain = (req, res) -> chainCalled.set(true);

    @BeforeEach
    @SuppressWarnings({"unchecked", "rawtypes"})
    void setUp() {
        userDetailsFetcher = mock(AuthUserDetailsFetcher.class);
        filter = new RunnerUploadAuthFilter(credentials, taskMapper, userDetailsFetcher);
        chainCalled.set(false);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void stubUploadCredential(UUID taskId) {
        when(credentials.tokenType(CRED)).thenReturn(RunnerCredentialIssuer.UPLOAD_TOKEN_TYPE);
        when(credentials.verifyUploadCredential(CRED)).thenReturn(
                new RunnerCredentialIssuer.UploadClaims(taskId, UUID.randomUUID(), UUID.randomUUID(),
                        UUID.randomUUID(), "jti", 0L));
    }

    @Test
    void uploadCredential_onAbortEndpoint_authenticatesAndProceeds() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID submittedBy = UUID.randomUUID();
        stubUploadCredential(taskId);
        AiTask task = new AiTask();
        task.setSubmittedBy(submittedBy);
        when(taskMapper.selectById(taskId)).thenReturn(task);

        MockHttpServletRequest request = new MockHttpServletRequest("POST",
                "/api/files/" + UUID.randomUUID() + "/abort");
        request.addHeader("Authorization", "Bearer " + CRED);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertTrue(chainCalled.get());
        assertTrue(Boolean.TRUE.equals(request.getAttribute(RunnerUploadAuthFilter.UPLOAD_AUTH_ATTRIBUTE)));
        verify(credentials).verifyUploadCredential(CRED);
    }

    @Test
    void uploadCredential_onNonUploadEndpoint_isRejected() throws Exception {
        UUID taskId = UUID.randomUUID();
        when(credentials.tokenType(CRED)).thenReturn(RunnerCredentialIssuer.UPLOAD_TOKEN_TYPE);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/files");
        request.addHeader("Authorization", "Bearer " + CRED);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertFalse(chainCalled.get());
        verify(credentials, never()).verifyUploadCredential(any());
        assertTrue(response.getContentAsString()
                .contains(String.valueOf(ErrorCodeConstants.FILE_NOT_FOUND.code())));
    }

    @Test
    void userToken_onUploadEndpoint_isVerifiedAndProceeds() throws Exception {
        when(credentials.tokenType(USER_TOKEN)).thenReturn(null);
        when(userDetailsFetcher.verifyToken(USER_TOKEN)).thenReturn(mock(AuthUserDetails.class));

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/files/upload-intents");
        request.addHeader("Authorization", "Bearer " + USER_TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertTrue(chainCalled.get());
        verify(userDetailsFetcher).verifyToken(USER_TOKEN);
    }

    @Test
    void noAuth_onUploadEndpoint_isUnauthorized() throws Exception {
        when(credentials.tokenType(null)).thenReturn(null);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/files/upload-intents");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertFalse(chainCalled.get());
        assertTrue(response.getContentAsString()
                .contains(String.valueOf(GlobalErrorCodeConstants.UNAUTHORIZED.code())));
    }

    @Test
    void noAuth_onNonUploadEndpoint_passesThrough() throws Exception {
        when(credentials.tokenType(null)).thenReturn(null);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/files");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        // 非上传端点交由安全过滤链结果，过滤器直接透传，不做二次鉴权
        assertTrue(chainCalled.get());
    }
}
