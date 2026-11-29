package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.service.domain.file.S3StorageService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.socket.WebSocketSession;
import xyz.migoo.framework.common.util.JsonUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RunnerAuthorizationTest {
    private final RunnerConnectionRegistry connections = new RunnerConnectionRegistry();
    private final AiRunnerInstanceMapper instances = mock(AiRunnerInstanceMapper.class);
    private final AiTaskMapper tasks = mock(AiTaskMapper.class);
    private final S3StorageService storage = mock(S3StorageService.class);
    private final RunnerPendingReplies replies = new RunnerPendingReplies(connections, instances);
    private final RunnerScreenshotService screenshots = new RunnerScreenshotService(connections, replies, instances, tasks, storage);
    private final UUID taskId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();
    private final UUID requestId = UUID.randomUUID();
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
    void onlyAcceptsScreenshotRegisteredForExactWait() throws Exception {
        var task = runningTask();
        String auth = grant();
        var wait = expectObservation();
        assertRejected(HttpStatus.CONFLICT, auth, UUID.randomUUID().toString(), new byte[0]);
        assertRejected(HttpStatus.BAD_REQUEST, auth, requestId.toString(), new byte[0]);
        assertRejected(HttpStatus.PAYLOAD_TOO_LARGE, auth, requestId.toString(), new byte[307_201]);
        assertFalse(replies.accept("runner", "active", observationReply("ai-ui/fake.png")));

        byte[] png = png();
        String ref = screenshots.upload(auth, requestId.toString(), null, new ByteArrayInputStream(png));
        assertTrue(ref.startsWith("ai-ui/" + taskId + "/" + sessionId + "/"));
        verify(storage).put(eq(ref), any(), eq((long) png.length), eq("image/png"));
        assertRejected(HttpStatus.CONFLICT, auth, requestId.toString(), png);
        assertTrue(replies.accept("runner", "active", observationReply(ref)));
        assertEquals(ref, wait.join().payload().get("screenshotRef").asString());
        task.setStatus(Constants.AiTaskFlowStatus.ABORTED);
        assertRejected(HttpStatus.UNAUTHORIZED, auth, requestId.toString(), png);
    }

    @Test
    void disconnectDuringUploadDoesNotRegisterObject() throws Exception {
        runningTask();
        String auth = grant();
        var wait = expectObservation();
        doAnswer(call -> {
            connections.removeIfCurrent("runner", "active");
            replies.connectionClosed("active");
            return null;
        }).when(storage).put(anyString(), any(), anyLong(), eq("image/png"));

        assertRejected(HttpStatus.UNAUTHORIZED, auth, requestId.toString(), png());
        assertTrue(wait.isCompletedExceptionally());
    }

    private UUID register(String connection, UUID ownerId) {
        var socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn(connection);
        when(socket.isOpen()).thenReturn(true);
        return connections.register("runner", new RunnerIdentity("test", ownerId == null ? "cli" : "desktop-hosted",
                ownerId, "test"), "v2", socket);
    }

    private AiRunnerInstance lease() {
        var lease = new AiRunnerInstance();
        lease.setStatus("online");
        lease.setCurrentTaskId(taskId);
        lease.setLeaseExpiresAt(LocalDateTime.now().plusMinutes(2));
        when(instances.selectByRunnerId("runner")).thenReturn(lease);
        return lease;
    }

    private AiTask runningTask() {
        register("active", null);
        lease();
        return stubRunningTask();
    }

    private AiTask stubRunningTask() {
        var task = new AiTask();
        task.setSubmittedBy(owner);
        task.setType(Constants.AiTaskType.UI_EXECUTION);
        task.setStatus(Constants.AiTaskFlowStatus.RUNNING);
        when(tasks.selectById(taskId)).thenReturn(task);
        return task;
    }

    private String grant() {
        return "Bearer " + screenshots.issue("runner", "active", taskId, sessionId, Instant.now().plusSeconds(60));
    }

    private java.util.concurrent.CompletableFuture<RunnerProtocol.Envelope> expectObservation() {
        return replies.expect("runner", taskId, new RunnerReplyKey("active", sessionId, "observe.result", requestId, null),
                Duration.ofSeconds(10));
    }

    private RunnerProtocol.Envelope observationReply(String ref) {
        return RunnerProtocol.parse("""
                {"type":"observe.result","payload":{"sessionId":"%s","requestId":"%s","screenshotRef":"%s"}}
                """.formatted(sessionId, requestId, ref));
    }

    private void assertRejected(HttpStatus status, String auth, String request, byte[] bytes) {
        var error = assertThrows(RunnerScreenshotService.Rejected.class,
                () -> screenshots.upload(auth, request, null, new ByteArrayInputStream(bytes)));
        assertEquals(status, error.status());
    }

    private static byte[] png() throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", output);
        return output.toByteArray();
    }
}
