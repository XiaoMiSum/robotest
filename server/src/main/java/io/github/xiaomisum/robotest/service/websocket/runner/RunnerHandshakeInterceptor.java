package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerJob;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerJobMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.service.runner.AiRunnerConfigService;
import io.github.xiaomisum.robotest.service.runner.RunnerCredentialIssuer;
import io.github.xiaomisum.robotest.service.runner.RunnerRuntimeConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Runner 单次会话握手鉴权（AI UI 详设 4.1、Runner 详设 3.3.1）。
 * <p>建连前验签一次性任务令牌、核对绑定的 taskId / executionId / jobId 与编排任务待连接状态、
 * 任务未终止，并原子消费 jti；令牌缺失 / 无效 / 过期 / 重放 / 状态不符返回 401，
 * 协议版本不支持返回 426。失败只写 HTTP 状态，不建立会话、不发任何帧。
 * 握手成功仅把身份写入 attributes，令牌原文不进日志。
 */
@Slf4j
@Component
public class RunnerHandshakeInterceptor implements HandshakeInterceptor {

    public static final String IDENTITY_ATTRIBUTE = "runnerHandshakeIdentity";
    private static final Set<String> CONNECTABLE_JOB_STATUS = Set.of(
            RunnerConstants.STATUS_PENDING, RunnerConstants.STATUS_PROVISIONING);

    private final RunnerCredentialIssuer credentials;
    private final AiRunnerConfigService configService;
    private final AiRunnerJobMapper jobMapper;
    private final AiTaskMapper taskMapper;

    public RunnerHandshakeInterceptor(RunnerCredentialIssuer credentials, AiRunnerConfigService configService,
                                      AiRunnerJobMapper jobMapper, AiTaskMapper taskMapper) {
        this.credentials = credentials;
        this.configService = configService;
        this.jobMapper = jobMapper;
        this.taskMapper = taskMapper;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        String origin = request.getHeaders().getFirst(HttpHeaders.ORIGIN);
        RunnerRuntimeConfig config = configService.currentOrNull();
        if (config == null) {
            // 未配置即不可用：拒绝建连，避免无密钥时误放行
            log.warn("[RunnerHandshake][编排配置不可用，拒绝握手]");
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        if (!config.isOriginAllowed(origin)) {
            log.warn("[RunnerHandshake][Origin 不在白名单，拒绝握手]");
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }
        String version = request.getHeaders().getFirst(RunnerConstants.PROTOCOL_VERSION_HEADER);
        if (!RunnerConstants.PROTOCOL_VERSION.equals(version)) {
            response.setStatusCode(HttpStatus.UPGRADE_REQUIRED);
            return false;
        }
        RunnerCredentialIssuer.TaskTokenClaims claims = credentials.verifyTaskToken(config,
                bearer(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION)));
        if (claims == null) {
            log.warn("[RunnerHandshake][任务令牌校验失败，拒绝握手]");
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        AiRunnerJob job = jobMapper.selectById(claims.jobId());
        if (job == null || !claims.taskId().equals(job.getTaskId())
                || !claims.executionId().equals(job.getExecutionId())
                || !CONNECTABLE_JOB_STATUS.contains(job.getStatus())) {
            log.warn("[RunnerHandshake][编排任务状态不符，拒绝握手][jobId={}]", claims.jobId());
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        AiTask task = taskMapper.selectById(claims.taskId());
        if (task == null || !Constants.AiTaskFlowStatus.RUNNING.equals(task.getStatus())) {
            log.warn("[RunnerHandshake][任务未终止或不存在，拒绝握手][taskId={}]", claims.taskId());
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        if (!credentials.consumeTaskToken(claims)) {
            // 令牌重放：jti 已消费
            log.warn("[RunnerHandshake][任务令牌重放，拒绝握手][jobId={}]", claims.jobId());
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put(IDENTITY_ATTRIBUTE, new HandshakeIdentity(claims.taskId(), claims.executionId(),
                claims.jobId(), claims.ownerId()));
        // 只记录身份元数据，令牌原文不进日志
        log.info("[RunnerHandshake][握手成功][jobId={}, taskId={}]", claims.jobId(), claims.taskId());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // 鉴权已在 beforeHandshake 完成
    }

    private static String bearer(String authorization) {
        if (authorization == null) {
            return null;
        }
        String value = authorization.trim();
        if (value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            value = value.substring(7).trim();
        }
        return value.isEmpty() ? null : value;
    }

    /** 握手阶段解析出的批次身份；只保存在 WebSocketSession attributes。 */
    public record HandshakeIdentity(UUID taskId, UUID executionId, UUID jobId, UUID ownerId) {
    }
}
