package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketSession;
import xyz.migoo.framework.common.util.JsonUtils;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RunnerAuthorizationTest {
    private final RunnerConnectionRegistry connections = new RunnerConnectionRegistry();
    private final AiRunnerInstanceMapper instances = mock(AiRunnerInstanceMapper.class);
    private final AiTaskMapper tasks = mock(AiTaskMapper.class);
    private final UUID taskId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();

    @Test
    void signsDedicatedClaimsAndRejectsWrongOwnerOrReplacedConnection() throws Exception {
        UUID nonce = register("old", owner);
        var lease = lease();
        var task = stubRunningTask();
        var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var issuer = new RunnerBatchTokenIssuer(connections, instances, tasks, "issuer", "key-1",
                Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
        String[] jwt = issuer.issue("runner", "old", taskId, sessionId, owner).split("\\.");
        Signature signature = Signature.getInstance("Ed25519");
        signature.initVerify(pair.getPublic());
        signature.update((jwt[0] + "." + jwt[1]).getBytes(StandardCharsets.US_ASCII));
        assertTrue(signature.verify(Base64.getUrlDecoder().decode(jwt[2])));
        var claims = JsonUtils.toJSON(new String(Base64.getUrlDecoder().decode(jwt[1]), StandardCharsets.UTF_8));
        assertEquals(nonce.toString(), claims.get("connectionNonce").asString());
        assertEquals(taskId.toString(), claims.get("taskId").asString());
        assertEquals(sessionId.toString(), claims.get("sessionId").asString());
        assertEquals(owner.toString(), claims.get("ownerId").asString());
        assertEquals(30, claims.get("exp").asLong() - claims.get("iat").asLong());
        assertThrows(IllegalStateException.class, () -> issuer.issue("runner", "old", taskId, sessionId, UUID.randomUUID()));
        task.setStatus(Constants.AiTaskFlowStatus.ABORTED);
        assertThrows(IllegalStateException.class, () -> issuer.issue("runner", "old", taskId, sessionId, owner));
        task.setStatus(Constants.AiTaskFlowStatus.RUNNING);
        assertNotEquals(nonce, register("new", owner));
        assertThrows(IllegalStateException.class, () -> issuer.issue("runner", "old", taskId, sessionId, owner));
        lease.setCurrentTaskId(UUID.randomUUID());
        assertThrows(IllegalStateException.class, () -> issuer.issue("runner", "new", taskId, sessionId, owner));
    }

    @Test
    void issueTrustsSqlLeaseCheckInsteadOfUtcReadBackValue() throws Exception {
        register("old", owner);
        // 框架 UTCLocalDateTimeHandler 把读回的 LocalDateTime 转成 UTC 时刻（本地 -8h），
        // 依据该值判租约过期会误杀刚抢占的批次，故有效性只认数据库时钟。
        var lease = lease();
        lease.setLeaseExpiresAt(LocalDateTime.now().minusHours(8));
        stubRunningTask();
        var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var issuer = new RunnerBatchTokenIssuer(connections, instances, tasks, "issuer", "key-1",
                Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));

        assertTrue(issuer.issue("runner", "old", taskId, sessionId, owner).split("\\.").length == 3);
    }

    private UUID register(String connection, UUID ownerId) {
        var socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn(connection);
        when(socket.isOpen()).thenReturn(true);
        return connections.register("runner", new RunnerIdentity(
                ownerId == null ? "cli" : "desktop-hosted", ownerId), "v2", socket);
    }

    private io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance lease() {
        var lease = new io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance();
        lease.setStatus("online");
        lease.setCurrentTaskId(taskId);
        lease.setLeaseExpiresAt(LocalDateTime.now().plusMinutes(2));
        when(instances.selectByRunnerId("runner")).thenReturn(lease);
        // 租约有效性由 SQL 判定：动态桩让「换任务」仍能触发拒绝分支
        when(instances.hasActiveLease(org.mockito.ArgumentMatchers.eq("runner"),
                org.mockito.ArgumentMatchers.any())).thenAnswer(call ->
                "online".equals(lease.getStatus())
                        && call.<UUID>getArgument(1).equals(lease.getCurrentTaskId()));
        return lease;
    }

    private AiTask stubRunningTask() {
        var task = new AiTask();
        task.setSubmittedBy(owner);
        task.setType(Constants.AiTaskType.UI_EXECUTION);
        task.setStatus(Constants.AiTaskFlowStatus.RUNNING);
        when(tasks.selectById(taskId)).thenReturn(task);
        return task;
    }
}
