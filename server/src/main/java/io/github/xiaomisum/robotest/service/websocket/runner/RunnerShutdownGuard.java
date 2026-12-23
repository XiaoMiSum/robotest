package io.github.xiaomisum.robotest.service.websocket.runner;

import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

/**
 * 应用关闭窗口标记（AI UI 详设 4.1）。
 * <p>上下文关闭时数据源先于 Web 容器销毁，Tomcat 关闭 Runner 连接并回调断线逻辑时任何落库都会失败；
 * 关闭窗口内只摘内存连接，编排任务由重启后清扫置失败并销毁资源。
 * <p>关闭事件先于连接器停止，此时主动关闭连接可正常发出关闭帧。
 */
@Component
public class RunnerShutdownGuard {

    private final RunnerBatchSessions sessions;
    private volatile boolean shuttingDown;

    public RunnerShutdownGuard(RunnerBatchSessions sessions) {
        this.sessions = sessions;
    }

    @EventListener(ContextClosedEvent.class)
    public void onContextClosed() {
        // 先置标记再关连接：关闭回调会在当前线程同步触发断线逻辑，必须已处于关闭窗口
        shuttingDown = true;
        sessions.closeAll(CloseStatus.GOING_AWAY);
    }

    public boolean isShuttingDown() {
        return shuttingDown;
    }
}
