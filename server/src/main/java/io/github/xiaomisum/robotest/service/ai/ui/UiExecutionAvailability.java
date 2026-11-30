package io.github.xiaomisum.robotest.service.ai.ui;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * UI 批次执行能力的唯一判定（详设 3.7 / 3.8）：预检与提交共用同一口径，避免两处漂移。
 */
@Component
public class UiExecutionAvailability {

    @Value("${robotest.ai.ui-execution.enabled:false}")
    private boolean enabledByConfig;

    /** 批次主循环与 Runner v2 批次协议已接线；由部署方在 Runner 准入与注册凭据就绪后显式打开。 */
    @Value("${robotest.ai.ui-execution.batch-consumer-ready:false}")
    private boolean batchConsumerReady;

    /**
     * 当前是否允许发起 UI 批次；消费者未就绪时配置打开也不得建任务或占租约，
     * 且不以 Runner 在线状态替代批次执行能力。
     */
    public boolean available() {
        return enabledByConfig && batchConsumerReady;
    }
}
