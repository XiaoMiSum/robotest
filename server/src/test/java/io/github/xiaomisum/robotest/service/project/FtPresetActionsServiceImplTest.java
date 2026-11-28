package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtPresetActionDTO;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtPresetActionsSaveReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtPresetActionsRespDTO;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.model.entity.plan.FtPresetActions;
import io.github.xiaomisum.robotest.repository.plan.FtPresetActionsMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FtPresetActionsServiceImplTest {

    @Mock
    private FtPresetActionsMapper presetActionsMapper;
    @Mock
    private FtPresetActionValidator presetActionValidator;
    @Mock
    private ProjectAccessGuard projectAccessGuard;
    @InjectMocks
    private FtPresetActionsServiceImpl service;

    private final UUID projectId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    @Test
    void get_withoutRowReturnsEmptySteps() {
        when(presetActionsMapper.findByProjectId(projectId)).thenReturn(null);

        FtPresetActionsRespDTO result = service.get(projectId, userId);

        assertNotNull(result.getSteps());
        assertTrue(result.getSteps().isEmpty());
        assertNull(result.getUpdatedAt());
        verify(projectAccessGuard).requireProjectMember(projectId, userId);
    }

    @Test
    void save_insertsWhenProjectHasNoRow() {
        FtPresetActionDTO step = step("navigate");
        when(presetActionValidator.validate(any(), eq(projectId), eq(true), isNull(), isNull()))
                .thenReturn(List.of(ftStep("navigate")));

        service.save(projectId, userId, request(step));

        ArgumentCaptor<FtPresetActions> captor = ArgumentCaptor.forClass(FtPresetActions.class);
        verify(presetActionsMapper).insert(captor.capture());
        assertEquals(projectId, captor.getValue().getProjectId());
        assertEquals("navigate", captor.getValue().getSteps().get(0).getAction());
    }

    @Test
    void save_updatesOnlyStepsWhenRowExists() {
        UUID rowId = UUID.randomUUID();
        FtPresetActions existing = new FtPresetActions();
        existing.setId(rowId);
        existing.setProjectId(projectId);
        when(presetActionsMapper.findByProjectId(projectId)).thenReturn(existing);
        when(presetActionValidator.validate(any(), eq(projectId), eq(true), isNull(), isNull()))
                .thenReturn(List.of(ftStep("click")));

        service.save(projectId, userId, request(step("click")));

        ArgumentCaptor<FtPresetActions> captor = ArgumentCaptor.forClass(FtPresetActions.class);
        verify(presetActionsMapper).updateById(captor.capture());
        assertEquals(rowId, captor.getValue().getId());
        assertEquals("click", captor.getValue().getSteps().get(0).getAction());
        verify(presetActionsMapper, never()).insert(any(FtPresetActions.class));
    }

    private FtPresetActionsSaveReqDTO request(FtPresetActionDTO step) {
        FtPresetActionsSaveReqDTO reqDTO = new FtPresetActionsSaveReqDTO();
        reqDTO.setSteps(List.of(step));
        return reqDTO;
    }

    private FtPresetActionDTO step(String action) {
        FtPresetActionDTO dto = new FtPresetActionDTO();
        dto.setAction(action);
        return dto;
    }

    private FtEnvironment.PresetAction ftStep(String action) {
        FtEnvironment.PresetAction step = new FtEnvironment.PresetAction();
        step.setAction(action);
        return step;
    }
}
