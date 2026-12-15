package io.github.xiaomisum.robotest.service.websocket.runner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 关闭窗口只在上下文关闭事件后置位，用于阻断关闭期间的落库。 */
class RunnerShutdownGuardTest {

    @Test
    void reportsShuttingDownOnlyAfterContextClosed() {
        RunnerShutdownGuard guard = new RunnerShutdownGuard();

        assertFalse(guard.isShuttingDown());

        guard.onContextClosed();

        assertTrue(guard.isShuttingDown());
    }
}
