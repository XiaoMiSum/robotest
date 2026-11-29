package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.model.dto.request.plan.FtPresetActionDTO;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import xyz.migoo.framework.common.exception.ServiceException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FtPresetActionValidatorTest {

    @Mock
    private FtEnvironmentMapper environmentMapper;
    @InjectMocks
    private FtPresetActionValidator validator;

    private final UUID projectId = UUID.randomUUID();

    @Test
    void rejectsUnsupportedPrimitive() {
        assertThrows(ServiceException.class,
                () -> validator.validate(List.of(step("evaluate", Map.of())), projectId, false, Set.of(), Set.of()));
    }

    @Test
    void selectRequiresBothFieldsAndPreservesExactOptionValueAtBothScopes() {
        when(environmentMapper.listByProject(projectId)).thenReturn(List.of());
        for (boolean projectLevel : List.of(false, true)) {
            for (var invalid : List.<Map<String, Object>>of(Map.of("hint", "地区"),
                    Map.of("hint", "地区", "value", " "), Map.of("hint", "地区", "value", 1),
                    Map.of("value", "cn-east"))) {
                assertThrows(ServiceException.class, () -> validator.validate(List.of(step("select", invalid)),
                        projectId, projectLevel, Set.of(), Set.of()));
            }
            var saved = validator.validate(List.of(step("select", Map.of("hint", "地区", "value", " cn-east "))),
                    projectId, projectLevel, Set.of(), Set.of());
            assertEquals(" cn-east ", saved.getFirst().getParams().get("value"));
        }
    }

    @Test
    void rejectsMoreThanTwentySteps() {
        List<FtPresetActionDTO> steps = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            steps.add(step("wait", Map.of()));
        }
        assertThrows(ServiceException.class,
                () -> validator.validate(steps, projectId, false, Set.of(), Set.of()));
    }

    @Test
    void resolvesReferencesAgainstCurrentEnvironment() {
        var steps = validator.validate(List.of(step("navigate", Map.of("entryName", "Web端")),
                        step("fill", Map.of("credentialAlias", "管理员"))),
                projectId, false, Set.of("Web端"), Set.of("管理员"));
        assertEquals(2, steps.size());
        assertEquals("Web端", steps.get(0).getParams().get("entryName"));
    }

    @Test
    void unresolvedReferenceRejected() {
        assertThrows(ServiceException.class,
                () -> validator.validate(List.of(step("navigate", Map.of("entryName", "不存在"))),
                        projectId, false, Set.of("Web端"), Set.of()));
    }

    @Test
    void projectLevelResolvesAgainstAnyEnvironmentInProject() {
        FtEnvironment environment = new FtEnvironment();
        FtEnvironment.EntryUrl entry = new FtEnvironment.EntryUrl();
        entry.setName("Web端");
        environment.setEntryUrls(List.of(entry));
        when(environmentMapper.listByProject(projectId)).thenReturn(List.of(environment));

        var steps = validator.validate(List.of(step("navigate", Map.of("entryName", "Web端"))),
                projectId, true, null, null);
        assertEquals("Web端", steps.get(0).getParams().get("entryName"));
    }

    @Test
    void removalOfReferencedEntryRejected() {
        FtEnvironment.PresetAction action = new FtEnvironment.PresetAction();
        action.setAction("navigate");
        action.setParams(Map.of("entryName", "Web端"));

        assertThrows(ServiceException.class,
                () -> validator.assertNoBrokenReference(List.of(action), Set.of("Web端"), Set.of()));
        assertDoesNotThrow(() -> validator.assertNoBrokenReference(List.of(action), Set.of("API端"), Set.of()));
    }

    private FtPresetActionDTO step(String action, Map<String, Object> params) {
        FtPresetActionDTO dto = new FtPresetActionDTO();
        dto.setAction(action);
        dto.setParams(params);
        return dto;
    }
}
