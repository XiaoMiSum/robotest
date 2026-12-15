package io.github.xiaomisum.robotest.service.websocket.runner;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.socket.CloseStatus;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

/** 关闭窗口只在上下文关闭事件后置位，并在先置位后关闭连接，阻断关闭期间的落库与告警。 */
@ExtendWith(MockitoExtension.class)
class RunnerShutdownGuardTest {

    @Mock
    private RunnerConnectionRegistry registry;

    private RunnerShutdownGuard guard;

    @BeforeEach
    void setUp() {
        guard = new RunnerShutdownGuard(registry);
    }

    @Test
    void reportsShuttingDownOnlyAfterContextClosed() {
        assertFalse(guard.isShuttingDown());

        guard.onContextClosed();

        assertTrue(guard.isShuttingDown());
    }

    @Test
    void contextClosed_marksShutdownBeforeClosingRunnerConnections() {
        doAnswer(invocation -> {
            // 连接关闭回调会同步触发断线逻辑，执行前必须已处于关闭窗口
            assertTrue(guard.isShuttingDown());
            return null;
        }).when(registry).closeAll(any(CloseStatus.class));

        guard.onContextClosed();

        verify(registry).closeAll(any(CloseStatus.class));
    }
}
