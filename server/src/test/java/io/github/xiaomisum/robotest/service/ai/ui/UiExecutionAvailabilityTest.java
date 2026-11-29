package io.github.xiaomisum.robotest.service.ai.ui;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertFalse;

/** 批次执行能力判定：无消费者时，配置开关不能放行（详设 3.7 / 3.8）。 */
class UiExecutionAvailabilityTest {

    @Test
    void configTrueWithoutConsumer_isNotAvailable() {
        UiExecutionAvailability availability = new UiExecutionAvailability();
        // 仅模拟运维打开配置用于验证硬闸；反射不能代表消费者已接线，也不代表集成
        ReflectionTestUtils.setField(availability, "enabledByConfig", true);

        assertFalse(availability.available());
    }

    @Test
    void configFalseWithoutConsumer_isNotAvailable() {
        UiExecutionAvailability availability = new UiExecutionAvailability();
        ReflectionTestUtils.setField(availability, "enabledByConfig", false);

        assertFalse(availability.available());
    }
}
