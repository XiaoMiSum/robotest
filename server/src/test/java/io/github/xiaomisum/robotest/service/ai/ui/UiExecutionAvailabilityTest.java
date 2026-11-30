package io.github.xiaomisum.robotest.service.ai.ui;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 批次执行能力判定：总开关与消费者就绪开关须同时显式打开（详设 3.7 / 3.8）。 */
class UiExecutionAvailabilityTest {

    @Test
    void configTrueWithoutConsumerReady_isNotAvailable() {
        UiExecutionAvailability availability = new UiExecutionAvailability();
        ReflectionTestUtils.setField(availability, "enabledByConfig", true);
        ReflectionTestUtils.setField(availability, "batchConsumerReady", false);

        assertFalse(availability.available());
    }

    @Test
    void consumerReadyWithoutConfig_isNotAvailable() {
        UiExecutionAvailability availability = new UiExecutionAvailability();
        ReflectionTestUtils.setField(availability, "enabledByConfig", false);
        ReflectionTestUtils.setField(availability, "batchConsumerReady", true);

        assertFalse(availability.available());
    }

    @Test
    void bothSwitchesOpen_isAvailable() {
        UiExecutionAvailability availability = new UiExecutionAvailability();
        ReflectionTestUtils.setField(availability, "enabledByConfig", true);
        ReflectionTestUtils.setField(availability, "batchConsumerReady", true);

        assertTrue(availability.available());
    }

    @Test
    void defaults_areNotAvailable() {
        assertFalse(new UiExecutionAvailability().available());
    }
}
