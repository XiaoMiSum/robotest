package io.github.xiaomisum.robotest.service.websocket.runner;

/**
 * Runner 单次会话通道常量（AI UI 详设 4.1、Runner 详设 3.1–3.2）。
 * <p>仅保留一次性编排会话所需的帧类型与协议版本；执行端不再常驻注册、无实例池、无首帧身份声明。
 */
public final class RunnerConstants {

    private RunnerConstants() {
    }

    /** Runner 与服务器约定的唯一协议版本；不匹配握手拒绝（HTTP 426）。 */
    public static final String PROTOCOL_VERSION = "v3";

    /** 握手请求头：协议版本。 */
    public static final String PROTOCOL_VERSION_HEADER = "X-Runner-Protocol-Version";

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_PROVISIONING = "provisioning";
    public static final String STATUS_RUNNING = "running";
    public static final String STATUS_FINISHED = "finished";
    public static final String STATUS_FAILED = "failed";
    public static final String STATUS_CANCELLED = "cancelled";

    /** 服务端下行帧。 */
    public static final String FRAME_ERROR = "error";
    public static final String FRAME_SESSION_START = "session.start";
    public static final String FRAME_UPLOAD_CREDENTIAL = "upload.credential";
    public static final String FRAME_CREDENTIAL_GRANT = "credential.grant";
    public static final String FRAME_INITIAL_ACTIONS_EXECUTE = "initial_actions.execute";
    public static final String FRAME_ACTION_EXECUTE = "action.execute";
    public static final String FRAME_OBSERVE = "observe";
    public static final String FRAME_SESSION_END = "session.end";

    /** Runner 上行帧。 */
    public static final String FRAME_SESSION_READY = "session.ready";
    public static final String FRAME_INITIAL_ACTIONS_RESULT = "initial_actions.result";
    public static final String FRAME_ACTION_RESULT = "action.result";
    public static final String FRAME_OBSERVE_RESULT = "observe.result";
    public static final String FRAME_HEARTBEAT = "heartbeat";
    public static final String FRAME_SESSION_CLOSED = "session.closed";

    public static final String ERROR_WS_PROTOCOL_INVALID = "WS_PROTOCOL_INVALID";
    public static final String ERROR_PROTOCOL_VERSION = "PROTOCOL_VERSION";

    /** 业务层单帧硬保护上限（容器层同值，仅作保护；真正限制读数据库 max_frame_bytes）。 */
    public static final int CONTAINER_MAX_FRAME_BYTES = 8 * 1024 * 1024;
}
