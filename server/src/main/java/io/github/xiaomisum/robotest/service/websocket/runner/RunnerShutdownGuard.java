package io.github.xiaomisum.robotest.service.websocket.runner;

import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

/**
 * 应用关闭窗口标记（AI UI 详设 2.3 下线规则）。
 * <p>上下文关闭时数据源先于 Web 容器销毁，Tomcat 关闭 Runner 连接并回调断线逻辑时，
 * 任何落库都会因连接池已关闭而失败；关闭窗口内只摘内存连接，实例由重启后心跳清扫置 offline。
 * <p>关闭事件先于连接器停止，此时主动关闭连接可正常发出关闭帧，避免 Tomcat 销毁阶段
 * 向已关闭通道写帧抛出 {@code ClosedChannelException}。
 */
@Component
public class RunnerShutdownGuard {

    private final RunnerConnectionRegistry registry;
    private volatile boolean shuttingDown;

    public RunnerShutdownGuard(RunnerConnectionRegistry registry) {
        this.registry = registry;
    }

    @EventListener(ContextClosedEvent.class)
    public void onContextClosed() {
        // 先置标记再关连接：关闭回调会在当前线程同步触发断线逻辑，必须已处于关闭窗口
        shuttingDown = true;
        registry.closeAll(CloseStatus.GOING_AWAY);
    }

    public boolean isShuttingDown() {
        return shuttingDown;
    }
}
