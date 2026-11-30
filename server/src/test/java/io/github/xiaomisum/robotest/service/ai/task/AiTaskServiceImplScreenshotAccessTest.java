package io.github.xiaomisum.robotest.service.ai.task;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.response.file.FileAccessUrlRespDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.repository.ai.UiActionLogMapper;
import io.github.xiaomisum.robotest.service.domain.file.S3StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 截图对象 key 换签（3.10）：任务归属、项目成员、引用归属与换签结果。 */
@ExtendWith(MockitoExtension.class)
class AiTaskServiceImplScreenshotAccessTest {

    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID PROJECT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final String REF = "ai-ui/task/session/shot.png";

    @Mock private AiTaskMapper taskMapper;
    @Mock private UiActionLogMapper uiActionLogMapper;
    @Mock private ProjectAccessGuard projectAccessGuard;
    @Mock private S3StorageService storageService;

    @InjectMocks private AiTaskServiceImpl service;

    private LoginUser loginUser;

    @BeforeEach
    void setUp() {
        loginUser = new LoginUser();
        loginUser.setId(USER_ID);
        loginUser.setActiveProjectId(PROJECT_ID);
    }

    @Test
    void invisibleTask_throwsNotFound() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(null);

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.screenshotAccessUrl(TASK_ID, REF, loginUser));

        assertEquals(ErrorCodeConstants.AI_TASK_NOT_FOUND.code(), error.getCode());
        verifyNoInteractions(projectAccessGuard, uiActionLogMapper, storageService);
    }

    @Test
    void nonMember_throwsNoPermission() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());
        doThrow(ServiceExceptionUtil.get(ErrorCodeConstants.NO_PERMISSION))
                .when(projectAccessGuard).requireProjectMember(PROJECT_ID, USER_ID);

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.screenshotAccessUrl(TASK_ID, REF, loginUser));

        assertEquals(ErrorCodeConstants.NO_PERMISSION.code(), error.getCode());
        verifyNoInteractions(uiActionLogMapper, storageService);
    }

    @Test
    void blankRef_throws1052() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.screenshotAccessUrl(TASK_ID, "  ", loginUser));

        assertEquals(ErrorCodeConstants.UI_SCREENSHOT_REF_INVALID.code(), error.getCode());
        verifyNoInteractions(uiActionLogMapper, storageService);
    }

    @Test
    void refOutsideTask_throws1052() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());
        when(uiActionLogMapper.existsByTaskAndRef(PROJECT_ID, TASK_ID, REF)).thenReturn(false);

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.screenshotAccessUrl(TASK_ID, REF, loginUser));

        assertEquals(ErrorCodeConstants.UI_SCREENSHOT_REF_INVALID.code(), error.getCode());
        verifyNoInteractions(storageService);
    }

    @Test
    void validRef_returnsPresignedUrl() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());
        when(uiActionLogMapper.existsByTaskAndRef(PROJECT_ID, TASK_ID, REF)).thenReturn(true);
        when(storageService.presign(REF)).thenReturn("https://objects.example.com/signed");
        when(storageService.getPresignTtlSeconds()).thenReturn(900);

        FileAccessUrlRespDTO result = service.screenshotAccessUrl(TASK_ID, REF, loginUser);

        assertEquals("https://objects.example.com/signed", result.getUrl());
        assertEquals(900, result.getExpiresIn());
    }

    private AiTask uiTask() {
        AiTask task = new AiTask();
        task.setId(TASK_ID);
        task.setProjectId(PROJECT_ID);
        task.setType(Constants.AiTaskType.UI_EXECUTION);
        task.setSubmittedBy(USER_ID);
        return task;
    }
}
