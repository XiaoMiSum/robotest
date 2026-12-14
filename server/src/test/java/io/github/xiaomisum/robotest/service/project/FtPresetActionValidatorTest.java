package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.model.dto.request.plan.FtPresetActionDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.junit.jupiter.MockitoExtension;
import xyz.migoo.framework.common.exception.ServiceException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class FtPresetActionValidatorTest {

    @InjectMocks
    private FtPresetActionValidator validator;

    @Test
    void rejectsUnsupportedPrimitive() {
        assertThrows(ServiceException.class,
                () -> validator.validate(List.of(step("evaluate", Map.of()))));
    }

    @Test
    void selectRequiresBothFieldsAndPreservesExactOptionValue() {
        for (var invalid : List.<Map<String, Object>>of(Map.of("hint", "地区"),
                Map.of("hint", "地区", "value", " "), Map.of("hint", "地区", "value", 1),
                Map.of("value", "cn-east"))) {
            assertThrows(ServiceException.class, () -> validator.validate(List.of(step("select", invalid))));
        }
        var saved = validator.validate(List.of(step("select", Map.of("hint", "地区", "value", " cn-east "))));
        assertEquals(" cn-east ", saved.getFirst().getParams().get("value"));
    }

    @Test
    void selectAcceptsStructuredHintFields() {
        var saved = validator.validate(List.of(step("select",
                Map.of("hintType", "placeholder", "hintValue", "地区", "value", " cn-east "))));
        assertEquals("placeholder", saved.getFirst().getParams().get("hintType"));
        assertThrows(ServiceException.class, () -> validator.validate(
                List.of(step("select", Map.of("hintType", "text", "hintValue", "地区")))));
    }

    @Test
    void hintHelpersPreferStructuredFieldsAndFallBackToLegacy() {
        assertEquals("placeholder=用户名", FtPresetActionValidator
                .hintOf(Map.of("hintType", "placeholder", "hintValue", "用户名")));
        assertEquals("text=登录", FtPresetActionValidator.hintOf(Map.of("hintValue", "登录")));
        assertEquals("text=登录", FtPresetActionValidator.hintOf(Map.of("hint", "text=登录")));
        assertNull(FtPresetActionValidator.hintOf(Map.of("hintType", "placeholder")));

        assertEquals("欢迎回来", FtPresetActionValidator.rawTextOf(Map.of("hintValue", "欢迎回来")));
        assertEquals("欢迎回来", FtPresetActionValidator.rawTextOf(Map.of("hint", "欢迎回来")));
        assertEquals("欢迎回来", FtPresetActionValidator.rawTextOf(Map.of("value", "欢迎回来")));
        assertNull(FtPresetActionValidator.rawTextOf(Map.of()));
    }

    @Test
    void rejectsMoreThanTwentySteps() {
        List<FtPresetActionDTO> steps = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            steps.add(step("wait", Map.of()));
        }
        assertThrows(ServiceException.class, () -> validator.validate(steps));
    }

    @Test
    void navigateAndAccountFillNeedNoReferenceFields() {
        var steps = validator.validate(List.of(step("navigate", Map.of()),
                step("fill", Map.of("hintType", "placeholder", "hintValue", "用户名", "mode", "account"))));
        assertEquals(2, steps.size());
        assertEquals("navigate", steps.get(0).getAction());
        assertTrue(steps.get(1).getParams().isEmpty() || !steps.get(1).getParams().containsKey("entryName"));
    }

    private FtPresetActionDTO step(String action, Map<String, Object> params) {
        FtPresetActionDTO dto = new FtPresetActionDTO();
        dto.setAction(action);
        dto.setParams(params);
        return dto;
    }
}
