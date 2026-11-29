package io.github.xiaomisum.robotest.service.ai.ui;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * UI 批次执行能力的唯一判定（详设 3.7 / 3.8）：预检与提交共用同一口径，避免两处漂移。
 */
@Component
public class UiExecutionAvailability {

    /**
     * V1 没有可接管批次的执行器（CLI 不消费、WP-5.2 主循环未接线）。
     * 编译期常量确保配置或反射都无法在生产路径打开；接线后改为读取消费者注册状态。
     */
    private static final boolean BATCH_CONSUMER_READY = false;

    @Value("${robotest.ai.ui-execution.enabled:false}")
    private boolean enabledByConfig;

    /**
     * 当前是否允许发起 UI 批次；当前无消费者时恒为 false，预检不把 Runner 在线当作替代。
     */
    public boolean available() {
        return enabledByConfig && BATCH_CONSUMER_READY;
    }
}
