package io.github.xiaomisum.robotest.framework.security;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.service.runner.RunnerCredentialIssuer;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import xyz.migoo.framework.common.exception.GlobalErrorCodeConstants;
import xyz.migoo.framework.common.pojo.Result;
import xyz.migoo.framework.common.util.JsonUtils;
import xyz.migoo.framework.security.core.AuthUserDetails;
import xyz.migoo.framework.security.core.authentication.AuthUserDetailsFetcher;
import xyz.migoo.framework.security.core.util.SecurityFrameworkUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Runner 截图上传凭据鉴权（文件管理详设 4.12、5.1）。
 * <p>仅覆盖三个文件端点（upload-intents / complete / abort）：携带服务端会话内下发的批次级短时上传凭据时，
 * 以任务提交人身份执行；否则回落到用户 access token。上传凭据验签失败或任务不存在一律按
 * {@code FILE_NOT_FOUND} 响应，避免探测；凭据原文不落日志。
 * <p>该过滤器位于安全过滤链之后（应用上下文匿名上下文已就绪），因此在此设置登录用户可被方法级安全读取。
 */
public class RunnerUploadAuthFilter implements Filter {

    /** 上传凭据请求标记：控制器据此把 upload-intents 用途限制为 runner-screenshot。 */
    public static final String UPLOAD_AUTH_ATTRIBUTE = "robotest.runnerUploadAuth";

    public static final String UPLOAD_CREDENTIAL_HEADER = "X-Upload-Credential";

    /** 上传凭据仅在三个上传端点生效：upload-intents、{id}/complete、{id}/abort（详设 4.12）。 */
    private static final Pattern UPLOAD_ENDPOINT =
            Pattern.compile("^/api/files/(?:upload-intents|[^/]+/(?:complete|abort))$");

    private final RunnerCredentialIssuer credentials;
    private final AiTaskMapper taskMapper;
    private final AuthUserDetailsFetcher<? extends AuthUserDetails<?, ?>> userDetailsFetcher;

    public RunnerUploadAuthFilter(RunnerCredentialIssuer credentials, AiTaskMapper taskMapper,
                                  AuthUserDetailsFetcher<? extends AuthUserDetails<?, ?>> userDetailsFetcher) {
        this.credentials = credentials;
        this.taskMapper = taskMapper;
        this.userDetailsFetcher = userDetailsFetcher;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest httpRequest)
                || !(response instanceof HttpServletResponse httpResponse)) {
            chain.doFilter(request, response);
            return;
        }
        boolean uploadEndpoint = UPLOAD_ENDPOINT.matcher(resolvePath(httpRequest)).matches();
        String explicit = httpRequest.getHeader(UPLOAD_CREDENTIAL_HEADER);
        String bearer = SecurityFrameworkUtils.obtainAuthorization(httpRequest, "Authorization");
        boolean uploadCandidate = StringUtils.hasText(explicit)
                || RunnerCredentialIssuer.UPLOAD_TOKEN_TYPE.equals(credentials.tokenType(bearer));
        if (uploadCandidate) {
            // 上传凭据只授权三个上传端点；命中其它文件接口一律按不存在处理，避免凭据越权读取或删除其它文件
            if (!uploadEndpoint) {
                writeResult(httpResponse, Result.error(ErrorCodeConstants.FILE_NOT_FOUND));
                return;
            }
            String token = StringUtils.hasText(explicit) ? explicit.trim() : bearer;
            RunnerCredentialIssuer.UploadClaims claims = credentials.verifyUploadCredential(token);
            AiTask task = claims == null ? null : taskMapper.selectById(claims.taskId());
            if (task == null || task.getSubmittedBy() == null) {
                writeResult(httpResponse, Result.error(ErrorCodeConstants.FILE_NOT_FOUND));
                return;
            }
            authenticateAs(httpRequest, task.getSubmittedBy());
            httpRequest.setAttribute(UPLOAD_AUTH_ATTRIBUTE, Boolean.TRUE);
            chain.doFilter(request, response);
            return;
        }
        // 非上传端点已由安全过滤链正常鉴权，本过滤器直接透传，保持既有权限判定不变
        if (!uploadEndpoint) {
            chain.doFilter(request, response);
            return;
        }
        // 上传端点在 permit-all 中放行，须在此对用户登录态兜底鉴权
        if (!StringUtils.hasText(bearer)) {
            writeResult(httpResponse, Result.error(GlobalErrorCodeConstants.UNAUTHORIZED));
            return;
        }
        AuthUserDetails<?, ?> details;
        try {
            details = userDetailsFetcher.verifyToken(bearer);
        } catch (RuntimeException e) {
            // 基础设施异常不伪装成 401
            writeResult(httpResponse, Result.error(GlobalErrorCodeConstants.INTERNAL_SERVER_ERROR));
            return;
        }
        if (details == null) {
            writeResult(httpResponse, Result.error(GlobalErrorCodeConstants.UNAUTHORIZED));
            return;
        }
        SecurityFrameworkUtils.setLoginUser(details, httpRequest);
        chain.doFilter(request, response);
    }

    private String resolvePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (StringUtils.hasText(context) && uri.startsWith(context)) {
            uri = uri.substring(context.length());
        }
        return uri;
    }

    private void authenticateAs(HttpServletRequest request, UUID submitterId) {
        LoginUser loginUser = new LoginUser();
        loginUser.setId(submitterId);
        loginUser.setEnabled(true);
        loginUser.setAuthorities(List.of());
        SecurityFrameworkUtils.setLoginUser(loginUser, request);
    }

    private void writeResult(HttpServletResponse response, Result<?> result) throws IOException {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(JsonUtils.toJsonString(result));
        response.getWriter().flush();
    }
}
