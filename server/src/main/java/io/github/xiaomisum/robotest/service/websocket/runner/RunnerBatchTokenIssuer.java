package io.github.xiaomisum.robotest.service.websocket.runner;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.util.JsonUtils;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Component
class RunnerBatchTokenIssuer {
    private final RunnerConnectionRegistry connections;
    private final AiRunnerInstanceMapper instances;
    private final AiTaskMapper tasks;
    private final String issuer;
    private final String keyId;
    private final PrivateKey key;

    RunnerBatchTokenIssuer(RunnerConnectionRegistry connections, AiRunnerInstanceMapper instances, AiTaskMapper tasks,
                           @Value("${robotest.runner.batch-issuer:}") String issuer,
                           @Value("${robotest.runner.batch-key-id:}") String keyId,
                           @Value("${robotest.runner.batch-private-key:}") String encodedKey) {
        this.connections = connections;
        this.instances = instances;
        this.tasks = tasks;
        this.issuer = issuer;
        this.keyId = keyId;
        if (issuer.isBlank() && keyId.isBlank() && encodedKey.isBlank()) {
            key = null;
            return;
        }
        if (issuer.isBlank() || keyId.isBlank() || encodedKey.isBlank()) {
            throw new IllegalArgumentException("Incomplete Runner batch signing configuration");
        }
        try {
            key = KeyFactory.getInstance("Ed25519").generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.getDecoder().decode(encodedKey)));
        } catch (GeneralSecurityException | IllegalArgumentException ignored) {
            throw new IllegalArgumentException("Invalid Runner batch signing key");
        }
    }

    String issue(String runnerId, String connectionId, UUID taskId, UUID sessionId, UUID submitterId) {
        Objects.requireNonNull(taskId);
        Objects.requireNonNull(sessionId);
        Objects.requireNonNull(submitterId);
        if (key == null) {
            throw new IllegalStateException("Runner batch signing is not configured");
        }
        var binding = connections.batchBinding(runnerId, connectionId)
                .orElseThrow(() -> new IllegalStateException("Runner connection unavailable"));
        var identity = binding.identity();
        var lease = instances.selectByRunnerId(runnerId);
        if (lease == null || !taskId.equals(lease.getCurrentTaskId())
                || !RunnerConstants.STATUS_ONLINE.equals(lease.getStatus())
                || lease.getLeaseExpiresAt() == null || !lease.getLeaseExpiresAt().isAfter(LocalDateTime.now())
                || !connections.isCurrentBatchConnection(runnerId, connectionId)) {
            throw new IllegalStateException("Runner lease unavailable");
        }
        if (RunnerConstants.MODE_DESKTOP_HOSTED.equals(identity.expectedMode())
                && !submitterId.equals(identity.ownerId())) {
            throw new IllegalStateException("Runner owner mismatch");
        }
        var task = tasks.selectById(taskId);
        if (task == null || !Constants.AiTaskType.UI_EXECUTION.equals(task.getType())
                || !Constants.AiTaskFlowStatus.RUNNING.equals(task.getStatus())
                || !submitterId.equals(task.getSubmittedBy())) {
            throw new IllegalStateException("Runner batch unavailable");
        }
        long issuedAt = Instant.now().getEpochSecond();
        String header = JsonUtils.toJsonString(Map.of("alg", "EdDSA", "typ", "robotest-runner-batch+jwt", "kid", keyId));
        String claims = JsonUtils.toJsonString(new Claims(issuer, "robotest-runner-batch", issuedAt, issuedAt + 30,
                runnerId, binding.nonce(), sessionId, taskId, identity.expectedMode(), identity.ownerId()));
        String signingInput = encode(header.getBytes(StandardCharsets.UTF_8)) + "."
                + encode(claims.getBytes(StandardCharsets.UTF_8));
        try {
            Signature signature = Signature.getInstance("Ed25519");
            signature.initSign(key);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + encode(signature.sign());
        } catch (GeneralSecurityException ignored) {
            throw new IllegalStateException("Runner batch signing failed");
        }
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private record Claims(String iss, String aud, long iat, long exp, String runnerId, UUID connectionNonce,
                          UUID sessionId, UUID taskId, String mode,
                          @JsonInclude(JsonInclude.Include.ALWAYS) UUID ownerId) {}
}
