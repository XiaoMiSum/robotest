package io.github.xiaomisum.robotest.service.websocket.runner;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 清扫器只消费 service 返回的 taskId，不改写任务表。 */
@ExtendWith(MockitoExtension.class)
class RunnerSweeperTest {

    @Mock
    private RunnerInstanceService service;
    @Mock
    private RunnerShutdownGuard shutdownGuard;
    @InjectMocks
    private RunnerSweeper sweeper;

    @Test
    void sweep_delegatesToService() {
        UUID taskId = UUID.randomUUID();
        when(service.sweep()).thenReturn(List.of(taskId));

        sweeper.sweep();

        verify(service).sweep();
    }

    @Test
    void sweep_skipsWhenApplicationIsShuttingDown() {
        when(shutdownGuard.isShuttingDown()).thenReturn(true);

        sweeper.sweep();

        verify(service, never()).sweep();
    }
}
