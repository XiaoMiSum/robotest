package io.github.xiaomisum.robotest.service.websocket.runner;

import java.util.UUID;

/**
 * 一次编排批次对应的会话引用（AI UI 详设 4.1）：替代旧实例分派结果，
 * 以编排任务 {@code jobId} 作为会话唯一标识，业务层不需要感知执行端实例或连接。
 */
public record RunnerSessionRef(UUID jobId, UUID taskId, UUID executionId) {
}
