package io.github.xiaomisum.robotest.framework.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 部署保护：V1 单节点与精确 Origin 白名单。 */
class RunnerPropertiesValidationTest {

    @Test
    void multiNode_explicitlyDeclared_failsAtStartup() {
        RunnerProperties properties = new RunnerProperties();
        properties.setMultiNode(true);
        assertThrows(IllegalStateException.class, properties::validate);
    }

    @Test
    void wildcardOrigin_isRejected() {
        RunnerProperties properties = new RunnerProperties();
        properties.setAllowedOrigins(List.of("*"));
        assertThrows(IllegalArgumentException.class, properties::validate);
    }

    @Test
    void exactOrigins_areAccepted() {
        RunnerProperties properties = new RunnerProperties();
        properties.setAllowedOrigins(List.of("https://desktop.example.com"));
        assertDoesNotThrow(properties::validate);
        assertTrue(properties.isOriginAllowed("https://desktop.example.com"));
        assertFalse(properties.isOriginAllowed("https://evil.example.com"));
        assertTrue(properties.isOriginAllowed(null), "非浏览器客户端可缺失 Origin");
    }

    @Test
    void defaultFrameBytes_coverObservationSnapshot() {
        RunnerProperties properties = new RunnerProperties();
        properties.validate();
        assertTrue(properties.getMaxFrameBytes() >= 2 * 128 * 1024,
                "单帧上限须为观察快照 128KB 留出余量，容器默认 8KB 会以 1009 断连");
    }

    @Test
    void frameBytes_outOfRange_isRejected() {
        RunnerProperties properties = new RunnerProperties();
        properties.setMaxFrameBytes(8 * 1024);
        assertThrows(IllegalArgumentException.class, properties::validate);

        properties.setMaxFrameBytes(16 * 1024 * 1024);
        assertThrows(IllegalArgumentException.class, properties::validate);
    }
}
