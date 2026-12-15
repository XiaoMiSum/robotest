package io.github.xiaomisum.robotest.framework.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Runner 注册控制面部署配置（AI UI 详设 4.1、Runner 详设 3.1）。
 * <p>公共 / 私有实例由实例表 mode 与 owner_id 表达，部署配置只保留通道与租约参数。
 */
@Data
@ConfigurationProperties(prefix = "robotest.runner")
public class RunnerProperties {

    /** 观察快照上限 128KB（Runner 详设 4.3），单帧上限低于两倍即无余量，批次中途会以 1009 断连 */
    private static final int MIN_FRAME_BYTES = 256 * 1024;
    private static final int MAX_FRAME_BYTES = 8 * 1024 * 1024;

    /** WSS 握手层精确 Origin 白名单；空表示不校验（非浏览器客户端） */
    private List<String> allowedOrigins = new ArrayList<>();

    /** 批次租约时长（秒） */
    private int leaseTtlSeconds = 120;

    /** 心跳失活阈值（秒） */
    private int heartbeatTimeoutSeconds = 60;

    /** 租约 / 心跳清扫周期（毫秒） */
    private long sweepIntervalMs = 15000;

    /** V1 单节点保护；显式声明多节点时启动失败 */
    private boolean multiNode = false;

    /** 通道单帧（UTF-8 文本）上限：须容纳 observe.result 的元素快照（Runner 侧 128KB），不然容器以 1009 断连 */
    private int maxFrameBytes = 512 * 1024;

    public String[] allowedOriginsArray() {
        return allowedOrigins.toArray(String[]::new);
    }

    /**
     * 非浏览器 Runner 允许没有 Origin；出现 Origin 时必须精确匹配白名单。
     * 白名单为空沿用 Spring WebSocket 的默认放行语义，不作额外收敛。
     */
    public boolean isOriginAllowed(String origin) {
        if (origin == null || origin.isBlank() || allowedOrigins.isEmpty()) {
            return true;
        }
        return allowedOrigins.contains(origin);
    }

    /** 启动时保护性校验：通配 Origin 与多节点配置均不被 V1 接受。 */
    public void validate() {
        if (multiNode) {
            throw new IllegalStateException("Runner V1 requires single-node deployment; set robotest.runner.multi-node=false");
        }
        if (maxFrameBytes < MIN_FRAME_BYTES || maxFrameBytes > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("Runner max-frame-bytes must stay within [%d, %d]"
                    .formatted(MIN_FRAME_BYTES, MAX_FRAME_BYTES));
        }
        for (String origin : allowedOrigins) {
            if (origin == null || origin.isBlank() || "*".equals(origin)
                    || "null".equalsIgnoreCase(origin)) {
                throw new IllegalArgumentException("Runner allowed-origins must contain exact non-wildcard origins only");
            }
        }
    }
}
