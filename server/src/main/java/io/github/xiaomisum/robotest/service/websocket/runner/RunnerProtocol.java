package io.github.xiaomisum.robotest.service.websocket.runner;

import tools.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonInclude;
import xyz.migoo.framework.common.util.JsonUtils;

import java.time.Instant;
import java.util.UUID;

/**
 * WP-3.1 帧信封与载荷解析（Runner 详设 3.2）。
 * <p>只登记本包收发的 register / heartbeat / register.ack / error；
 * 批次帧属 WP-5，出现即按 WS_PROTOCOL_INVALID 处理。用 JsonNode 读取可自然忽略未知字段，
 * 且不会把帧内容 bind 到可序列化对象后误入日志。
 */
public final class RunnerProtocol {

    private RunnerProtocol() {
    }

    public record Envelope(String type, JsonNode payload) {
    }

    public record RegisterFrame(String mode, String protocolVersion, String runnerId) {
    }

    public record HeartbeatFrame(String runnerId, String status) {
    }

    public record Frame(String type, Object payload, String ts) {
    }

    public record RegisterAckPayload(String runnerId, String owner, String protocolVersion,
                                     @JsonInclude(JsonInclude.Include.NON_NULL) UUID connectionNonce) {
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

    public static RegisterFrame register(JsonNode payload) {
        return new RegisterFrame(text(payload, "mode"), text(payload, "protocolVersion"),
                text(payload, "runnerId"));
    }

    public static HeartbeatFrame heartbeat(JsonNode payload) {
        return new HeartbeatFrame(text(payload, "runnerId"), text(payload, "status"));
    }

    public static String registerAck(String runnerId, String owner, String protocolVersion) {
        return registerAck(runnerId, owner, protocolVersion, null);
    }

    public static String registerAck(String runnerId, String owner, String protocolVersion, UUID connectionNonce) {
        return frame(RunnerConstants.FRAME_REGISTER_ACK,
                new RegisterAckPayload(runnerId, owner, protocolVersion, connectionNonce));
    }

    public static String error(String code, String message) {
        return frame(RunnerConstants.FRAME_ERROR, new ErrorPayload(code, message));
    }

    private static String frame(String type, Object payload) {
        return JsonUtils.toJsonString(new Frame(type, payload, Instant.now().toString()));
    }

    private static String text(JsonNode payload, String field) {
        JsonNode value = payload == null ? null : payload.get(field);
        if (value == null || !value.isString() || value.asString().isBlank()) {
            return null;
        }
        return value.asString();
    }
}
