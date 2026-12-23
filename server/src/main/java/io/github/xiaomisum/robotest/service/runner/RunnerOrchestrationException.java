package io.github.xiaomisum.robotest.service.runner;

/** 编排资源创建 / 销毁 / 探测失败；message 为脱敏摘要，不含凭据与令牌原文。 */
public class RunnerOrchestrationException extends RuntimeException {

    public RunnerOrchestrationException(String message) {
        super(message);
    }

    public RunnerOrchestrationException(String message, Throwable cause) {
        super(message, cause);
    }
}
