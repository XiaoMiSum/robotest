package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FtEnvironmentConnectionTesterTest {

    @Test
    void treats2xxAnd3xxAsReachableAnd4xx5xxAsFailure() {
        var result = FtEnvironmentConnectionTester.test(
                List.of(entry("Web端", "https://a"), entry("后台", "https://b"), entry("旧站", "https://c")),
                url -> switch (url) {
                    case "https://a" -> 200;
                    case "https://b" -> 302;
                    default -> 503;
                });

        assertFalse(result.getSuccess());
        assertEquals(3, result.getTotal());
        assertEquals(2, result.getReachable());
        assertTrue(result.getItems().get(0).getSuccess());
        assertTrue(result.getItems().get(1).getSuccess());
        assertFalse(result.getItems().get(2).getSuccess());
        assertEquals("HTTP 503", result.getItems().get(2).getMessage());
    }

    @Test
    void allReachableMarksSuccess() {
        var result = FtEnvironmentConnectionTester.test(
                List.of(entry("Web端", "https://a")), url -> 204);

        assertTrue(result.getSuccess());
        assertEquals(1, result.getReachable());
        assertTrue(result.getDurationMs() >= 0);
    }

    private FtEnvironment.EntryUrl entry(String name, String url) {
        FtEnvironment.EntryUrl entry = new FtEnvironment.EntryUrl();
        entry.setName(name);
        entry.setUrl(url);
        return entry;
    }
}
