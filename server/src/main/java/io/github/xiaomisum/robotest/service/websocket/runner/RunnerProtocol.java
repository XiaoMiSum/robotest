package io.github.xiaomisum.robotest.service.websocket.runner;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import xyz.migoo.framework.common.util.JsonUtils;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Runner 单次会话帧信封与载荷（Runner 详设 3.2）：用 JsonNode 读取以忽略未知字段，
 * 帧内容（凭据、观察、JS 源码）不写日志。
 */
public final class RunnerProtocol {

    private RunnerProtocol() {
    }

    public record Envelope(String type, JsonNode payload) {
    }

    public record Frame(String type, Object payload, String ts) {
    }

    public record ErrorPayload(String code, String message) {
    }

    /** 信封非法返回 null，调用方按协议错误关闭。 */
    public static Envelope parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            JsonNode root = JsonUtils.toJSON(text);
            if (!root.isObject()) {
                return null;
            }
            JsonNode type = root.get("type");
            if (type == null || !type.isString()) {
                return null;
            }
            JsonNode payload = root.get("payload");
            return new Envelope(type.asString(), payload == null || !payload.isObject()
                    ? JsonUtils.toJSON("{}") : payload);
        } catch (RuntimeException ignored) {
            // 帧内容不进日志或异常堆栈
            return null;
        }
    }

    public static String frame(String type, Object payload) {
        return JsonUtils.toJsonString(new Frame(type, payload, Instant.now().toString()));
    }

    public static String error(String code, String message) {
        return frame(RunnerConstants.FRAME_ERROR, new ErrorPayload(code, message));
    }

    /** session.ready 携带的会话标识；缺失或非法返回 null。 */
    public static UUID readySessionId(JsonNode payload) {
        return uuid(payload, "sessionId");
    }

    /** session.ready 的 resolved.accountAliases 必须是字符串数组（可空）。 */
    public static boolean hasValidResolved(JsonNode payload) {
        JsonNode resolved = payload == null ? null : payload.get("resolved");
        if (resolved == null || !resolved.isObject()) {
            return false;
        }
        JsonNode aliases = resolved.get("accountAliases");
        if (aliases == null || !aliases.isArray()) {
            return false;
        }
        for (JsonNode alias : aliases) {
            if (!alias.isString()) {
                return false;
            }
        }
        return true;
    }

    public static boolean uuidMatches(JsonNode field, UUID expected) {
        return field != null && field.isString() && expected != null
                && expected.toString().equals(field.asString());
    }

    public static UUID uuid(JsonNode payload, String field) {
        JsonNode value = payload == null ? null : payload.get(field);
        if (value == null || !value.isString()) {
            return null;
        }
        try {
            return UUID.fromString(value.asString());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static String text(JsonNode payload, String field) {
        JsonNode value = payload == null ? null : payload.get(field);
        if (value == null || !value.isString() || value.asString().isBlank()) {
            return null;
        }
        return value.asString();
    }

    public static Long longValue(JsonNode payload, String field) {
        JsonNode value = payload == null ? null : payload.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            return null;
        }
        return value.asLong();
    }

    /** session.start 载荷（Runner 详设 3.3.2）：不含任务令牌、用例正文或账号凭据。 */
    public record SessionStartPayload(UUID sessionId, String taskId, String protocolVersion, int leaseTtlSec,
                                      int caseCount, Map<String, Object> execParams, long budgetSeq,
                                      String uploadCredential, String uploadCredentialExpiresAt) {
    }

    public record UploadCredentialRefreshPayload(UUID sessionId, String uploadCredential, String expiresAt) {
    }

    public record CredentialGrantPayload(UUID sessionId, String caseId, String expiresAt,
                                         Map<String, String> credentials) {
    }

    public record ObservePayload(UUID sessionId, UUID requestId, String reason) {
    }

    public record SessionEndPayload(UUID sessionId, String reason) {
    }

    public static String sessionStart(SessionStartPayload payload) {
        return frame(RunnerConstants.FRAME_SESSION_START, payload);
    }

    public static String uploadCredential(UploadCredentialRefreshPayload payload) {
        return frame(RunnerConstants.FRAME_UPLOAD_CREDENTIAL, payload);
    }

    public static String credentialGrant(CredentialGrantPayload payload) {
        return frame(RunnerConstants.FRAME_CREDENTIAL_GRANT, payload);
    }

    public static String observe(ObservePayload payload) {
        return frame(RunnerConstants.FRAME_OBSERVE, payload);
    }

    public static String sessionEnd(SessionEndPayload payload) {
        return frame(RunnerConstants.FRAME_SESSION_END, payload);
    }

    /** 动作帧携带 {@code params} 原样；字段序稳定，便于调试但不含敏感值打印。 */
    public static String actionExecute(UUID sessionId, String action, Map<String, Object> params, long budgetSeq) {
        return frame(RunnerConstants.FRAME_ACTION_EXECUTE, new ActionExecutePayload(sessionId, action, params, budgetSeq));
    }

    public static String initialActionsExecute(UUID sessionId, String presetSource, Object steps,
                                               @JsonInclude(JsonInclude.Include.NON_NULL) Object credentialGrant) {
        return frame(RunnerConstants.FRAME_INITIAL_ACTIONS_EXECUTE,
                new InitialActionsExecutePayload(sessionId, presetSource, steps, credentialGrant));
    }

    private record ActionExecutePayload(UUID sessionId, String action, Map<String, Object> params, long budgetSeq) {
    }

    private record InitialActionsExecutePayload(UUID sessionId, String presetSource, Object steps,
                                                @JsonInclude(JsonInclude.Include.NON_NULL) Object credentialGrant) {
    }
}
