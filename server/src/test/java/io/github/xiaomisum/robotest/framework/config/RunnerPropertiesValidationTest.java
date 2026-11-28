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
}
