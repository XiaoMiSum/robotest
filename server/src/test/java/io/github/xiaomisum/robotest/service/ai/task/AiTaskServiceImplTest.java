package io.github.xiaomisum.robotest.service.ai.task;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiTaskConfirmReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiTaskExecutionCreateReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiTaskPageReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiTaskSubmitReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.ai.AiVerdictReviewSubmitReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskConfirmRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskCountRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskEventsRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskProposalRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskSplitSummaryRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiVerdictReviewListRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiVerdictReviewRespDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskAdoption;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskProposal;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskTraceEvent;
import io.github.xiaomisum.robotest.model.entity.ai.UiVerdictReview;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import io.github.xiaomisum.robotest.repository.ai.AiTaskAdoptionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskExecutionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskProposalMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskTraceEventMapper;
import io.github.xiaomisum.robotest.repository.ai.UiVerdictReviewMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanNodeSnapshotMapper;
import io.github.xiaomisum.robotest.repository.requirement.RequirementMapper;
import io.github.xiaomisum.robotest.service.ai.config.AiSettingsReader;
import io.github.xiaomisum.robotest.service.ai.task.core.BudgetGuard;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.ai.task.core.TaskExecutionDispatcher;
import io.github.xiaomisum.robotest.service.ai.task.core.TraceRecorder;
import io.github.xiaomisum.robotest.service.ai.task.type.TaskTypeAdapter;
import io.github.xiaomisum.robotest.service.ai.task.type.TaskTypeAdapterRegistry;
import io.github.xiaomisum.robotest.service.ai.ui.UiVerdictReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;
import xyz.migoo.framework.common.pojo.PageResult;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 统一任务资源（总册 3.6）单测：提交（创建即启动）、列表 / 详情、轨迹、终止 / 再次执行、
 * 提案确认逐项事务与跨层查询入口。
 */
@ExtendWith(MockitoExtension.class)
class AiTaskServiceImplTest {

    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID EXEC_ID = UUID.randomUUID();
    private static final UUID PREV_EXEC_ID = UUID.randomUUID();
    private static final UUID PROJECT_ID = UUID.randomUUID();
    private static final UUID WORKSPACE_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID OTHER_ID = UUID.randomUUID();
    private static final UUID MODEL_ID = UUID.randomUUID();
    private static final UUID NEW_MODEL_ID = UUID.randomUUID();
    private static final String TYPE = "requirement_import";
    private static final Map<String, Object> BUDGET = Map.of(
            "maxSteps", 40, "maxTokens", 200000, "maxCost", 5);

    @Mock
    private AiTaskMapper taskMapper;
    @Mock
    private AiTaskExecutionMapper executionMapper;
    @Mock
    private AiTaskProposalMapper proposalMapper;
    @Mock
    private AiTaskAdoptionMapper adoptionMapper;
    @Mock
    private AiTaskTraceEventMapper traceEventMapper;
    @Mock
    private AiSettingsReader settingsReader;
    @Mock
    private TaskTypeAdapterRegistry adapterRegistry;
    @Mock
    private BudgetGuard budgetGuard;
    @Mock
    private ProposalAdopterRegistry adopterRegistry;
    @Mock
    private TaskExecutionDispatcher executionDispatcher;
    @Mock
    private TraceRecorder traceRecorder;
    @Mock
    private ExecutionLifecycle executionLifecycle;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private RequirementMapper requirementMapper;
    @Mock
    private TaskTypeAdapter adapter;
    @Mock
    private ProjectAccessGuard projectAccessGuard;
    @Mock
    private UiVerdictReviewMapper verdictReviewMapper;
    @Mock
    private TestPlanNodeSnapshotMapper planNodeSnapshotMapper;
    @Mock
    private UiVerdictReviewService verdictReviewService;

    @InjectMocks
    private AiTaskServiceImpl service;

    private LoginUser loginUser;

    @BeforeEach
    void setUp() {
        loginUser = new LoginUser();
        loginUser.setId(USER_ID);
        loginUser.setWorkspaceAuthorities(new ArrayList<>());
        loginUser.setActiveWorkspaceId(WORKSPACE_ID);
        loginUser.setActiveProjectId(PROJECT_ID);

        lenient().when(settingsReader.settings())
                .thenReturn(new AiSettingsReader.AiSettings(true, MODEL_ID, 600, 2));
        lenient().when(settingsReader.usableModel()).thenReturn(model());
        lenient().when(adapterRegistry.get(TYPE)).thenReturn(adapter);
        lenient().when(budgetGuard.sign(any(), any())).thenReturn(BUDGET);
        // 纯单测无 MP 主键填充：插入桩补写 id，保证后续按 id 流转
        lenient().doAnswer(invocation -> {
            AiTask entity = invocation.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(TASK_ID);
            }
            return 1;
        }).when(taskMapper).insert(any(AiTask.class));
        lenient().doAnswer(invocation -> {
            AiTaskExecution entity = invocation.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(EXEC_ID);
            }
            return 1;
        }).when(executionMapper).insert(any(AiTaskExecution.class));
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    // ---------- 3.6.2 提交（创建即启动） ----------

    @Test
    void submit_waitSecondsInvalid_throws123() {
        AiTaskSubmitReqDTO req = submitReq(11);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.submit(req, PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser));
        assertEquals(ErrorCodeConstants.AI_WAIT_SECONDS_INVALID.code(), exception.getCode());
        verifyNoInteractions(taskMapper, executionDispatcher);
    }

    @Test
    void submit_switchOff_throws101() {
        when(settingsReader.settings()).thenReturn(new AiSettingsReader.AiSettings(false, MODEL_ID, 600, 2));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.submit(submitReq(0), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser));
        assertEquals(ErrorCodeConstants.AI_DISABLED.code(), exception.getCode());
    }

    @Test
    void submit_unknownType_throws114() {
        when(adapterRegistry.get(TYPE)).thenReturn(null);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.submit(submitReq(0), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser));
        assertEquals(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED.code(), exception.getCode());
    }

    @Test
    void submit_inputInvalid_throws115() {
        org.mockito.Mockito.doThrow(ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_INPUT_INVALID))
                .when(adapter).validateInput(any(), any());

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.submit(submitReq(0), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser));
        assertEquals(ErrorCodeConstants.AI_TASK_INPUT_INVALID.code(), exception.getCode());
        verify(taskMapper, never()).insert(any(AiTask.class));
    }

    @Test
    void submit_budgetOverUpperBound_throws126() {
        when(budgetGuard.sign(any(), any()))
                .thenThrow(ServiceExceptionUtil.get(ErrorCodeConstants.AI_EXECUTION_BUDGET_INVALID));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.submit(submitReq(0), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser));
        assertEquals(ErrorCodeConstants.AI_EXECUTION_BUDGET_INVALID.code(), exception.getCode());
    }

    @Test
    void submit_success_createsTaskAndExecution_triggersRunner() {
        when(executionMapper.selectMaxSeqByTaskId(TASK_ID)).thenReturn(0);

        AiTaskRespDTO resp = service.submit(submitReq(0), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser);

        ArgumentCaptor<AiTask> taskCaptor = ArgumentCaptor.forClass(AiTask.class);
        verify(taskMapper).insert(taskCaptor.capture());
        AiTask created = taskCaptor.getValue();
        assertEquals(Constants.AiTaskFlowStatus.RUNNING, created.getStatus());
        assertEquals(TYPE, created.getType());
        assertEquals(PROJECT_ID, created.getProjectId());
        assertEquals(WORKSPACE_ID, created.getWorkspaceId());
        assertEquals(USER_ID, created.getSubmittedBy());

        ArgumentCaptor<AiTaskExecution> execCaptor = ArgumentCaptor.forClass(AiTaskExecution.class);
        verify(executionMapper).insert(execCaptor.capture());
        AiTaskExecution execution = execCaptor.getValue();
        assertEquals(TASK_ID, execution.getTaskId());
        assertEquals(1, execution.getSeq());
        assertEquals(Constants.AiTaskExecutionStatus.RUNNING, execution.getStatus());
        assertEquals(MODEL_ID, execution.getModelId());
        assertEquals(BUDGET, execution.getBudget());
        assertNotNull(execution.getHeartbeatAt());

        assertNotNull(resp.getExecutionId());
        assertEquals(BUDGET, resp.getBudget());
        assertEquals(Constants.AiTaskFlowStatus.RUNNING, resp.getStatus());
        // 创建即启动：无活动事务时直接触发执行核（@Async）
        verify(executionDispatcher).dispatch(any(TaskExecutionDispatcher.DispatchContext.class));
    }

    /** 标题在提交创建时按「类型描述 - 来源标题」生成并入库，执行不改写（详设 3.6.1） */
    @Test
    void submit_persistsGeneratedTitleAtCreation() {
        when(executionMapper.selectMaxSeqByTaskId(TASK_ID)).thenReturn(0);
        when(adapter.sourceTitle(any(), any())).thenReturn("  需求规格V2.md  ");

        service.submit(submitReq(0), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser);

        ArgumentCaptor<AiTask> taskCaptor = ArgumentCaptor.forClass(AiTask.class);
        verify(taskMapper).insert(taskCaptor.capture());
        assertEquals("需求导入 - 需求规格V2.md", taskCaptor.getValue().getTitle());
    }

    @Test
    void submit_activeTransaction_startsOnceAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.submit(submitReq(0), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser);

            verify(executionDispatcher, never()).dispatch(any());
            assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
            TransactionSynchronizationManager.getSynchronizations().get(0).afterCommit();
            verify(executionDispatcher).dispatch(any(TaskExecutionDispatcher.DispatchContext.class));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void submit_executionInsertFails_rollsBackAndDoesNotStart() {
        when(executionMapper.insert(any(AiTaskExecution.class)))
                .thenThrow(new IllegalStateException("insert failed"));

        assertThrows(IllegalStateException.class,
                () -> service.submit(submitReq(0), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser));

        verify(transactionManager).rollback(any());
        verify(executionDispatcher, never()).dispatch(any());
    }

    @Test
    void submit_capabilityVision_resolvesVisionModel() {
        when(adapter.requiredCapability(any(), any())).thenReturn("vision");
        when(settingsReader.resolveModel(null, "vision")).thenReturn(null);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.submit(submitReq(0), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser));
        assertEquals(ErrorCodeConstants.AI_VISION_MODEL_NOT_CONFIGURED.code(), exception.getCode());
    }

    /** vector_reindex 豁免 chat 模型选型（总册 4.2）：不解析模型、不报错，执行行 model_id 为空 */
    @Test
    void submit_vectorReindex_exemptsChatModelResolution() {
        TaskTypeAdapter vectorAdapter = org.mockito.Mockito.mock(TaskTypeAdapter.class);
        when(adapterRegistry.get(Constants.AiTaskType.VECTOR_REINDEX)).thenReturn(vectorAdapter);
        AiTaskSubmitReqDTO req = new AiTaskSubmitReqDTO();
        req.setType(Constants.AiTaskType.VECTOR_REINDEX);
        req.setInput(Map.of());
        req.setWaitSeconds(0);

        AiTaskRespDTO resp = service.submit(req, PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser);

        verify(settingsReader, never()).usableModel();
        verify(settingsReader, never()).resolveModel(any(), any());
        ArgumentCaptor<AiTaskExecution> captor = ArgumentCaptor.forClass(AiTaskExecution.class);
        verify(executionMapper).insert(captor.capture());
        assertNull(captor.getValue().getModelId());
        verify(executionDispatcher).dispatch(any(TaskExecutionDispatcher.DispatchContext.class));
        assertEquals(Constants.AiTaskFlowStatus.RUNNING, resp.getStatus());
    }

    @Test
    void submit_waitSeconds_terminalTask_returnsDetail() {
        when(executionMapper.selectMaxSeqByTaskId(TASK_ID)).thenReturn(0);
        AiTask running = task(Constants.AiTaskFlowStatus.RUNNING);
        AiTask done = task(Constants.AiTaskFlowStatus.PROPOSALS_READY);
        when(taskMapper.selectById(TASK_ID)).thenReturn(running, done);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));

        AiTaskRespDTO resp = service.submit(submitReq(1), PROJECT_ID, WORKSPACE_ID, USER_ID, loginUser);

        assertEquals(Constants.AiTaskFlowStatus.PROPOSALS_READY, resp.getStatus());
        assertEquals(EXEC_ID, resp.getLatestExecution().getExecutionId());
    }

    @Test
    void submitInternal_sameValidationPath_disabled_throws101() {
        when(settingsReader.settings()).thenReturn(new AiSettingsReader.AiSettings(false, MODEL_ID, 600, 2));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.submitInternal(TYPE, Map.of("fileId", "f-1"), USER_ID, PROJECT_ID, WORKSPACE_ID));
        assertEquals(ErrorCodeConstants.AI_DISABLED.code(), exception.getCode());
    }

    // ---------- 3.6.3 列表、计数与详情 ----------

    @Test
    void page_mapsListItems() {
        AiTaskPageReqDTO pageReq = new AiTaskPageReqDTO();
        AiTask titled = task(Constants.AiTaskFlowStatus.RUNNING);
        titled.setTitle("登录用例生成");
        // 他人提交的任务同样出现在列表，submittedBy 随列表项下发供前端展示发起人
        titled.setSubmittedBy(OTHER_ID);
        when(taskMapper.findPage(pageReq, PROJECT_ID, null, null))
                .thenReturn(new PageResult<>(List.of(titled), 1L));
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("running"));

        PageResult<AiTaskRespDTO> page = service.page(pageReq, PROJECT_ID);

        assertEquals(1, page.getTotal());
        assertEquals(TASK_ID, page.getList().get(0).getTaskId());
        assertEquals("登录用例生成", page.getList().get(0).getTitle());
        assertEquals(OTHER_ID, page.getList().get(0).getSubmittedBy());
        assertEquals(EXEC_ID, page.getList().get(0).getLatestExecution().getExecutionId());
        // 列表项不下发 resultMeta / proposals / documentMeta（3.6.3）
        assertNull(page.getList().get(0).getProposals());
        assertNull(page.getList().get(0).getDocumentMeta());
    }

    @Test
    void countActive_returnsRunningCount() {
        when(taskMapper.countActive(PROJECT_ID)).thenReturn(3L);

        AiTaskCountRespDTO resp = service.countActive(PROJECT_ID);
        assertEquals(Long.valueOf(3L), resp.getCount());
    }

    @Test
    void detail_notVisible_throws110() {
        AiTask others = task(Constants.AiTaskFlowStatus.RUNNING);
        others.setSubmittedBy(OTHER_ID);
        when(taskMapper.selectById(TASK_ID)).thenReturn(others);
        loginUser.setActiveProjectId(null);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.getDetail(TASK_ID, loginUser));
        assertEquals(ErrorCodeConstants.AI_TASK_NOT_FOUND.code(), exception.getCode());
    }

    @Test
    void detail_proposalsReady_returnsLatestExecutionProposals() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.PROPOSALS_READY));
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));
        AiTaskAdoption adopted = adoption("p1", "adopted");
        adopted.setNote("采纳说明");
        when(proposalMapper.selectByExecution(EXEC_ID)).thenReturn(List.of(proposal("p1", "pending")));
        when(adoptionMapper.selectByExecution(EXEC_ID)).thenReturn(List.of(adopted));

        AiTaskRespDTO resp = service.getDetail(TASK_ID, loginUser);

        assertEquals(1, resp.getProposals().size());
        assertEquals("p1", resp.getProposals().get(0).getKey());
        // 有采纳记录时按动作与 note 回填（3.6.3）
        assertEquals("adopted", resp.getProposals().get(0).getConfirmStatus());
        assertEquals("采纳说明", resp.getProposals().get(0).getNote());
        assertNotNull(resp.getLatestExecution());
    }

    @Test
    void detail_resultMetaNestedDocumentMeta_returnsDetectedVersion() {
        AiTask importTask = task(Constants.AiTaskFlowStatus.PROPOSALS_READY);
        importTask.setResultMeta(Map.of("documentMeta", Map.of(
                "detectedVersion", "V3.0", "versionEvidence", "文档版本为 V3.0")));
        when(taskMapper.selectById(TASK_ID)).thenReturn(importTask);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));
        when(proposalMapper.selectByExecution(EXEC_ID)).thenReturn(List.of());
        when(adoptionMapper.selectByExecution(EXEC_ID)).thenReturn(List.of());

        AiTaskRespDTO resp = service.getDetail(TASK_ID, loginUser);

        assertNotNull(resp.getDocumentMeta());
        assertEquals("V3.0", resp.getDocumentMeta().getDetectedVersion());
        assertEquals("文档版本为 V3.0", resp.getDocumentMeta().getVersionEvidence());
    }

    @Test
    void detail_closed_rejectedProposalReturnsNote() {
        AiTask closed = task(Constants.AiTaskFlowStatus.CLOSED);
        closed.setTitle("登录用例生成");
        when(taskMapper.selectById(TASK_ID)).thenReturn(closed);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));
        when(proposalMapper.selectByExecution(EXEC_ID))
                .thenReturn(List.of(proposal("p1", "pending"), proposal("p2", "pending")));
        AiTaskAdoption rejected = adoption("p2", "rejected");
        rejected.setNote("本期不支持短信登录");
        when(adoptionMapper.selectByExecution(EXEC_ID)).thenReturn(List.of(rejected));

        AiTaskRespDTO resp = service.getDetail(TASK_ID, loginUser);

        assertEquals("登录用例生成", resp.getTitle());
        assertEquals(2, resp.getProposals().size());
        assertEquals("rejected", resp.getProposals().get(1).getConfirmStatus());
        assertEquals("本期不支持短信登录", resp.getProposals().get(1).getNote());
        assertNull(resp.getProposals().get(0).getNote());
    }

    @Test
    void detail_missingTask_throws110() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(null);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.getDetail(TASK_ID, loginUser));
        assertEquals(ErrorCodeConstants.AI_TASK_NOT_FOUND.code(), exception.getCode());
    }

    @Test
    void detail_specifyingExecution_returnsThatExecutionAndAllExecutions() {
        AiTaskExecution older = execution(PREV_EXEC_ID, 1);
        AiTaskExecution latest = execution(EXEC_ID, 2);
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.PROPOSALS_READY));
        when(executionMapper.selectById(PREV_EXEC_ID)).thenReturn(older);
        when(executionMapper.selectListByTaskId(TASK_ID)).thenReturn(List.of(latest, older));
        when(proposalMapper.selectByExecution(PREV_EXEC_ID)).thenReturn(List.of(proposal("old-1", "pending")));
        when(adoptionMapper.selectByExecution(PREV_EXEC_ID)).thenReturn(List.of());

        AiTaskRespDTO resp = service.getDetail(TASK_ID, PREV_EXEC_ID, loginUser);

        assertEquals(PREV_EXEC_ID, resp.getLatestExecution().getExecutionId());
        assertEquals(1, resp.getProposals().size());
        assertEquals("old-1", resp.getProposals().get(0).getKey());
        assertEquals(2, resp.getExecutions().size());
        assertEquals(2, resp.getExecutions().get(0).getSeq());
    }

    @Test
    void detail_executionNotBelongingToTask_throws125() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.PROPOSALS_READY));
        when(executionMapper.selectById(OTHER_ID)).thenReturn(null);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.getDetail(TASK_ID, OTHER_ID, loginUser));
        assertEquals(ErrorCodeConstants.AI_EXECUTION_NOT_FOUND.code(), exception.getCode());
    }

    @Test
    void getLatestByNode_returnsLatestDetail() {
        AiTask latest = task(Constants.AiTaskFlowStatus.PROPOSALS_READY);
        latest.setTitle("用例优化");
        when(taskMapper.selectLatestByNode(TYPE, "doc-1", "node-1", PROJECT_ID, USER_ID)).thenReturn(latest);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));
        when(proposalMapper.selectByExecution(EXEC_ID)).thenReturn(List.of(proposal("p1", "pending")));
        when(adoptionMapper.selectByExecution(EXEC_ID)).thenReturn(List.of());

        AiTaskRespDTO resp = service.getLatestByNode(TYPE, "doc-1", "node-1", null, null, PROJECT_ID, USER_ID, loginUser);

        assertNotNull(resp);
        assertEquals(TASK_ID, resp.getTaskId());
        assertEquals("用例优化", resp.getTitle());
        assertEquals(1, resp.getProposals().size());
    }

    @Test
    void getLatestByNode_returnsNullWhenAbsent() {
        when(taskMapper.selectLatestByNode(TYPE, "doc-1", "node-1", PROJECT_ID, USER_ID)).thenReturn(null);

        assertNull(service.getLatestByNode(TYPE, "doc-1", "node-1", null, null, PROJECT_ID, USER_ID, loginUser));
    }

    @Test
    void getLatestByDocument_withoutNodeId_returnsLatestDetail() {
        AiTask latest = task(Constants.AiTaskFlowStatus.PROPOSALS_READY);
        latest.setTitle("AI覆盖雷达");
        when(taskMapper.selectLatestByNode(TYPE, "doc-1", null, PROJECT_ID, USER_ID)).thenReturn(latest);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));
        when(proposalMapper.selectByExecution(EXEC_ID)).thenReturn(List.of(proposal("p1", "pending")));
        when(adoptionMapper.selectByExecution(EXEC_ID)).thenReturn(List.of());

        AiTaskRespDTO resp = service.getLatestByNode(TYPE, "doc-1", null, null, null, PROJECT_ID, USER_ID, loginUser);

        assertNotNull(resp);
        assertEquals(TASK_ID, resp.getTaskId());
        assertEquals("AI覆盖雷达", resp.getTitle());
    }

    @Test
    void getLatestByReviewId_usesReviewLookupForReviewType() {
        AiTask latest = task(Constants.AiTaskFlowStatus.PROPOSALS_READY);
        latest.setTitle("AI 评审");
        String reviewId = UUID.randomUUID().toString();
        when(taskMapper.selectLatestByReviewId(Constants.AiTaskType.REVIEW_CASE_REVIEW, reviewId,
                PROJECT_ID, USER_ID)).thenReturn(latest);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));
        when(proposalMapper.selectByExecution(EXEC_ID)).thenReturn(List.of(proposal("p1", "pending")));
        when(adoptionMapper.selectByExecution(EXEC_ID)).thenReturn(List.of());

        AiTaskRespDTO resp = service.getLatestByNode(Constants.AiTaskType.REVIEW_CASE_REVIEW, null, null,
                reviewId, null, PROJECT_ID, USER_ID, loginUser);

        assertNotNull(resp);
        assertEquals(TASK_ID, resp.getTaskId());
        assertEquals("AI 评审", resp.getTitle());
        verify(taskMapper, never()).selectLatestByNode(any(), any(), any(), any(), any());
    }

    @Test
    void getLatestByPlanId_usesPlanLookupForPlanOrderType() {
        AiTask latest = task(Constants.AiTaskFlowStatus.PROPOSALS_READY);
        latest.setTitle("执行顺序建议");
        String planId = UUID.randomUUID().toString();
        when(taskMapper.selectLatestByPlanId(Constants.AiTaskType.PLAN_ORDER, planId,
                PROJECT_ID, USER_ID)).thenReturn(latest);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));
        when(proposalMapper.selectByExecution(EXEC_ID)).thenReturn(List.of(proposal("p1", "pending")));
        when(adoptionMapper.selectByExecution(EXEC_ID)).thenReturn(List.of());

        AiTaskRespDTO resp = service.getLatestByNode(Constants.AiTaskType.PLAN_ORDER, null, null,
                null, planId, PROJECT_ID, USER_ID, loginUser);

        assertNotNull(resp);
        assertEquals(TASK_ID, resp.getTaskId());
        assertEquals("执行顺序建议", resp.getTitle());
        assertEquals(1, resp.getProposals().size());
        verify(taskMapper, never()).selectLatestByNode(any(), any(), any(), any(), any());
    }

    @Test
    void getLatestByPlanId_returnsNullWhenAbsent() {
        String planId = UUID.randomUUID().toString();
        when(taskMapper.selectLatestByPlanId(Constants.AiTaskType.PLAN_ORDER, planId,
                PROJECT_ID, USER_ID)).thenReturn(null);

        assertNull(service.getLatestByNode(Constants.AiTaskType.PLAN_ORDER, null, null,
                null, planId, PROJECT_ID, USER_ID, loginUser));
    }

    @Test
    void getLatestByPlanId_ignoredForNonPlanOrderType() {
        String planId = UUID.randomUUID().toString();
        when(taskMapper.selectLatestByNode(TYPE, null, null, PROJECT_ID, USER_ID)).thenReturn(null);

        assertNull(service.getLatestByNode(TYPE, null, null, null, planId,
                PROJECT_ID, USER_ID, loginUser));
        verify(taskMapper, never()).selectLatestByPlanId(any(), any(), any(), any());
    }

    @Test
    void getProposal_returnsContentWithAdoptedStatus() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.PROPOSALS_READY));
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));
        AiTaskProposal proposal = proposal("p1", "pending");
        when(proposalMapper.selectByExecutionAndKey(EXEC_ID, "p1")).thenReturn(proposal);
        when(adoptionMapper.selectByExecutionAndKey(EXEC_ID, "p1")).thenReturn(adoption("p1", "adopted_edited"));

        AiTaskProposalRespDTO resp = service.getProposal(TASK_ID, "p1", loginUser);

        assertEquals("adopted_edited", resp.getConfirmStatus());
        assertEquals("T", resp.getTitle());
        assertNotNull(resp.getContent());
    }

    @Test
    void getProposal_missing_throws112() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.PROPOSALS_READY));
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));
        when(proposalMapper.selectByExecutionAndKey(EXEC_ID, "nope")).thenReturn(null);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.getProposal(TASK_ID, "nope", loginUser));
        assertEquals(ErrorCodeConstants.AI_PROPOSAL_NOT_FOUND.code(), exception.getCode());
    }

    @Test
    void getProposal_specifyingOldExecution_readsOldContent() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.PROPOSALS_READY));
        when(executionMapper.selectById(PREV_EXEC_ID)).thenReturn(execution(PREV_EXEC_ID, 1));
        AiTaskProposal oldProposal = proposal("p1", "pending");
        oldProposal.setExecutionId(PREV_EXEC_ID);
        when(proposalMapper.selectByExecutionAndKey(PREV_EXEC_ID, "p1")).thenReturn(oldProposal);
        when(adoptionMapper.selectByExecutionAndKey(PREV_EXEC_ID, "p1")).thenReturn(null);

        AiTaskProposalRespDTO resp = service.getProposal(TASK_ID, "p1", PREV_EXEC_ID, loginUser);

        assertNotNull(resp.getContent());
        assertEquals("pending", resp.getConfirmStatus());
        verify(proposalMapper, never()).selectByExecutionAndKey(eq(EXEC_ID), anyString());
    }

    // ---------- 3.6.4 轨迹、终止与再次执行 ----------

    @Test
    void events_cursorPaging_returnsNextSeq() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.RUNNING));
        when(executionMapper.selectById(EXEC_ID)).thenReturn(execution("running"));
        AiTaskTraceEvent first = traceEvent(1);
        AiTaskTraceEvent second = traceEvent(2);
        when(traceEventMapper.selectAfterSeq(EXEC_ID, 0, 200)).thenReturn(List.of(first, second));

        AiTaskEventsRespDTO resp = service.getEvents(TASK_ID, EXEC_ID, 0, null, loginUser);

        assertEquals(2, resp.getItems().size());
        assertEquals(2, resp.getNextSeq());
    }

    @Test
    void events_executionOfAnotherTask_throws125() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.RUNNING));
        when(executionMapper.selectById(EXEC_ID)).thenReturn(null);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.getEvents(TASK_ID, EXEC_ID, null, null, loginUser));
        assertEquals(ErrorCodeConstants.AI_EXECUTION_NOT_FOUND.code(), exception.getCode());
    }

    @Test
    void abort_runningExecution_abortsExecutionAndTask() {
        when(taskMapper.selectById(TASK_ID))
                .thenReturn(task(Constants.AiTaskFlowStatus.RUNNING),
                        task(Constants.AiTaskFlowStatus.ABORTED));
        AiTaskExecution running = execution("running");
        when(executionMapper.selectById(EXEC_ID)).thenReturn(running);
        when(executionLifecycle.terminate(TASK_ID, EXEC_ID,
                ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code(), "用户中止")).thenReturn(true);

        AiTaskRespDTO resp = service.abort(TASK_ID, EXEC_ID, loginUser);

        verify(executionLifecycle).terminate(TASK_ID, EXEC_ID,
                ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code(), "用户中止");
        assertEquals(Constants.AiTaskFlowStatus.ABORTED, resp.getStatus());
    }

    @Test
    void abort_alreadyFinished_throws127() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.RUNNING));
        when(executionMapper.selectById(EXEC_ID)).thenReturn(execution("succeeded"));
        when(executionLifecycle.terminate(TASK_ID, EXEC_ID,
                ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code(), "用户中止")).thenReturn(false);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.abort(TASK_ID, EXEC_ID, loginUser));
        assertEquals(ErrorCodeConstants.AI_EXECUTION_FINISHED.code(), exception.getCode());
        verify(executionLifecycle).terminate(TASK_ID, EXEC_ID,
                ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code(), "用户中止");
    }

    @Test
    void reExecute_wrongStatus_throws111() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.RUNNING));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.reExecute(TASK_ID, new AiTaskExecutionCreateReqDTO(), loginUser));
        assertEquals(ErrorCodeConstants.AI_TASK_STATE_INVALID.code(), exception.getCode());
        verify(executionMapper, never()).insert(any(AiTaskExecution.class));
    }

    /** 轻量能力提案就绪态由业务入口新建任务，再次执行端点必须拒绝，避免覆盖原提案与采纳记录（总册 3.6.4） */
    private void assertLightweightProposalsReadyRejected(String type) {
        AiTask ready = task(Constants.AiTaskFlowStatus.PROPOSALS_READY);
        ready.setType(type);
        when(taskMapper.selectById(TASK_ID)).thenReturn(ready);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.reExecute(TASK_ID, null, loginUser));
        assertEquals(ErrorCodeConstants.AI_TASK_STATE_INVALID.code(), exception.getCode());
        verify(executionMapper, never()).insert(any(AiTaskExecution.class));
        verify(executionDispatcher, never()).dispatch(any());
    }

    @Test
    void reExecute_caseOptimizeProposalsReady_throws111() {
        assertLightweightProposalsReadyRejected(Constants.AiTaskType.CASE_OPTIMIZE);
    }

    @Test
    void reExecute_mindmapCaseGenerationProposalsReady_throws111() {
        assertLightweightProposalsReadyRejected(Constants.AiTaskType.MINDMAP_CASE_GENERATION);
    }

    @Test
    void reExecute_reviewCaseReviewProposalsReady_throws111() {
        assertLightweightProposalsReadyRejected(Constants.AiTaskType.REVIEW_CASE_REVIEW);
    }

    @Test
    void reExecute_lightweightAborted_createsNextExecutionOnSameTask() {
        AiTask aborted = task(Constants.AiTaskFlowStatus.ABORTED);
        aborted.setType(Constants.AiTaskType.CASE_OPTIMIZE);
        when(adapterRegistry.get(Constants.AiTaskType.CASE_OPTIMIZE)).thenReturn(adapter);
        when(taskMapper.selectById(TASK_ID)).thenReturn(aborted);
        when(executionMapper.countActiveByTaskId(TASK_ID)).thenReturn(0L);
        AiTaskExecution previous = execution("succeeded");
        previous.setId(PREV_EXEC_ID);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(previous);
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(aborted);
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(previous);
        when(settingsReader.resolveModel(null, null)).thenReturn(model(NEW_MODEL_ID));
        when(taskMapper.markRerun(TASK_ID)).thenReturn(true);
        when(executionMapper.selectMaxSeqByTaskId(TASK_ID)).thenReturn(1);

        AiTaskRespDTO resp = service.reExecute(TASK_ID, null, loginUser);

        ArgumentCaptor<AiTaskExecution> captor = ArgumentCaptor.forClass(AiTaskExecution.class);
        verify(executionMapper).insert(captor.capture());
        assertEquals(PREV_EXEC_ID, captor.getValue().getRetryOfExecutionId());
        assertNotNull(resp.getExecutionId());
        verify(executionDispatcher).dispatch(any(TaskExecutionDispatcher.DispatchContext.class));
    }

    @Test
    void reExecute_proposalsReady_createsNextExecution() {
        AiTask ready = task(Constants.AiTaskFlowStatus.PROPOSALS_READY);
        AiTask running = task(Constants.AiTaskFlowStatus.RUNNING);
        when(taskMapper.selectById(TASK_ID)).thenReturn(ready, running);
        when(executionMapper.countActiveByTaskId(TASK_ID)).thenReturn(0L);
        AiTaskExecution previous = execution("succeeded");
        previous.setId(PREV_EXEC_ID);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(previous);
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(ready);
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(previous);
        when(settingsReader.resolveModel(null, null)).thenReturn(model(NEW_MODEL_ID));
        when(taskMapper.markRerun(TASK_ID)).thenReturn(true);
        when(executionMapper.selectMaxSeqByTaskId(TASK_ID)).thenReturn(1);

        AiTaskExecutionCreateReqDTO req = new AiTaskExecutionCreateReqDTO();
        req.setFeedback("粒度细化到场景级");
        AiTaskRespDTO resp = service.reExecute(TASK_ID, req, loginUser);

        ArgumentCaptor<AiTaskExecution> captor = ArgumentCaptor.forClass(AiTaskExecution.class);
        verify(executionMapper).insert(captor.capture());
        AiTaskExecution created = captor.getValue();
        assertEquals(2, created.getSeq());
        assertEquals(PREV_EXEC_ID, created.getRetryOfExecutionId());
        assertEquals(NEW_MODEL_ID, created.getModelId());
        assertEquals(BUDGET, created.getBudget());
        assertNotNull(resp.getExecutionId());
        verify(taskMapper).markRerun(TASK_ID);
        verify(executionDispatcher).dispatch(any(TaskExecutionDispatcher.DispatchContext.class));
        verify(settingsReader).resolveModel(null, null);
        verify(settingsReader, never()).resolveModel(eq(MODEL_ID), any());
    }

    @Test
    void reExecute_executionInsertFails_rollsBackRerunAndDoesNotStart() {
        AiTask ready = task(Constants.AiTaskFlowStatus.PROPOSALS_READY);
        AiTaskExecution previous = execution("succeeded");
        previous.setId(PREV_EXEC_ID);
        when(taskMapper.selectById(TASK_ID)).thenReturn(ready);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(previous);
        when(settingsReader.resolveModel(null, null)).thenReturn(model(NEW_MODEL_ID));
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(ready);
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(previous);
        when(executionMapper.countActiveByTaskId(TASK_ID)).thenReturn(0L);
        when(taskMapper.markRerun(TASK_ID)).thenReturn(true);
        when(executionMapper.insert(any(AiTaskExecution.class)))
                .thenThrow(new IllegalStateException("insert failed"));

        assertThrows(IllegalStateException.class,
                () -> service.reExecute(TASK_ID, null, loginUser));

        verify(transactionManager).rollback(any());
        verify(executionDispatcher, never()).dispatch(any());
    }

    /** 再次执行仍按必需能力选型：vision 能力传入解析入口，不沿用上次执行的模型 */
    @Test
    void reExecute_capabilityVision_resolvesAgainstLatestDefault() {
        AiTask ready = task(Constants.AiTaskFlowStatus.PROPOSALS_READY);
        AiTaskExecution previous = execution("succeeded");
        previous.setId(PREV_EXEC_ID);
        when(taskMapper.selectById(TASK_ID)).thenReturn(ready);
        when(adapter.requiredCapability(any(), any())).thenReturn(AiSettingsReader.CAPABILITY_VISION);
        when(executionMapper.countActiveByTaskId(TASK_ID)).thenReturn(0L);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(previous);
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(ready);
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(previous);
        when(settingsReader.resolveModel(null, AiSettingsReader.CAPABILITY_VISION))
                .thenReturn(model(NEW_MODEL_ID));
        when(taskMapper.markRerun(TASK_ID)).thenReturn(true);
        when(executionMapper.selectMaxSeqByTaskId(TASK_ID)).thenReturn(1);

        service.reExecute(TASK_ID, null, loginUser);

        verify(settingsReader).resolveModel(null, AiSettingsReader.CAPABILITY_VISION);
        verify(settingsReader, never()).resolveModel(eq(MODEL_ID), any());
        ArgumentCaptor<AiTaskExecution> captor = ArgumentCaptor.forClass(AiTaskExecution.class);
        verify(executionMapper).insert(captor.capture());
        assertEquals(NEW_MODEL_ID, captor.getValue().getModelId());
    }

    @Test
    void reExecute_activeExecutionExists_throws111() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.ABORTED));
        when(executionMapper.countActiveByTaskId(TASK_ID)).thenReturn(1L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.reExecute(TASK_ID, null, loginUser));
        assertEquals(ErrorCodeConstants.AI_TASK_STATE_INVALID.code(), exception.getCode());
    }

    /** 禁止助手消息走通用「再次执行」重跑（分册 04 §4.1）：重新发送生成新消息与新任务 */
    @Test
    void reExecute_assistantMessage_rejectsWithUnsupportedType() {
        AiTask aborted = task(Constants.AiTaskFlowStatus.ABORTED);
        aborted.setType(Constants.AiTaskType.ASSISTANT_PARSE);
        aborted.setInput(Map.of("messageId", UUID.randomUUID().toString()));
        when(taskMapper.selectById(TASK_ID)).thenReturn(aborted);
        when(adapterRegistry.get(Constants.AiTaskType.ASSISTANT_PARSE)).thenReturn(adapter);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.reExecute(TASK_ID, null, loginUser));

        assertEquals(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED.code(), exception.getCode());
        verify(executionMapper, never()).insert(any(AiTaskExecution.class));
        verify(executionDispatcher, never()).dispatch(any());
    }

    /** vector_reindex 再次执行同样豁免 chat 模型选型（总册 4.2） */
    @Test
    void reExecute_vectorReindex_skipsModelResolution() {
        AiTask ready = task(Constants.AiTaskFlowStatus.PROPOSALS_READY);
        ready.setType(Constants.AiTaskType.VECTOR_REINDEX);
        AiTaskExecution previous = execution("succeeded");
        previous.setId(PREV_EXEC_ID);
        when(taskMapper.selectById(TASK_ID)).thenReturn(ready);
        when(adapterRegistry.get(Constants.AiTaskType.VECTOR_REINDEX)).thenReturn(adapter);
        when(executionMapper.countActiveByTaskId(TASK_ID)).thenReturn(0L);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(previous);
        when(taskMapper.selectByIdForUpdate(TASK_ID)).thenReturn(ready);
        when(executionMapper.selectLatestByTaskIdForUpdate(TASK_ID)).thenReturn(previous);
        when(taskMapper.markRerun(TASK_ID)).thenReturn(true);
        when(executionMapper.selectMaxSeqByTaskId(TASK_ID)).thenReturn(1);

        AiTaskRespDTO resp = service.reExecute(TASK_ID, null, loginUser);

        verify(settingsReader, never()).resolveModel(any(), any());
        ArgumentCaptor<AiTaskExecution> captor = ArgumentCaptor.forClass(AiTaskExecution.class);
        verify(executionMapper).insert(captor.capture());
        assertNull(captor.getValue().getModelId());
        assertNotNull(resp.getExecutionId());
        verify(executionDispatcher).dispatch(any(TaskExecutionDispatcher.DispatchContext.class));
    }

    // ---------- 3.6.5 提案确认（逐项事务） ----------

    private AiTaskConfirmReqDTO confirmReq(String key, String action) {
        AiTaskConfirmReqDTO req = new AiTaskConfirmReqDTO();
        AiTaskConfirmReqDTO.ConfirmItemReqDTO item = new AiTaskConfirmReqDTO.ConfirmItemReqDTO();
        item.setKey(key);
        item.setAction(action);
        req.setItems(List.of(item));
        return req;
    }

    private void stubProposalsReadyWith(AiTaskProposal proposal) {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.PROPOSALS_READY));
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));
        when(proposalMapper.selectByExecution(EXEC_ID))
                .thenReturn(proposal == null ? List.of() : List.of(proposal));
    }

    @Test
    void confirm_taskNotProposalsReady_throws111() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.RUNNING));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.confirm(TASK_ID, confirmReq("p1", "adopted"), loginUser));
        assertEquals(ErrorCodeConstants.AI_TASK_STATE_INVALID.code(), exception.getCode());
    }

    @Test
    void confirm_adopted_insertsAdoptionRecord() {
        stubProposalsReadyWith(proposal("p1", "pending"));
        when(adoptionMapper.selectByExecutionAndKey(EXEC_ID, "p1")).thenReturn(null);
        ProposalAdopter adopter = mock(ProposalAdopter.class);
        when(adopterRegistry.get(TYPE)).thenReturn(adopter);
        UUID createdId = UUID.randomUUID();
        when(adopter.adopt(any())).thenReturn(new AdoptOutcome(createdId, Map.of("id", createdId)));

        AiTaskConfirmRespDTO resp = service.confirm(TASK_ID, confirmReq("p1", "adopted"), loginUser);

        assertTrue(resp.getResults().get(0).getSuccess());
        assertEquals(createdId, resp.getResults().get(0).getCreatedId());
        ArgumentCaptor<AiTaskAdoption> captor = ArgumentCaptor.forClass(AiTaskAdoption.class);
        verify(adoptionMapper).insert(captor.capture());
        AiTaskAdoption record = captor.getValue();
        assertEquals(TASK_ID, record.getTaskId());
        assertEquals(EXEC_ID, record.getExecutionId());
        assertEquals("p1", record.getProposalKey());
        assertEquals("adopted", record.getAction());
        assertEquals(PROJECT_ID, record.getProjectId());
        assertEquals(USER_ID, record.getOperatorId());
    }

    @Test
    void confirm_proposalMissing_failsItemWith112() {
        stubProposalsReadyWith(null);

        AiTaskConfirmRespDTO resp = service.confirm(TASK_ID, confirmReq("ghost", "adopted"), loginUser);

        assertTrue(!resp.getResults().get(0).getSuccess());
        assertEquals(ErrorCodeConstants.AI_PROPOSAL_NOT_FOUND.code(), resp.getResults().get(0).getErrorCode());
        verify(adoptionMapper, never()).insert(any(AiTaskAdoption.class));
    }

    @Test
    void confirm_duplicateAdoption_failsItemWith113() {
        stubProposalsReadyWith(proposal("p1", "pending"));
        when(adoptionMapper.selectByExecutionAndKey(EXEC_ID, "p1")).thenReturn(null);
        ProposalAdopter adopter = mock(ProposalAdopter.class);
        when(adopterRegistry.get(TYPE)).thenReturn(adopter);
        org.mockito.Mockito.doThrow(new DuplicateKeyException("uk")).when(adoptionMapper)
                .insert(any(AiTaskAdoption.class));

        AiTaskConfirmRespDTO resp = service.confirm(TASK_ID, confirmReq("p1", "adopted"), loginUser);

        assertTrue(!resp.getResults().get(0).getSuccess());
        assertEquals(ErrorCodeConstants.AI_PROPOSAL_ALREADY_CONFIRMED.code(),
                resp.getResults().get(0).getErrorCode());
    }

    @Test
    void confirm_adopterThrows_failsItemWithItsCode() {
        stubProposalsReadyWith(proposal("p1", "adopted"));
        when(adoptionMapper.selectByExecutionAndKey(EXEC_ID, "p1")).thenReturn(null);
        ProposalAdopter adopter = mock(ProposalAdopter.class);
        when(adopterRegistry.get(TYPE)).thenReturn(adopter);
        when(adopter.adopt(any()))
                .thenThrow(ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED));

        AiTaskConfirmRespDTO resp = service.confirm(TASK_ID, confirmReq("p1", "adopted"), loginUser);

        assertTrue(!resp.getResults().get(0).getSuccess());
        assertEquals(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED.code(), resp.getResults().get(0).getErrorCode());
    }

    @Test
    void confirm_allDisposed_marksTaskClosed() {
        stubProposalsReadyWith(proposal("p1", "pending"));
        when(adoptionMapper.selectByExecutionAndKey(EXEC_ID, "p1")).thenReturn(null);
        ProposalAdopter adopter = mock(ProposalAdopter.class);
        when(adopterRegistry.get(TYPE)).thenReturn(adopter);
        when(adopter.adopt(any())).thenReturn(null);
        when(adoptionMapper.countByExecution(EXEC_ID)).thenReturn(1L);
        when(taskMapper.markFlowStatus(TASK_ID, Constants.AiTaskFlowStatus.CLOSED)).thenReturn(true);

        AiTaskConfirmRespDTO resp = service.confirm(TASK_ID, confirmReq("p1", "rejected"), loginUser);

        assertTrue(resp.getResults().get(0).getSuccess());
        verify(taskMapper).markFlowStatus(TASK_ID, Constants.AiTaskFlowStatus.CLOSED);
    }

    @Test
    void confirm_oldExecution_adoptionBelongsToOldExecutionAndDoesNotCloseTask() {
        AiTaskExecution latest = execution("succeeded");
        AiTaskExecution older = execution(PREV_EXEC_ID, 1);
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.PROPOSALS_READY));
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(latest);
        when(executionMapper.selectById(PREV_EXEC_ID)).thenReturn(older);
        AiTaskProposal oldProposal = proposal("p1", "pending");
        oldProposal.setExecutionId(PREV_EXEC_ID);
        when(proposalMapper.selectByExecution(PREV_EXEC_ID)).thenReturn(List.of(oldProposal));
        when(adoptionMapper.selectByExecutionAndKey(PREV_EXEC_ID, "p1")).thenReturn(null);
        ProposalAdopter adopter = mock(ProposalAdopter.class);
        when(adopterRegistry.get(TYPE)).thenReturn(adopter);
        when(adopter.adopt(any())).thenReturn(null);
        AiTaskConfirmReqDTO req = confirmReq("p1", "rejected");
        req.setExecutionId(PREV_EXEC_ID);

        AiTaskConfirmRespDTO resp = service.confirm(TASK_ID, req, loginUser);

        assertTrue(resp.getResults().get(0).getSuccess());
        ArgumentCaptor<AiTaskAdoption> captor = ArgumentCaptor.forClass(AiTaskAdoption.class);
        verify(adoptionMapper).insert(captor.capture());
        assertEquals(PREV_EXEC_ID, captor.getValue().getExecutionId());
        verify(taskMapper, never()).markFlowStatus(eq(TASK_ID), anyString());
    }

    @Test
    void confirm_executionNotBelongingToTask_throws125() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.PROPOSALS_READY));
        when(executionMapper.selectById(OTHER_ID)).thenReturn(null);
        AiTaskConfirmReqDTO req = confirmReq("p1", "adopted");
        req.setExecutionId(OTHER_ID);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.confirm(TASK_ID, req, loginUser));
        assertEquals(ErrorCodeConstants.AI_EXECUTION_NOT_FOUND.code(), exception.getCode());
    }

    @Test
    void confirm_invalidAction_failsItemWith115() {
        stubProposalsReadyWith(proposal("p1", "pending"));

        AiTaskConfirmRespDTO resp = service.confirm(TASK_ID, confirmReq("p1", "destroy"), loginUser);

        assertTrue(!resp.getResults().get(0).getSuccess());
        assertEquals(ErrorCodeConstants.AI_TASK_INPUT_INVALID.code(), resp.getResults().get(0).getErrorCode());
    }

    // ---------- 跨层查询入口 ----------

    @Test
    void isTaskRunning_runningTrue_othersFalse() {
        when(taskMapper.selectById(TASK_ID))
                .thenReturn(task(Constants.AiTaskFlowStatus.RUNNING))
                .thenReturn(task(Constants.AiTaskFlowStatus.CLOSED));

        assertTrue(service.isTaskRunning(TASK_ID));
        assertTrue(!service.isTaskRunning(TASK_ID));
        assertTrue(!service.isTaskRunning(null));
    }

    @Test
    void listSplitSummaries_returnsTaskStatusAndLatestExecutionCounts() {
        when(taskMapper.selectBatchIds(List.of(TASK_ID))).thenReturn(List.of(task(Constants.AiTaskFlowStatus.CLOSED)));
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(execution("succeeded"));
        when(proposalMapper.countByExecution(EXEC_ID)).thenReturn(3L);
        when(adoptionMapper.countAdoptedByExecution(EXEC_ID)).thenReturn(1L);

        List<AiTaskSplitSummaryRespDTO> summaries = service.listSplitSummaries(List.of(TASK_ID));

        assertEquals(1, summaries.size());
        assertEquals(Constants.AiTaskFlowStatus.CLOSED, summaries.get(0).getStatus());
        assertEquals(USER_ID, summaries.get(0).getSubmittedBy());
        assertEquals(EXEC_ID, summaries.get(0).getLatestExecution().getExecutionId());
        assertEquals(3, summaries.get(0).getProposalCount());
        assertEquals(1, summaries.get(0).getAdoptedCount());
        assertTrue(service.listSplitSummaries(List.of()).isEmpty());
    }

    // ---------- 3.10.1 判定复核 ----------

    @Test
    void getVerdictReviews_nonUiTask_returnsEmpty() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(task(Constants.AiTaskFlowStatus.CLOSED));

        AiVerdictReviewListRespDTO resp = service.getVerdictReviews(TASK_ID, null, loginUser);

        assertEquals(0L, resp.getTotal());
        assertEquals(0L, resp.getRequiredCount());
        assertEquals(0L, resp.getReviewedCount());
        assertTrue(resp.getList().isEmpty());
        verifyNoInteractions(verdictReviewMapper);
    }

    @Test
    void getVerdictReviews_uiTask_lazyRegistersAndResolvesTitle() {
        AiTask uiTask = task(Constants.AiTaskFlowStatus.CLOSED);
        uiTask.setType(Constants.AiTaskType.UI_EXECUTION);
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask);
        AiTaskExecution latest = execution(Constants.AiTaskExecutionStatus.SUCCEEDED);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(latest);
        when(executionMapper.selectById(EXEC_ID)).thenReturn(latest);
        UiVerdictReview review = review(EXEC_ID);
        when(verdictReviewMapper.selectByExecution(PROJECT_ID, TASK_ID, EXEC_ID))
                .thenReturn(List.of(), List.of(review));
        TestPlanNodeSnapshot node = new TestPlanNodeSnapshot();
        node.setId(review.getSnapshotNodeId());
        node.setTitle("用户登录");
        when(planNodeSnapshotMapper.selectBatchIds(any())).thenReturn(List.of(node));

        AiVerdictReviewListRespDTO resp = service.getVerdictReviews(TASK_ID, null, loginUser);

        verify(verdictReviewService).registerForExecution(PROJECT_ID, TASK_ID, EXEC_ID);
        assertEquals(1L, resp.getTotal());
        assertEquals(1L, resp.getRequiredCount());
        assertEquals(0L, resp.getReviewedCount());
        assertEquals("用户登录", resp.getList().get(0).getCaseTitle());
        assertEquals("pass", resp.getList().get(0).getAiResult());
    }

    @Test
    void submitVerdictReview_consistent_updatesPendingReview() {
        AiTask uiTask = task(Constants.AiTaskFlowStatus.CLOSED);
        uiTask.setType(Constants.AiTaskType.UI_EXECUTION);
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask);
        AiTaskExecution latest = execution(Constants.AiTaskExecutionStatus.SUCCEEDED);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(latest);
        UiVerdictReview review = review(EXEC_ID);
        UUID recordId = review.getRecordId();
        when(verdictReviewMapper.selectByTaskExecutionAndRecord(TASK_ID, EXEC_ID, recordId)).thenReturn(review);
        when(verdictReviewMapper.submitReview(any(), any(), any(), any(), any())).thenReturn(1);
        TestPlanNodeSnapshot node = new TestPlanNodeSnapshot();
        node.setId(review.getSnapshotNodeId());
        node.setTitle("用户登录");
        when(planNodeSnapshotMapper.selectBatchIds(any())).thenReturn(List.of(node));

        AiVerdictReviewSubmitReqDTO req = new AiVerdictReviewSubmitReqDTO();
        req.setResult(Constants.VerdictReviewResult.CONSISTENT);
        AiVerdictReviewRespDTO resp = service.submitVerdictReview(TASK_ID, recordId, req, loginUser);

        assertEquals(Constants.VerdictReviewResult.CONSISTENT, resp.getReviewResult());
        assertEquals(USER_ID, resp.getReviewerId());
        assertNotNull(resp.getReviewedAt());
    }

    @Test
    void submitVerdictReview_inconsistentWithoutNote_throws1053() {
        AiTask uiTask = task(Constants.AiTaskFlowStatus.CLOSED);
        uiTask.setType(Constants.AiTaskType.UI_EXECUTION);
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask);
        AiTaskExecution latest = execution(Constants.AiTaskExecutionStatus.SUCCEEDED);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(latest);
        UiVerdictReview review = review(EXEC_ID);
        UUID recordId = review.getRecordId();
        when(verdictReviewMapper.selectByTaskExecutionAndRecord(TASK_ID, EXEC_ID, recordId)).thenReturn(review);

        AiVerdictReviewSubmitReqDTO req = new AiVerdictReviewSubmitReqDTO();
        req.setResult(Constants.VerdictReviewResult.INCONSISTENT);
        req.setNote("  ");

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.submitVerdictReview(TASK_ID, recordId, req, loginUser));
        assertEquals(ErrorCodeConstants.UI_VERDICT_REVIEW_INVALID.code(), exception.getCode());
        verify(verdictReviewMapper, never()).submitReview(any(), any(), any(), any(), any());
    }

    @Test
    void submitVerdictReview_alreadyReviewed_throws1053() {
        AiTask uiTask = task(Constants.AiTaskFlowStatus.CLOSED);
        uiTask.setType(Constants.AiTaskType.UI_EXECUTION);
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask);
        AiTaskExecution latest = execution(Constants.AiTaskExecutionStatus.SUCCEEDED);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(latest);
        UiVerdictReview review = review(EXEC_ID);
        review.setReviewResult(Constants.VerdictReviewResult.CONSISTENT);
        UUID recordId = review.getRecordId();
        when(verdictReviewMapper.selectByTaskExecutionAndRecord(TASK_ID, EXEC_ID, recordId)).thenReturn(review);

        AiVerdictReviewSubmitReqDTO req = new AiVerdictReviewSubmitReqDTO();
        req.setResult(Constants.VerdictReviewResult.INCONSISTENT);
        req.setNote("AI 误判");

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.submitVerdictReview(TASK_ID, recordId, req, loginUser));
        assertEquals(ErrorCodeConstants.UI_VERDICT_REVIEW_INVALID.code(), exception.getCode());
    }

    @Test
    void submitVerdictReview_recordNotRegistered_throws1053() {
        AiTask uiTask = task(Constants.AiTaskFlowStatus.CLOSED);
        uiTask.setType(Constants.AiTaskType.UI_EXECUTION);
        when(taskMapper.selectById(TASK_ID)).thenReturn(uiTask);
        AiTaskExecution latest = execution(Constants.AiTaskExecutionStatus.SUCCEEDED);
        when(executionMapper.selectLatestByTaskId(TASK_ID)).thenReturn(latest);
        UUID recordId = UUID.randomUUID();
        when(verdictReviewMapper.selectByTaskExecutionAndRecord(TASK_ID, EXEC_ID, recordId)).thenReturn(null);

        AiVerdictReviewSubmitReqDTO req = new AiVerdictReviewSubmitReqDTO();
        req.setResult(Constants.VerdictReviewResult.CONSISTENT);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.submitVerdictReview(TASK_ID, recordId, req, loginUser));
        assertEquals(ErrorCodeConstants.UI_VERDICT_REVIEW_INVALID.code(), exception.getCode());
    }

    private static UiVerdictReview review(UUID executionId) {
        UiVerdictReview review = new UiVerdictReview();
        review.setId(UUID.randomUUID());
        review.setProjectId(PROJECT_ID);
        review.setTaskId(TASK_ID);
        review.setExecutionId(executionId);
        review.setRecordId(UUID.randomUUID());
        review.setSnapshotNodeId(UUID.randomUUID());
        review.setCaseSort(1);
        review.setAiResult("pass");
        review.setAiNote("[AI判定] 通过");
        return review;
    }

    // ---------- 夹具 ----------
    private static AiTaskExecution execution(UUID id, int seq) {
        AiTaskExecution execution = execution("succeeded");
        execution.setId(id);
        execution.setSeq(seq);
        return execution;
    }

    private static AiModelConfig model() {
        return model(MODEL_ID);
    }

    private static AiModelConfig model(UUID id) {
        AiModelConfig model = new AiModelConfig();
        model.setId(id);
        model.setEnabled(true);
        model.setModelName("gpt-x");
        model.setBaseUrl("http://localhost:11434/v1");
        return model;
    }

    private static AiTaskSubmitReqDTO submitReq(Integer waitSeconds) {
        AiTaskSubmitReqDTO req = new AiTaskSubmitReqDTO();
        req.setType(TYPE);
        req.setInput(Map.of("fileId", "f-1"));
        req.setWaitSeconds(waitSeconds);
        return req;
    }

    private static AiTask task(String status) {
        AiTask task = new AiTask();
        task.setId(TASK_ID);
        task.setType(TYPE);
        task.setStatus(status);
        task.setProjectId(PROJECT_ID);
        task.setWorkspaceId(WORKSPACE_ID);
        task.setSubmittedBy(USER_ID);
        task.setInput(Map.of("fileId", "f-1"));
        task.setTokensIn(10);
        task.setTokensOut(20);
        task.setCreatedAt(LocalDateTime.now());
        return task;
    }

    private static AiTaskExecution execution(String status) {
        AiTaskExecution execution = new AiTaskExecution();
        execution.setId(EXEC_ID);
        execution.setTaskId(TASK_ID);
        execution.setSeq(1);
        execution.setStatus(status);
        execution.setModelId(MODEL_ID);
        execution.setBudget(BUDGET);
        execution.setSteps(3);
        execution.setTokensIn(10);
        execution.setTokensOut(20);
        execution.setCost(new BigDecimal("0.21"));
        execution.setCreatedAt(LocalDateTime.now().minusMinutes(2));
        return execution;
    }

    private static AiTaskProposal proposal(String key, String confirmStatus) {
        AiTaskProposal proposal = new AiTaskProposal();
        proposal.setTaskId(TASK_ID);
        proposal.setExecutionId(EXEC_ID);
        proposal.setProposalKey(key);
        proposal.setKind("case_optimize_suggestion");
        proposal.setTitle("T");
        proposal.setContent(Map.of("cells", List.of()));
        proposal.setConfirmStatus(confirmStatus);
        return proposal;
    }

    private static AiTaskAdoption adoption(String key, String action) {
        AiTaskAdoption adoption = new AiTaskAdoption();
        adoption.setTaskId(TASK_ID);
        adoption.setExecutionId(EXEC_ID);
        adoption.setProposalKey(key);
        adoption.setAction(action);
        return adoption;
    }

    private static AiTaskTraceEvent traceEvent(int seq) {
        AiTaskTraceEvent event = new AiTaskTraceEvent();
        event.setExecutionId(EXEC_ID);
        event.setSeq(seq);
        event.setEventType(Constants.AiTraceEventType.TOOL_CALL);
        event.setSummary("调用工具");
        event.setCreatedAt(LocalDateTime.now());
        return event;
    }
}
