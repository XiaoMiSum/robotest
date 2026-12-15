package io.github.xiaomisum.robotest.service.ai.task;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiActionLogRespDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.model.entity.ai.UiActionLog;
import io.github.xiaomisum.robotest.repository.ai.AiTaskExecutionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.repository.ai.UiActionLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;
import xyz.migoo.framework.common.pojo.PageParam;
import xyz.migoo.framework.common.pojo.PageResult;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** UI 执行动作明细分页（3.10）：可见性、项目成员、执行定位、分页与观察展开口径。 */
@ExtendWith(MockitoExtension.class)
class AiTaskServiceImplActionLogsTest {

    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID EXEC_ID = UUID.randomUUID();
    private static final UUID PROJECT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID NODE_ID = UUID.randomUUID();

    @Mock private AiTaskMapper taskMapper;
    @Mock private AiTaskExecutionMapper executionMapper;
    @Mock private UiActionLogMapper uiActionLogMapper;
    @Mock private ProjectAccessGuard projectAccessGuard;

    @InjectMocks private AiTaskServiceImpl service;

    private LoginUser loginUser;

    @BeforeEach
    void setUp() {
        loginUser = new LoginUser();
        loginUser.setId(USER_ID);
        loginUser.setActiveProjectId(PROJECT_ID);
    }

    @Test
    void invisibleTask_throws110() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(null);

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.getActionLogs(TASK_ID, null, null, null, null, loginUser));

        assertEquals(ErrorCodeConstants.AI_TASK_NOT_FOUND.code(), error.getCode());
        verifyNoInteractions(projectAccessGuard, uiActionLogMapper);
    }

    @Test
    void nonMember_throwsNoPermission() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());
        doThrow(ServiceExceptionUtil.get(ErrorCodeConstants.NO_PERMISSION))
                .when(projectAccessGuard).requireProjectMember(PROJECT_ID, USER_ID);

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.getActionLogs(TASK_ID, null, null, null, null, loginUser));

        assertEquals(ErrorCodeConstants.NO_PERMISSION.code(), error.getCode());
        verifyNoInteractions(uiActionLogMapper);
    }

    @Test
    void nonUiTask_returnsEmptyPage() {
        AiTask task = uiTask();
        task.setType("requirement_import");
        when(taskMapper.selectById(TASK_ID)).thenReturn(task);

        PageResult<AiActionLogRespDTO> page = service.getActionLogs(TASK_ID, null, null, null, null, loginUser);

        assertEquals(0, page.getList().size());
        assertEquals(0L, page.getTotal());
        verifyNoInteractions(uiActionLogMapper, executionMapper);
    }

    @Test
    void executionOfAnotherTask_throws125() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());
        when(executionMapper.selectById(EXEC_ID)).thenReturn(null);

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.getActionLogs(TASK_ID, EXEC_ID, null, null, null, loginUser));

        assertEquals(ErrorCodeConstants.AI_EXECUTION_NOT_FOUND.code(), error.getCode());
        verifyNoInteractions(uiActionLogMapper);
    }

    @Test
    void missingFrozenSnapshot_leavesCaseTitleNull() {
        AiTask task = uiTask();
        task.setInput(null);
        when(taskMapper.selectById(TASK_ID)).thenReturn(task);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution());
        when(uiActionLogMapper.findPage(any(), eq(PROJECT_ID), eq(EXEC_ID), eq(null)))
                .thenReturn(new PageResult<>(List.of(row("action", null, null)), 1L));

        PageResult<AiActionLogRespDTO> page = service.getActionLogs(TASK_ID, null, null, null, null, loginUser);

        assertNull(page.getList().get(0).getCaseTitle());
    }

    @Test
    void withoutExecution_returnsEmptyPage() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(null);

        PageResult<AiActionLogRespDTO> page = service.getActionLogs(TASK_ID, null, null, null, null, loginUser);

        assertEquals(0, page.getList().size());
        assertEquals(0L, page.getTotal());
        verifyNoInteractions(uiActionLogMapper);
    }

    @Test
    void paging_defaultsAndObservationFilter() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());
        when(executionMapper.selectById(EXEC_ID)).thenReturn(execution());
        Map<String, Object> observation = Map.of("text", "被遮罩层覆盖");
        when(uiActionLogMapper.findPage(any(), eq(PROJECT_ID), eq(EXEC_ID), eq(null)))
                .thenReturn(new PageResult<>(List.of(
                        row("action", Map.of("hint", "x"), observation),
                        row("action_failed", null, observation),
                        row("verdict", null, observation)), 143L));

        PageResult<AiActionLogRespDTO> page = service.getActionLogs(TASK_ID, EXEC_ID, null, null, null, loginUser);

        assertEquals(143L, page.getTotal());
        assertEquals(3, page.getList().size());
        assertNull(page.getList().get(0).getObservation());
        assertEquals(observation, page.getList().get(1).getObservation());
        assertEquals(observation, page.getList().get(2).getObservation());
        assertEquals("e12", page.getList().get(1).getTargetRef());
        assertEquals(2, page.getList().get(1).getCaseSort());
        assertEquals(5, page.getList().get(1).getSeq());
        // 用例标题只在冻结快照里：执行行只存 nodeId，标题按 nodeId 回查
        assertEquals("新建工作空间", page.getList().get(0).getCaseTitle());
        assertEquals("点击「新建空间」按钮", page.getList().get(0).getActionText());

        ArgumentCaptor<PageParam> captor = ArgumentCaptor.forClass(PageParam.class);
        verify(uiActionLogMapper).findPage(captor.capture(), eq(PROJECT_ID), eq(EXEC_ID), eq(null));
        assertEquals(1, captor.getValue().getPageNo());
        assertEquals(100, captor.getValue().getPageSize());
    }

    @Test
    void paging_latestExecutionAndClampedParams() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask());
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution());
        when(uiActionLogMapper.findPage(any(), eq(PROJECT_ID), eq(EXEC_ID), eq(NODE_ID)))
                .thenReturn(new PageResult<>(List.of(), 0L));

        service.getActionLogs(TASK_ID, null, NODE_ID, 0, 999, loginUser);

        ArgumentCaptor<PageParam> captor = ArgumentCaptor.forClass(PageParam.class);
        verify(uiActionLogMapper).findPage(captor.capture(), eq(PROJECT_ID), eq(EXEC_ID), eq(NODE_ID));
        assertEquals(1, captor.getValue().getPageNo());
        assertEquals(500, captor.getValue().getPageSize());
        verify(projectAccessGuard).requireProjectMember(PROJECT_ID, USER_ID);
    }

    private static AiTask uiTask() {
        AiTask task = new AiTask();
        task.setId(TASK_ID);
        task.setProjectId(PROJECT_ID);
        task.setSubmittedBy(USER_ID);
        task.setType(Constants.AiTaskType.UI_EXECUTION);
        Map<String, Object> frozen = new java.util.LinkedHashMap<>();
        frozen.put("cases", List.of(Map.of("nodeId", NODE_ID.toString(), "title", "新建工作空间")));
        Map<String, Object> input = new java.util.LinkedHashMap<>();
        input.put("frozen", frozen);
        task.setInput(input);
        return task;
    }

    private static AiTaskExecution execution() {
        AiTaskExecution execution = new AiTaskExecution();
        execution.setId(EXEC_ID);
        execution.setTaskId(TASK_ID);
        return execution;
    }

    private static UiActionLog row(String kind, Map<String, Object> params, Map<String, Object> observation) {
        UiActionLog row = new UiActionLog();
        row.setId(UUID.randomUUID());
        row.setExecutionId(EXEC_ID);
        row.setSnapshotNodeId(NODE_ID);
        row.setCaseSort(2);
        row.setPhase("step_2");
        row.setSeq(5);
        row.setKind(kind);
        row.setAction("click");
        row.setTargetRef("e12");
        row.setParams(params);
        row.setActionText("点击「新建空间」按钮");
        row.setReasonCode("covered");
        row.setObservation(observation);
        row.setObservationDigest("digest");
        row.setScreenshotRef(null);
        row.setTokensIn(0);
        row.setTokensOut(0);
        row.setCreatedAt(LocalDateTime.of(2026, 10, 14, 3, 1, 12));
        return row;
    }
}
