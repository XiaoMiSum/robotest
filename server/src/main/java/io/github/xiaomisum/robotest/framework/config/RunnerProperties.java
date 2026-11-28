package io.github.xiaomisum.robotest.framework.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Runner 注册控制面部署配置（AI UI 详设 4.1、Runner 详设 3.1）。
 * <p>共享实例的信任域无表列，只能从部署配置读取；为空时共享实例一律不准入。
 */
@Data
@ConfigurationProperties(prefix = "robotest.runner")
public class RunnerProperties {

    /** 部署级注册密钥；空值时拒绝所有 cli 握手 */
    private String sharedKey = "";

    /** 即时吊销开关；已建连接在下一次心跳被拒并断开 */
    private boolean sharedKeyRevoked = false;

    /** 共享准入信任域；空值 fail-closed */
    private String trustDomain = "";

    /** 精确 Origin 白名单；空表示不校验（非浏览器客户端） */
    private List<String> allowedOrigins = new ArrayList<>();

    /** 批次租约时长（秒） */
    private int leaseTtlSeconds = 120;

    /** 心跳失活阈值（秒） */
    private int heartbeatTimeoutSeconds = 60;

    /** 租约 / 心跳清扫周期（毫秒） */
    private long sweepIntervalMs = 15000;

    /** V1 单节点保护；显式声明多节点时启动失败 */
    private boolean multiNode = false;

    /** 当前服务端支持的协议版本 */
    private String protocolVersion = "v1";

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
        for (String origin : allowedOrigins) {
            if (origin == null || origin.isBlank() || "*".equals(origin)
                    || "null".equalsIgnoreCase(origin)) {
                throw new IllegalArgumentException("Runner allowed-origins must contain exact non-wildcard origins only");
            }
        }
    }
}
