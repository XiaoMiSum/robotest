package io.github.xiaomisum.robotest.service.websocket.runner;

/**
 * Runner 注册控制面常量（Runner 详设 3.1–3.2 与 AI UI 详设 4.1）。
 * <p>帧类型只登记 WP-3.1 收发集合；批次帧属 WP-5，不在此登记。
 */
public final class RunnerConstants {

    private RunnerConstants() {
    }

    /** 用户绑定实例，握手凭据为 ownerToken */
    public static final String MODE_DESKTOP_HOSTED = "desktop-hosted";

    /** 共享实例，握手凭据为 sharedKey */
    public static final String MODE_CLI = "cli";

    public static final String STATUS_ONLINE = "online";
    public static final String STATUS_OFFLINE = "offline";
    public static final String HEARTBEAT_IDLE = "idle";
    public static final String HEARTBEAT_BUSY = "busy";

    public static final String FRAME_REGISTER = "register";
    public static final String FRAME_REGISTER_ACK = "register.ack";
    public static final String FRAME_HEARTBEAT = "heartbeat";
    public static final String FRAME_ERROR = "error";

    public static final String ERROR_PROTOCOL_VERSION = "PROTOCOL_VERSION";
    public static final String CONTROL_PROTOCOL_VERSION = "v1";
    public static final String BATCH_PROTOCOL_VERSION = "v2";
    public static final String ERROR_WS_PROTOCOL_INVALID = "WS_PROTOCOL_INVALID";

    /** Runner 侧实例标识上限（详设 2.3 varchar(64)） */
    public static final int RUNNER_ID_MAX_LENGTH = 64;
}
