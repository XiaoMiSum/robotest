package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.service.domain.file.S3StorageService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class RunnerScreenshotService {
    public static final String PATH = "/api/ai/runner/screenshots";
    private static final int MAX_BYTES = 307_200;
    private static final int MAX_EDGE = 1280;
    private static final int MAX_ATTEMPTS = 2048;
    private static final long PNG_SIGNATURE = 0x89504e470d0a1a0aL;

    private final RunnerConnectionRegistry connections;
    private final RunnerPendingReplies replies;
    private final AiRunnerInstanceMapper instances;
    private final AiTaskMapper tasks;
    private final S3StorageService storage;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, Grant> grants = new ConcurrentHashMap<>();
    private final Semaphore uploads = new Semaphore(8);

    RunnerScreenshotService(RunnerConnectionRegistry connections, RunnerPendingReplies replies,
                            AiRunnerInstanceMapper instances, AiTaskMapper tasks, S3StorageService storage) {
        this.connections = connections;
        this.replies = replies;
        this.instances = instances;
        this.tasks = tasks;
        this.storage = storage;
    }

    synchronized String issue(String runnerId, String connectionId, UUID taskId, UUID sessionId, Instant deadline) {
        Instant now = Instant.now();
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        var grant = new Grant(digest(secret), runnerId, connectionId, taskId, sessionId, deadline, new AtomicInteger());
        if (deadline.isAfter(now.plusSeconds(4 * 3600)) || !isAuthorized(grant)) {
            throw new IllegalStateException("Runner screenshot grant unavailable");
        }
        grants.values().removeIf(previous -> !previous.deadline().isAfter(now)
                || previous.connectionId().equals(connectionId)
                || !connections.isCurrentBatchConnection(previous.runnerId(), previous.connectionId()));
        grants.put(grant.digest(), grant);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
    }

    public String upload(String authorization, String request, String sequence, InputStream body) {
        var grant = authorize(authorization);
        var correlation = correlation(request, sequence);
        var wait = replies.screenshotWait(grant.runnerId(), grant.connectionId(), grant.taskId(), grant.sessionId(),
                correlation.requestId(), correlation.budgetSeq());
        if (wait == null) {
            throw rejected(HttpStatus.CONFLICT);
        }
        synchronized (wait) {
            if (!replies.isPending(wait) || wait.uploading || wait.screenshotRef != null) {
                throw rejected(HttpStatus.CONFLICT);
            }
            if (!uploads.tryAcquire()) {
                throw rejected(HttpStatus.TOO_MANY_REQUESTS);
            }
            wait.uploading = true;
        }
        try {
            if (grant.attempts().incrementAndGet() > MAX_ATTEMPTS) {
                throw rejected(HttpStatus.TOO_MANY_REQUESTS);
            }
            byte[] png = readPng(body);
            requireCurrent(grant, wait);
            String key = "ai-ui/%s/%s/%s.png".formatted(grant.taskId(), grant.sessionId(), UUID.randomUUID());
            storage.put(key, new ByteArrayInputStream(png), png.length, "image/png");
            synchronized (wait) {
                requireCurrent(grant, wait);
                wait.screenshotRef = key;
            }
            return key;
        } finally {
            synchronized (wait) {
                wait.uploading = false;
            }
            uploads.release();
        }
    }

    void revoke(String connectionId, UUID sessionId) {
        grants.values().removeIf(grant -> grant.connectionId().equals(connectionId)
                && grant.sessionId().equals(sessionId));
    }

    private void requireCurrent(Grant grant, RunnerPendingReplies.Pending wait) {
        if (grants.get(grant.digest()) != grant || !isAuthorized(grant)) {
            throw rejected(HttpStatus.UNAUTHORIZED);
        }
        if (!replies.isPending(wait)) {
            throw rejected(HttpStatus.CONFLICT);
        }
    }

    private Grant authorize(String authorization) {
        if (authorization == null || !authorization.matches("Bearer [A-Za-z0-9_-]{43}")) {
            throw rejected(HttpStatus.UNAUTHORIZED);
        }
        String token = authorization.substring(7);
        byte[] secret = Base64.getUrlDecoder().decode(token);
        if (!Base64.getUrlEncoder().withoutPadding().encodeToString(secret).equals(token)) {
            throw rejected(HttpStatus.UNAUTHORIZED);
        }
        Grant grant = grants.get(digest(secret));
        if (grant == null || !isAuthorized(grant)) {
            throw rejected(HttpStatus.UNAUTHORIZED);
        }
        return grant;
    }

    private boolean isAuthorized(Grant grant) {
        if (!grant.deadline().isAfter(Instant.now())
                || !connections.isCurrentBatchConnection(grant.runnerId(), grant.connectionId())) {
            return false;
        }
        var lease = instances.selectByRunnerId(grant.runnerId());
        if (lease == null || !RunnerConstants.STATUS_ONLINE.equals(lease.getStatus())
                || !grant.taskId().equals(lease.getCurrentTaskId()) || lease.getLeaseExpiresAt() == null
                || !lease.getLeaseExpiresAt().isAfter(LocalDateTime.now())) {
            return false;
        }
        var task = tasks.selectById(grant.taskId());
        return task != null && Constants.AiTaskType.UI_EXECUTION.equals(task.getType())
                && Constants.AiTaskFlowStatus.RUNNING.equals(task.getStatus())
                && (lease.getOwnerId() == null || lease.getOwnerId().equals(task.getSubmittedBy()))
                && connections.isCurrentBatchConnection(grant.runnerId(), grant.connectionId());
    }

    private static Correlation correlation(String request, String sequence) {
        if ((request == null) == (sequence == null)) {
            throw rejected(HttpStatus.BAD_REQUEST);
        }
        try {
            if (request != null) {
                UUID id = UUID.fromString(request);
                if (id.toString().equals(request)) {
                    return new Correlation(id, null);
                }
            } else if (sequence.matches("[0-9]{1,19}")) {
                return new Correlation(null, Long.parseLong(sequence));
            }
        } catch (IllegalArgumentException ignored) {
            // The response must not echo request headers.
        }
        throw rejected(HttpStatus.BAD_REQUEST);
    }

    private static byte[] readPng(InputStream body) {
        try {
            byte[] bytes = body.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw rejected(HttpStatus.PAYLOAD_TOO_LARGE);
            }
            var header = java.nio.ByteBuffer.wrap(bytes);
            if (bytes.length < 33 || header.getLong() != PNG_SIGNATURE || header.getInt() != 13
                    || header.getInt() != 0x49484452) {
                throw rejected(HttpStatus.BAD_REQUEST);
            }
            int width = header.getInt();
            int height = header.getInt();
            if (width < 1 || height < 1 || width > MAX_EDGE || height > MAX_EDGE
                    || !decodesPng(bytes)) {
                throw rejected(HttpStatus.BAD_REQUEST);
            }
            return bytes;
        } catch (IOException | IllegalArgumentException ignored) {
            throw rejected(HttpStatus.BAD_REQUEST);
        }
    }

    private static boolean decodesPng(byte[] bytes) throws IOException {
        var readers = ImageIO.getImageReadersByFormatName("PNG");
        if (!readers.hasNext()) {
            return false;
        }
        var reader = readers.next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            reader.setInput(input, true, true);
            return reader.read(0) != null;
        } finally {
            reader.dispose();
        }
    }

    private static String digest(byte[] token) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Rejected rejected(HttpStatus status) {
        return new Rejected(status);
    }

    public static final class Rejected extends RuntimeException {
        private final HttpStatus status;

        private Rejected(HttpStatus status) {
            super(status.getReasonPhrase());
            this.status = status;
        }

        public HttpStatus status() { return status; }
    }

    private record Grant(String digest, String runnerId, String connectionId, UUID taskId, UUID sessionId,
                         Instant deadline, AtomicInteger attempts) {}
    private record Correlation(UUID requestId, Long budgetSeq) {}
}
