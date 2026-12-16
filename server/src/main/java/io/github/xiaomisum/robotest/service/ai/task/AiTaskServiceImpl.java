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
import io.github.xiaomisum.robotest.model.dto.response.ai.AiActionLogRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskConfirmRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskConfirmRespDTO.ItemResult;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskCountRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskEventsRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskExecutionRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskProposalRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskProposalSummaryRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskSplitSummaryRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTaskTraceEventRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiTerminateReasonRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiVerdictReviewListRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.AiVerdictReviewRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.file.FileAccessUrlRespDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskAdoption;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskProposal;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskTraceEvent;
import io.github.xiaomisum.robotest.model.entity.ai.UiActionLog;
import io.github.xiaomisum.robotest.model.entity.ai.UiVerdictReview;
import io.github.xiaomisum.robotest.model.entity.file.FileResource;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskAdoptionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskExecutionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskProposalMapper;
import io.github.xiaomisum.robotest.repository.ai.AiTaskTraceEventMapper;
import io.github.xiaomisum.robotest.repository.ai.UiActionLogMapper;
import io.github.xiaomisum.robotest.repository.ai.UiVerdictReviewMapper;
import io.github.xiaomisum.robotest.repository.file.FileResourceMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanNodeSnapshotMapper;
import io.github.xiaomisum.robotest.service.ai.config.AiSettingsReader;
import io.github.xiaomisum.robotest.service.ai.task.core.BudgetGuard;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.ai.task.core.TaskExecutionDispatcher;
import io.github.xiaomisum.robotest.service.ai.task.core.TraceRecorder;
import io.github.xiaomisum.robotest.service.ai.task.type.TaskTypeAdapter;
import io.github.xiaomisum.robotest.service.ai.task.type.TaskTypeAdapterRegistry;
import io.github.xiaomisum.robotest.service.ai.ui.PlanSnapshotLock;
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionAvailability;
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionSessionStarter;
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionSupport;
import io.github.xiaomisum.robotest.service.ai.ui.UiVerdictReviewService;
import io.github.xiaomisum.robotest.service.domain.file.S3StorageService;
import io.github.xiaomisum.robotest.service.domain.plan.TestPlanService;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerBatchSessions;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import xyz.migoo.framework.common.exception.ErrorCode;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;
import xyz.migoo.framework.common.pojo.PageParam;
import xyz.migoo.framework.common.pojo.PageResult;
import xyz.migoo.framework.security.core.annotation.AuditLog;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 统一任务资源实现（总册 3.6，任务 · 执行 · 提案三资源）。
 *
 * <p>校验顺序遵循 3.6.2：总开关 → 类型（114）→ 输入（115）→ 预算（126）→ 可用模型（118 / 124）；
 * 仅保留任务归属可见性。上下文（projectId / workspaceId）仅取自请求头解析后的 LoginUser（C4），
 * 不进 URL 与请求体。</p>
 */
@Service
public class AiTaskServiceImpl implements AiTaskService {

    private static final Logger log = LoggerFactory.getLogger(AiTaskServiceImpl.class);

    private static final int WAIT_SECONDS_MAX = 10;
    private static final long POLL_INTERVAL_MILLIS = 200;
    private static final int EVENTS_PAGE_DEFAULT = 200;
    private static final int EVENTS_PAGE_MAX = 500;
    private static final int ACTION_LOGS_PAGE_DEFAULT = 100;
    private static final int ACTION_LOGS_PAGE_MAX = 500;
    /** 仅失败动作与判定行展开完整观察；其余行只留摘要，避免批量拉取放大响应体（3.10） */
    private static final Set<String> OBSERVATION_KINDS = Set.of("action_failed", "verdict");
    private static final String ABORT_MSG = "用户中止";

    /** 逐项回执兜底：采纳落库的意外异常按请求级「失败仅该项回滚」语义回执，框架全局码 0–999 豁免（C3） */
    private static final ErrorCode ITEM_FAILED = ErrorCode.of(500, "采纳落库失败");

    private static final Set<String> CONFIRM_ACTIONS = Set.of(
            Constants.AiProposalAction.ADOPTED,
            Constants.AiProposalAction.ADOPTED_EDITED,
            Constants.AiProposalAction.REJECTED);

    /** 轻量能力提案就绪态不沿用原任务重跑，改由业务入口按原输入新建任务，避免覆盖原提案与采纳记录（总册 3.6.4） */
    private static final Set<String> LIGHTWEIGHT_RERUN_TYPES = Set.of(
            Constants.AiTaskType.CASE_OPTIMIZE,
            Constants.AiTaskType.MINDMAP_CASE_GENERATION,
            Constants.AiTaskType.REVIEW_CASE_REVIEW);

    @Resource
    private AiTaskMapper taskMapper;
    @Resource
    private AiTaskExecutionMapper executionMapper;
    @Resource
    private AiTaskProposalMapper proposalMapper;
    @Resource
    private AiTaskAdoptionMapper adoptionMapper;
    @Resource
    private AiTaskTraceEventMapper traceEventMapper;
    @Resource
    private UiActionLogMapper uiActionLogMapper;
    @Resource
    private AiSettingsReader settingsReader;
    @Resource
    private TaskTypeAdapterRegistry adapterRegistry;
    @Resource
    private BudgetGuard budgetGuard;
    @Resource
    private ProposalAdopterRegistry adopterRegistry;
    @Resource
    private TaskExecutionDispatcher executionDispatcher;
    @Resource
    private TraceRecorder traceRecorder;
    @Resource
    private ExecutionLifecycle executionLifecycle;
    @Resource
    private PlatformTransactionManager transactionManager;
    @Resource
    private ProjectAccessGuard projectAccessGuard;
    @Resource
    private UiExecutionSupport uiExecutionSupport;
    @Resource
    private PlanSnapshotLock planSnapshotLock;
    @Resource
    private TestPlanService testPlanService;
    @Resource
    private RunnerInstanceService runnerInstanceService;
    @Resource
    private AiRunnerInstanceMapper runnerInstanceMapper;
    @Resource
    private UiExecutionAvailability uiExecutionAvailability;
    @Resource
    private UiExecutionSessionStarter uiExecutionSessionStarter;
    @Resource
    private RunnerBatchSessions runnerBatchSessions;
    @Resource
    private FileResourceMapper fileResourceMapper;
    @Resource
    private S3StorageService storageService;
    @Resource
    private UiVerdictReviewMapper verdictReviewMapper;
    @Resource
    private TestPlanNodeSnapshotMapper planNodeSnapshotMapper;
    @Resource
    private UiVerdictReviewService verdictReviewService;

    // ---------- 3.6.2 提交（创建即启动） ----------

    @Override
    @AuditLog(action = "SUBMIT:AiTask")
    public AiTaskRespDTO submit(AiTaskSubmitReqDTO reqDTO, UUID activeProjectId, UUID activeWorkspaceId,
            UUID userId, LoginUser loginUser) {
        int waitSeconds = reqDTO.getWaitSeconds() == null ? 0 : reqDTO.getWaitSeconds();
        if (waitSeconds < 0 || waitSeconds > WAIT_SECONDS_MAX) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_WAIT_SECONDS_INVALID);
        }
        if (!settingsReader.settings().enabled()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_DISABLED);
        }
        if (Constants.AiTaskType.UI_EXECUTION.equals(reqDTO.getType())) {
            return submitUiExecution(reqDTO.getInput(), userId, activeProjectId, activeWorkspaceId, loginUser);
        }
        return createTask(reqDTO.getType(), reqDTO.getInput(), reqDTO.getBudget(), waitSeconds,
                userId, activeProjectId, activeWorkspaceId, loginUser);
    }

    /**
     * UI 批次专用提交（详设 3.8）：纯校验 + 冻结 + 抢占同事务；不启动通用 Agent 执行循环。
     * 默认关闭：批次消费者就绪开关需部署方显式打开，禁止留下无执行者的 running 批次。
     */
    private AiTaskRespDTO submitUiExecution(Map<String, Object> rawInput, UUID userId, UUID projectId,
                                            UUID workspaceId, LoginUser loginUser) {
        if (projectId == null || workspaceId == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.CONTEXT_HEADER_MISSING);
        }
        projectAccessGuard.requireProjectMember(projectId, workspaceId, userId);
        // 与预检共用批次执行能力判定：消费者未就绪时配置打开也不得建任务或占租约；
        // 就绪后由事务 afterCommit 启动批次主循环。
        if (!uiExecutionAvailability.available()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.RUNNER_NOT_AVAILABLE);
        }
        UiExecutionSupport.Validated validated = uiExecutionSupport.validate(rawInput, projectId);
        UUID planId = validated.plan().getId();
        if (taskMapper.findRunningUiByPlanId(projectId, planId) != null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PLAN_AI_RUNNING);
        }
        Map<String, Object> budget = budgetGuard.sign(
                validated.input().budgetDefaults(validated.cases().size()), null);
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        CreatedRun created;
        try {
            created = template.execute(status -> {
                planSnapshotLock.lock(planId);
                if (taskMapper.findRunningUiByPlanId(projectId, planId) != null) {
                    throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PLAN_AI_RUNNING);
                }
                if (!validated.snapshotRevision().equals(uiExecutionSupport.currentRevision(planId))) {
                    throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_SNAPSHOT_REVISION_MISMATCH);
                }
                // 批次创建同事务内开始计划：失败整笔回滚，计划状态不会先于任务生效
                testPlanService.startPlanForAiExecution(projectId, planId, userId);
                Map<String, Object> frozen = uiExecutionSupport.freeze(validated, budget);
                AiTask task = new AiTask();
                task.setType(Constants.AiTaskType.UI_EXECUTION);
                task.setTitle(AiTaskTitleResolver.resolve(Constants.AiTaskType.UI_EXECUTION,
                        validated.plan().getName()));
                task.setStatus(Constants.AiTaskFlowStatus.RUNNING);
                task.setProjectId(projectId);
                task.setWorkspaceId(workspaceId);
                task.setSubmittedBy(userId);
                task.setInput(frozen);
                task.setTokensIn(0);
                task.setTokensOut(0);
                taskMapper.insert(task);
                RunnerInstanceService.DispatchResult dispatch = runnerInstanceService.dispatch(
                        new RunnerInstanceService.DispatchCommand(userId, task.getId()));
                Map<String, Object> runnerInfo = new LinkedHashMap<>();
                runnerInfo.put("runnerId", dispatch.runnerId());
                runnerInfo.put("mode", dispatch.mode());
                runnerInfo.put("leaseExpiresAt", dispatch.leaseExpiresAt() == null
                        ? null : dispatch.leaseExpiresAt().toString());
                frozen.put("runner", runnerInfo);
                taskMapper.updateInput(task.getId(), frozen);
                task.setInput(frozen);
                AiTaskExecution execution = createExecution(task.getId(), userId,
                        Constants.AiTaskType.UI_EXECUTION, validated.model().getId(), budget, null);
                Instant deadline = Instant.now().plus(Duration.ofHours(4));
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        try {
                            uiExecutionSessionStarter.start(task, execution.getId(), dispatch, deadline);
                        } catch (TaskRejectedException ignored) {
                            uiExecutionSessionStarter.fail(task.getId(), execution.getId(), dispatch.runnerId());
                        }
                    }
                });
                return new CreatedRun(task, execution);
            });
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PLAN_AI_RUNNING);
        }
        if (created == null) {
            throw new IllegalStateException("UI 批次创建事务未返回结果");
        }
        return buildSubmitResp(created.task(), created.execution());
    }

    @Override
    public AiTaskRespDTO submitInternal(String type, Map<String, Object> input, UUID submittedBy, UUID projectId,
            UUID workspaceId) {
        if (!settingsReader.settings().enabled()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_DISABLED);
        }
        // 系统触发（需求导入 / 助手解析等）无登录态：类型 / 输入 / 预算 / 模型校验照常
        return createTask(type, input, null, 0, submittedBy, projectId, workspaceId, null);
    }

    private AiTaskRespDTO createTask(String type, Map<String, Object> input, Map<String, Object> budgetOverride,
            int waitSeconds, UUID userId, UUID projectId, UUID workspaceId, LoginUser loginUser) {
        if (Constants.AiTaskType.UI_EXECUTION.equals(type)) {
            // UI 批次只能由 submitUiExecution 在同事务内冻结结构并原子抢占执行端；
            // 通用入口（含 submitInternal）一律不得创建无执行者的孤儿批次
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED);
        }
        TaskTypeAdapter adapter = adapterRegistry.get(type);
        if (adapter == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED);
        }
        Map<String, Object> effectiveInput = input == null ? Map.of() : new LinkedHashMap<>(input);
        TaskSubmitContext submitContext = new TaskSubmitContext(projectId, workspaceId, userId, loginUser);
        adapter.validateInput(effectiveInput, submitContext);
        String title = AiTaskTitleResolver.resolve(type, adapter.sourceTitle(effectiveInput, submitContext));
        // 预算签发（3.6.2）：类型默认为上限，请求仅可下调，越界 1000018126
        Map<String, Object> budget = budgetGuard.sign(adapter.defaultBudget(), budgetOverride);
        // 必需能力选型（总册 4.2）：适配器从输入派生（批量随附截图需结合项目范围）；
        // vector_reindex 豁免 chat 模型选型（4.2）：不解析模型、不报 1000018118/124，执行行 model_id 留空
        AiModelConfig model = null;
        if (!Constants.AiTaskType.VECTOR_REINDEX.equals(type)) {
            String requiredCapability = adapter.requiredCapability(effectiveInput, submitContext);
            model = requiredCapability == null
                    ? settingsReader.usableModel()
                    : settingsReader.resolveModel(null, requiredCapability);
            if (model == null) {
                throw ServiceExceptionUtil.get(requiredCapability == null
                        ? ErrorCodeConstants.AI_MODEL_NOT_CONFIGURED
                        : ErrorCodeConstants.AI_VISION_MODEL_NOT_CONFIGURED);
            }
        }
        AiModelConfig chatModel = model;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        CreatedRun created = template.execute(status -> {
            AiTask task = new AiTask();
            task.setType(type);
            task.setTitle(title);
            task.setStatus(Constants.AiTaskFlowStatus.RUNNING);
            task.setProjectId(projectId);
            task.setWorkspaceId(workspaceId);
            task.setSubmittedBy(userId);
            task.setInput(effectiveInput);
            task.setTokensIn(0);
            task.setTokensOut(0);
            taskMapper.insert(task);
            AiTaskExecution execution = createExecution(task.getId(), userId, type,
                    chatModel == null ? null : chatModel.getId(), budget, null);
            triggerStart(task, execution, chatModel, workspaceId, projectId, null);
            return new CreatedRun(task, execution);
        });
        if (created == null) {
            throw new IllegalStateException("任务创建事务未返回结果");
        }
        AiTask task = created.task();
        AiTaskExecution execution = created.execution();
        if (waitSeconds > 0) {
            AiTask finished = await(task.getId(), waitSeconds);
            if (finished != null) {
                return buildDetailResp(finished, null, loginUser);
            }
        }
        return buildSubmitResp(task, execution);
    }

    /** 执行行创建（总册 2.6.2）：seq 同任务自增，预算快照固化，心跳置当前时间 */
    private AiTaskExecution createExecution(UUID taskId, UUID startedBy, String promptScene, UUID modelId,
            Map<String, Object> budget, UUID retryOfExecutionId) {
        AiTaskExecution execution = new AiTaskExecution();
        execution.setTaskId(taskId);
        execution.setSeq(executionMapper.selectMaxSeqByTaskId(taskId) + 1);
        execution.setStatus(Constants.AiTaskExecutionStatus.RUNNING);
        execution.setStartedBy(startedBy);
        execution.setPromptScene(promptScene);
        execution.setModelId(modelId);
        execution.setBudget(budget);
        execution.setSteps(0);
        execution.setTokensIn(0);
        execution.setTokensOut(0);
        execution.setCost(BigDecimal.ZERO);
        execution.setRetryOfExecutionId(retryOfExecutionId);
        execution.setHeartbeatAt(LocalDateTime.now());
        executionMapper.insert(execution);
        return execution;
    }

    /**
     * 启动单入口（迁移计划层 A：收敛旧「直接 + 注册兜底」双触发）：
     * 活动事务内注册 afterCommit，提交后触发一次；无事务直接触发（执行核 @Async）。
     */
    private void triggerStart(AiTask task, AiTaskExecution execution, AiModelConfig model,
            UUID workspaceId, UUID projectId, String feedback) {
        TaskExecutionDispatcher.DispatchContext ctx = new TaskExecutionDispatcher.DispatchContext(
                task, execution, model, workspaceId, projectId, feedback);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    executionDispatcher.dispatch(ctx);
                }
            });
        } else {
            executionDispatcher.dispatch(ctx);
        }
    }

    /**
     * 同步等待（3.6.2）：轮询任务态至终态（proposals_ready / closed / aborted），
     * 等待期内完成返回任务行，超时返回 null 由调用方回落执行中状态转轮询。
     */
    private AiTask await(UUID taskId, int waitSeconds) {
        long deadline = System.currentTimeMillis() + waitSeconds * 1000L;
        while (true) {
            AiTask latest = taskMapper.selectById(taskId);
            if (latest != null && isTaskTerminal(latest.getStatus())) {
                return latest;
            }
            if (System.currentTimeMillis() >= deadline) {
                return null;
            }
            try {
                Thread.sleep(POLL_INTERVAL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    // ---------- 3.6.3 列表与详情 ----------

    @Override
    public PageResult<AiTaskRespDTO> page(AiTaskPageReqDTO pageReq, UUID activeProjectId) {
        PageResult<AiTask> page = taskMapper.findPage(pageReq, activeProjectId,
                pageReq.getType(), pageReq.getStatus());
        return new PageResult<>(page.getList().stream()
                .map(this::buildListItem)
                .toList(), page.getTotal());
    }

    @Override
    public AiTaskCountRespDTO countActive(UUID activeProjectId) {
        AiTaskCountRespDTO resp = new AiTaskCountRespDTO();
        resp.setCount(taskMapper.countActive(activeProjectId));
        return resp;
    }

    @Override
    public AiTaskRespDTO getDetail(UUID taskId, UUID executionId, LoginUser loginUser) {
        AiTask task = requireVisible(taskId, loginUser);
        if (executionId != null) {
            requireExecution(taskId, executionId);
        }
        return buildDetailResp(task, executionId, loginUser);
    }

    @Override
    public AiTaskRespDTO getLatestByNode(String type, String documentId, String nodeId, String reviewId, String planId,
            UUID activeProjectId, UUID userId, LoginUser loginUser) {
        AiTask task;
        if (Constants.AiTaskType.REVIEW_CASE_REVIEW.equals(type) && reviewId != null && !reviewId.isBlank()) {
            task = taskMapper.selectLatestByReviewId(type, reviewId, activeProjectId, userId);
        } else if (Constants.AiTaskType.PLAN_ORDER.equals(type) && planId != null && !planId.isBlank()) {
            task = taskMapper.selectLatestByPlanId(type, planId, activeProjectId, userId);
        } else {
            task = taskMapper.selectLatestByNode(type, documentId, nodeId, activeProjectId, userId);
        }
        return task == null ? null : buildDetailResp(task, null, loginUser);
    }

    @Override
    public AiTaskProposalRespDTO getProposal(UUID taskId, String proposalKey, UUID executionId, LoginUser loginUser) {
        AiTask task = requireVisible(taskId, loginUser);
        AiTaskProposal proposal = locateProposal(task, executionId, proposalKey);
        AiTaskProposalRespDTO resp = new AiTaskProposalRespDTO();
        resp.setKey(proposal.getProposalKey());
        resp.setKind(proposal.getKind());
        resp.setTitle(proposal.getTitle());
        resp.setParentKey(proposal.getParentKey());
        resp.setConfirmStatus(resolveConfirmStatus(proposal));
        resp.setContent(proposal.getContent());
        return resp;
    }

    @Override
    public AiTaskEventsRespDTO getEvents(UUID taskId, UUID executionId, Integer afterSeq, Integer pageSize,
            LoginUser loginUser) {
        requireVisible(taskId, loginUser);
        requireExecution(taskId, executionId);
        int cursor = afterSeq == null || afterSeq < 0 ? 0 : afterSeq;
        int size = pageSize == null ? EVENTS_PAGE_DEFAULT
                : Math.min(Math.max(pageSize, 1), EVENTS_PAGE_MAX);
        List<AiTaskTraceEventRespDTO> items = traceEventMapper.selectAfterSeq(executionId, cursor, size)
                .stream()
                .map(this::toEventResp)
                .collect(Collectors.toList());
        AiTaskEventsRespDTO resp = new AiTaskEventsRespDTO();
        resp.setItems(items);
        resp.setNextSeq(items.isEmpty() ? cursor : items.get(items.size() - 1).getSeq());
        return resp;
    }

    @Override
    public PageResult<AiActionLogRespDTO> getActionLogs(UUID taskId, UUID executionId, UUID snapshotNodeId,
            Integer pageNo, Integer pageSize, LoginUser loginUser) {
        AiTask task = requireVisible(taskId, loginUser);
        projectAccessGuard.requireProjectMember(task.getProjectId(), loginUser.getId());
        if (!Constants.AiTaskType.UI_EXECUTION.equals(task.getType())) {
            return new PageResult<>(List.of(), 0L);
        }
        UUID targetExecutionId;
        if (executionId != null) {
            targetExecutionId = requireExecution(taskId, executionId).getId();
        } else {
            AiTaskExecution latest = executionMapper.selectLatestByTaskId(taskId);
            if (latest == null) {
                return new PageResult<>(List.of(), 0L);
            }
            targetExecutionId = latest.getId();
        }
        PageParam pageParam = new PageParam();
        pageParam.setPageNo(pageNo == null || pageNo < 1 ? 1 : pageNo);
        pageParam.setPageSize(pageSize == null ? ACTION_LOGS_PAGE_DEFAULT
                : Math.min(Math.max(pageSize, 1), ACTION_LOGS_PAGE_MAX));
        PageResult<UiActionLog> page = uiActionLogMapper.findPage(pageParam, task.getProjectId(),
                targetExecutionId, snapshotNodeId);
        List<UiActionLog> rows = page.getList() == null ? List.of() : page.getList();
        Map<UUID, String> caseTitles = frozenCaseTitles(task);
        return new PageResult<>(rows.stream().map(row -> toActionLogResp(row, caseTitles)).collect(Collectors.toList()),
                page.getTotal());
    }

    /** 用例标题只在任务冻结快照里：执行行只存 nodeId 与序号，标题按 nodeId 回查。 */
    private static Map<UUID, String> frozenCaseTitles(AiTask task) {
        if (task.getInput() == null || !(task.getInput().get("frozen") instanceof Map<?, ?> frozen)
                || !(frozen.get("cases") instanceof List<?> cases)) {
            return Map.of();
        }
        Map<UUID, String> titles = new LinkedHashMap<>();
        for (Object value : cases) {
            if (value instanceof Map<?, ?> node && node.get("nodeId") != null && node.get("title") != null) {
                try {
                    titles.put(UUID.fromString(String.valueOf(node.get("nodeId"))), String.valueOf(node.get("title")));
                } catch (IllegalArgumentException ignored) {
                    // 快照 nodeId 非法只影响该行标题展示，不能让整页轨迹失败
                }
            }
        }
        return titles;
    }

    private AiActionLogRespDTO toActionLogResp(UiActionLog row, Map<UUID, String> caseTitles) {
        AiActionLogRespDTO dto = new AiActionLogRespDTO();
        dto.setId(row.getId());
        dto.setExecutionId(row.getExecutionId());
        dto.setSnapshotNodeId(row.getSnapshotNodeId());
        dto.setCaseSort(row.getCaseSort());
        dto.setCaseTitle(row.getSnapshotNodeId() == null ? null : caseTitles.get(row.getSnapshotNodeId()));
        dto.setPhase(row.getPhase());
        dto.setSeq(row.getSeq());
        dto.setKind(row.getKind());
        dto.setAction(row.getAction());
        dto.setTargetRef(row.getTargetRef());
        dto.setParams(row.getParams());
        dto.setActionText(row.getActionText());
        dto.setReasonCode(row.getReasonCode());
        dto.setObservationDigest(row.getObservationDigest());
        dto.setObservation(OBSERVATION_KINDS.contains(row.getKind()) ? row.getObservation() : null);
        dto.setScreenshotRef(row.getScreenshotRef());
        dto.setTokensIn(row.getTokensIn());
        dto.setTokensOut(row.getTokensOut());
        dto.setCreatedAt(row.getCreatedAt());
        return dto;
    }

    @Override
    public FileAccessUrlRespDTO screenshotAccessUrl(UUID taskId, String ref, LoginUser loginUser) {
        AiTask task = requireVisible(taskId, loginUser);
        projectAccessGuard.requireProjectMember(task.getProjectId(), loginUser.getId());
        UUID fileId = parseFileRef(ref);
        if (!Constants.AiTaskType.UI_EXECUTION.equals(task.getType())
                || !uiActionLogMapper.existsByTaskAndRef(task.getProjectId(), task.getId(), ref)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.UI_SCREENSHOT_REF_INVALID);
        }
        // 截图引用是通用文件资源 UUID：只允许换签任务提交人上传的那份文件，避免跨任务拼接待签 key。
        FileResource file = fileResourceMapper.selectById(fileId);
        if (file == null || (file.getUploaderId() != null && !file.getUploaderId().equals(task.getSubmittedBy()))) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.UI_SCREENSHOT_REF_INVALID);
        }
        FileAccessUrlRespDTO dto = new FileAccessUrlRespDTO();
        dto.setUrl(storageService.presign(file.getObjectKey()));
        dto.setExpiresIn(storageService.getPresignTtlSeconds());
        return dto;
    }

    private static UUID parseFileRef(String ref) {
        if (ref == null || ref.isBlank()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.UI_SCREENSHOT_REF_INVALID);
        }
        try {
            UUID id = UUID.fromString(ref);
            if (id.toString().equals(ref)) {
                return id;
            }
        } catch (IllegalArgumentException ignored) {
            // 非文件资源 UUID 一律按无效截图引用处理，不回显输入。
        }
        throw ServiceExceptionUtil.get(ErrorCodeConstants.UI_SCREENSHOT_REF_INVALID);
    }

    // ---------- 3.10.1 判定复核 ----------

    @Override
    public AiVerdictReviewListRespDTO getVerdictReviews(UUID taskId, UUID executionId, LoginUser loginUser) {
        AiTask task = requireVisible(taskId, loginUser);
        projectAccessGuard.requireProjectMember(task.getProjectId(), loginUser.getId());
        if (!Constants.AiTaskType.UI_EXECUTION.equals(task.getType())) {
            return emptyVerdictReviews();
        }
        UUID targetExecutionId;
        if (executionId != null) {
            targetExecutionId = requireExecution(taskId, executionId).getId();
        } else {
            AiTaskExecution latest = executionMapper.selectLatestByTaskId(taskId);
            if (latest == null) {
                return emptyVerdictReviews();
            }
            targetExecutionId = latest.getId();
        }
        List<UiVerdictReview> rows = verdictReviewMapper.selectByExecution(
                task.getProjectId(), taskId, targetExecutionId);
        if (rows.isEmpty()) {
            AiTaskExecution execution = executionMapper.selectById(targetExecutionId);
            if (execution != null && isTerminalExecution(execution.getStatus())) {
                // 终态登记缺失（如心跳超时清扫）时按同一规则补登记，保证复核入口不空置。
                verdictReviewService.registerForExecution(task.getProjectId(), taskId, targetExecutionId);
                rows = verdictReviewMapper.selectByExecution(task.getProjectId(), taskId, targetExecutionId);
            }
        }
        return buildVerdictReviewList(rows);
    }

    @Override
    public AiVerdictReviewRespDTO submitVerdictReview(UUID taskId, UUID recordId,
            AiVerdictReviewSubmitReqDTO reqDTO, LoginUser loginUser) {
        AiTask task = requireVisible(taskId, loginUser);
        projectAccessGuard.requireProjectMember(task.getProjectId(), loginUser.getId());
        if (!Constants.AiTaskType.UI_EXECUTION.equals(task.getType()) || recordId == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.UI_VERDICT_REVIEW_INVALID);
        }
        AiTaskExecution latest = executionMapper.selectLatestByTaskId(taskId);
        if (latest == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.UI_VERDICT_REVIEW_INVALID);
        }
        UiVerdictReview review = verdictReviewMapper.selectByTaskExecutionAndRecord(
                taskId, latest.getId(), recordId);
        if (review == null || review.getReviewResult() != null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.UI_VERDICT_REVIEW_INVALID);
        }
        String result = reqDTO.getResult();
        String note = reqDTO.getNote() == null ? null : reqDTO.getNote().trim();
        if (!Constants.VerdictReviewResult.CONSISTENT.equals(result)
                && !Constants.VerdictReviewResult.INCONSISTENT.equals(result)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.UI_VERDICT_REVIEW_INVALID);
        }
        if (Constants.VerdictReviewResult.INCONSISTENT.equals(result) && (note == null || note.isBlank())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.UI_VERDICT_REVIEW_INVALID);
        }
        LocalDateTime now = LocalDateTime.now();
        int updated = verdictReviewMapper.submitReview(review.getId(), result, note, loginUser.getId(), now);
        if (updated == 0) {
            // 并发提交时先写者赢，后到者按「已被复核」拒绝，避免覆盖他人结论。
            throw ServiceExceptionUtil.get(ErrorCodeConstants.UI_VERDICT_REVIEW_INVALID);
        }
        review.setReviewResult(result);
        review.setReviewNote(note);
        review.setReviewerId(loginUser.getId());
        review.setReviewedAt(now);
        return toVerdictReviewResp(review, caseTitles(List.of(review)).get(review.getSnapshotNodeId()));
    }

    private static boolean isTerminalExecution(String status) {
        return Constants.AiTaskExecutionStatus.SUCCEEDED.equals(status)
                || Constants.AiTaskExecutionStatus.ABORTED.equals(status);
    }

    private static AiVerdictReviewListRespDTO emptyVerdictReviews() {
        AiVerdictReviewListRespDTO resp = new AiVerdictReviewListRespDTO();
        resp.setList(List.of());
        resp.setTotal(0L);
        resp.setRequiredCount(0L);
        resp.setReviewedCount(0L);
        return resp;
    }

    private AiVerdictReviewListRespDTO buildVerdictReviewList(List<UiVerdictReview> rows) {
        Map<UUID, String> titles = caseTitles(rows);
        List<AiVerdictReviewRespDTO> list = rows.stream()
                .map(row -> toVerdictReviewResp(row, titles.get(row.getSnapshotNodeId())))
                .collect(Collectors.toList());
        long reviewed = rows.stream().filter(row -> row.getReviewResult() != null).count();
        AiVerdictReviewListRespDTO resp = new AiVerdictReviewListRespDTO();
        resp.setList(list);
        resp.setTotal((long) rows.size());
        resp.setRequiredCount((long) rows.size());
        resp.setReviewedCount(reviewed);
        return resp;
    }

    private Map<UUID, String> caseTitles(List<UiVerdictReview> rows) {
        Set<UUID> nodeIds = rows.stream().map(UiVerdictReview::getSnapshotNodeId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (nodeIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> titles = new LinkedHashMap<>();
        for (TestPlanNodeSnapshot node : planNodeSnapshotMapper.selectBatchIds(nodeIds)) {
            titles.put(node.getId(), node.getTitle() == null ? "" : node.getTitle());
        }
        return titles;
    }

    private static AiVerdictReviewRespDTO toVerdictReviewResp(UiVerdictReview row, String caseTitle) {
        AiVerdictReviewRespDTO dto = new AiVerdictReviewRespDTO();
        dto.setId(row.getId());
        dto.setRecordId(row.getRecordId());
        dto.setSnapshotNodeId(row.getSnapshotNodeId());
        dto.setCaseSort(row.getCaseSort());
        dto.setCaseTitle(caseTitle == null ? "" : caseTitle);
        dto.setAiResult(row.getAiResult());
        dto.setAiNote(row.getAiNote());
        dto.setScreenshotRef(row.getScreenshotRef());
        dto.setReviewResult(row.getReviewResult());
        dto.setReviewNote(row.getReviewNote());
        dto.setReviewerId(row.getReviewerId());
        dto.setReviewedAt(row.getReviewedAt());
        return dto;
    }

    /** 复核登记失败不能影响批次终态，留待查询时补登记兜底。 */
    private void registerVerdictReviewsBestEffort(UUID projectId, UUID taskId, UUID executionId) {
        try {
            verdictReviewService.registerForExecution(projectId, taskId, executionId);
        } catch (RuntimeException e) {
            log.warn("UI 判定复核抽样登记失败 executionId={}", executionId, e);
        }
    }

    // ---------- 3.6.4 终止与再次执行 ----------

    @Override
    @AuditLog(action = "ABORT:AiTask")
    public AiTaskRespDTO abort(UUID taskId, UUID executionId, LoginUser loginUser) {
        AiTask task = requireVisible(taskId, loginUser);
        requireExecution(taskId, executionId);
        if (Constants.AiTaskType.UI_EXECUTION.equals(task.getType())) {
            Map<String, Object> abortMeta = new LinkedHashMap<>();
            abortMeta.put("reason", "cancelled");
            abortMeta.put("unknownCaseIds", currentUiUnknownCaseIds(executionId));
            abortMeta.put("cancelledBy", loginUser.getId() == null ? null : loginUser.getId().toString());
            if (!executionLifecycle.terminateWithAbortMeta(taskId, executionId,
                    ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code(), ABORT_MSG, abortMeta)) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_EXECUTION_FINISHED);
            }
            AiRunnerInstance leased = runnerInstanceMapper.selectByCurrentTaskId(taskId);
            runnerBatchSessions.end(taskId, "cancelled");
            if (leased != null) {
                runnerInstanceService.release(leased.getRunnerId(), taskId);
            }
            registerVerdictReviewsBestEffort(task.getProjectId(), taskId, executionId);
            return buildDetailResp(taskMapper.selectById(taskId), null, loginUser);
        }
        if (!executionLifecycle.terminate(taskId, executionId,
                ErrorCodeConstants.AI_TASK_ABORTED_BY_USER.code(), ABORT_MSG)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_EXECUTION_FINISHED);
        }
        return buildDetailResp(taskMapper.selectById(taskId), null, loginUser);
    }

    @Override
    @AuditLog(action = "REEXECUTE:AiTask")
    public AiTaskRespDTO reExecute(UUID taskId, AiTaskExecutionCreateReqDTO reqDTO, LoginUser loginUser) {
        AiTask task = requireVisible(taskId, loginUser);
        if (!canReExecute(task)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_STATE_INVALID);
        }
        if (!settingsReader.settings().enabled()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_DISABLED);
        }
        TaskTypeAdapter adapter = adapterRegistry.get(task.getType());
        if (adapter == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED);
        }
        // 助手消息禁止经通用「再次执行」重跑（分册 04 §4.1）：重新发送生成新消息与新任务
        // UI 批次重发同样走专用提交（3.8 scope=selected），不得复用通用 Agent 执行核
        if (Constants.AiTaskType.ASSISTANT_PARSE.equals(task.getType())
                || Constants.AiTaskType.UI_EXECUTION.equals(task.getType())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED);
        }
        // 同任务同时至多一个进行中执行（3.6.4）
        if (executionMapper.countActiveByTaskId(taskId) > 0) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_STATE_INVALID);
        }
        AiTaskExecution previous = executionMapper.selectLatestByTaskId(taskId);
        String feedback = reqDTO == null || reqDTO.getFeedback() == null
                || reqDTO.getFeedback().isBlank() ? null : reqDTO.getFeedback().trim();
        TaskSubmitContext submitContext = new TaskSubmitContext(task.getProjectId(), task.getWorkspaceId(),
                loginUser.getId(), loginUser);
        // 再次执行按当前默认模型重新解析（3.6.4），不沿用上次执行模型；
        // 上次执行仅经 retry_of_execution_id 留痕。vector_reindex 仍豁免 chat 模型选型（总册 4.2）
        AiModelConfig model = null;
        if (!Constants.AiTaskType.VECTOR_REINDEX.equals(task.getType())) {
            String requiredCapability = adapter.requiredCapability(task.getInput(), submitContext);
            model = settingsReader.resolveModel(null, requiredCapability);
            if (model == null) {
                throw ServiceExceptionUtil.get(requiredCapability == null
                        ? ErrorCodeConstants.AI_MODEL_NOT_CONFIGURED
                        : ErrorCodeConstants.AI_VISION_MODEL_NOT_CONFIGURED);
            }
        }
        Map<String, Object> budget = budgetGuard.sign(adapter.defaultBudget(), null);
        UUID expectedPreviousId = previous == null ? null : previous.getId();
        AiModelConfig chatModel = model;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        CreatedRun created = template.execute(status -> {
            AiTask lockedTask = taskMapper.selectByIdForUpdate(taskId);
            if (lockedTask == null || !canReExecute(lockedTask)) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_STATE_INVALID);
            }
            AiTaskExecution lockedPrevious = executionMapper.selectLatestByTaskIdForUpdate(taskId);
            UUID lockedPreviousId = lockedPrevious == null ? null : lockedPrevious.getId();
            if (!Objects.equals(expectedPreviousId, lockedPreviousId)
                    || executionMapper.countActiveByTaskId(taskId) > 0
                    || !taskMapper.markRerun(taskId)) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_STATE_INVALID);
            }
            lockedTask.setStatus(Constants.AiTaskFlowStatus.RUNNING);
            lockedTask.setTerminateCode(null);
            lockedTask.setTerminateMsg(null);
            AiTaskExecution execution = createExecution(taskId, loginUser.getId(), task.getType(),
                    chatModel == null ? null : chatModel.getId(), budget, lockedPreviousId);
            triggerStart(lockedTask, execution, chatModel, task.getWorkspaceId(), task.getProjectId(), feedback);
            return new CreatedRun(lockedTask, execution);
        });
        if (created == null) {
            throw new IllegalStateException("再次执行事务未返回结果");
        }
        return buildSubmitResp(created.task(), created.execution());
    }

    /** 轻量能力仅在 aborted 沿用原任务重跑；proposals_ready 的重新生成由业务入口新建任务承担 */
    private boolean canReExecute(AiTask task) {
        if (Constants.AiTaskFlowStatus.ABORTED.equals(task.getStatus())) {
            return true;
        }
        return Constants.AiTaskFlowStatus.PROPOSALS_READY.equals(task.getStatus())
                && !LIGHTWEIGHT_RERUN_TYPES.contains(task.getType());
    }

    // ---------- 3.6.5 提案确认（逐项事务） ----------

    @Override
    @AuditLog(action = "CONFIRM:AiProposal")
    public AiTaskConfirmRespDTO confirm(UUID taskId, AiTaskConfirmReqDTO reqDTO, LoginUser loginUser) {
        AiTask task = requireVisible(taskId, loginUser);
        // 确认门禁（3.6.5）：任务须 proposals_ready
        if (!Constants.AiTaskFlowStatus.PROPOSALS_READY.equals(task.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_STATE_INVALID);
        }
        AiTaskExecution latest = executionMapper.selectLatestByTaskId(taskId);
        AiTaskExecution target = reqDTO.getExecutionId() == null
                ? latest : requireExecution(taskId, reqDTO.getExecutionId());
        if (target == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_PROPOSAL_NOT_FOUND);
        }
        List<AiTaskProposal> proposals = proposalMapper.selectByExecution(target.getId());
        Set<String> allKeys = proposals.stream()
                .map(AiTaskProposal::getProposalKey)
                .collect(Collectors.toSet());
        // 落库目标项目取自 X-Active-Project 头（C4），请求体只携带位置提示
        UUID projectId = loginUser.getActiveProjectId();
        UUID operatorId = loginUser.getId();
        List<ItemResult> results = new ArrayList<>();
        for (AiTaskConfirmReqDTO.ConfirmItemReqDTO item : reqDTO.getItems()) {
            results.add(confirmItem(task, target.getId(), proposals, allKeys, item,
                    reqDTO.getTarget(), projectId, operatorId, loginUser));
        }
        // 旧执行处置完毕不关单：最新执行可能仍有待审提案，关单会让其审核入口被误隐藏
        if (target.getId().equals(latest == null ? null : latest.getId())) {
            markClosedIfAllDisposed(taskId, target.getId(), proposals);
        }
        AiTaskConfirmRespDTO resp = new AiTaskConfirmRespDTO();
        resp.setResults(results);
        return resp;
    }

    /**
     * 逐项确认（总册 3.6.5）：每项独立事务，采纳记录（ai_task_adoption）与业务落库同事务，
     * 失败仅该项回滚、其余项继续（部分失败，成功项保留）。
     */
    private ItemResult confirmItem(AiTask task, UUID executionId, List<AiTaskProposal> proposals,
            Set<String> allKeys, AiTaskConfirmReqDTO.ConfirmItemReqDTO item,
            AiTaskConfirmReqDTO.TargetReqDTO target, UUID projectId, UUID operatorId, LoginUser loginUser) {
        String action = item.getAction();
        try {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            return template.execute(status -> {
                AiTaskProposal proposal = proposals.stream()
                        .filter(candidate -> candidate.getProposalKey().equals(item.getKey()))
                        .findFirst()
                        .orElse(null);
                if (proposal == null) {
                    throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_PROPOSAL_NOT_FOUND);
                }
                if (action == null || !CONFIRM_ACTIONS.contains(action)) {
                    throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_INPUT_INVALID);
                }
                if (adoptionMapper.selectByExecutionAndKey(executionId, item.getKey()) != null) {
                    throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_PROPOSAL_ALREADY_CONFIRMED);
                }
                ProposalAdopter adopter = adopterRegistry.get(task.getType());
                if (adopter == null) {
                    throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_TYPE_UNSUPPORTED);
                }
                AdoptOutcome outcome = adopter.adopt(new AdoptContext(task, proposal, action,
                        item.getContent(), item.getNote(),
                        target == null ? null : target.getModuleId(),
                        target == null ? null : target.getPosition(),
                        target == null ? null : target.getSystemVersion(),
                        target == null ? null : target.getDocumentId(),
                        target == null ? null : target.getPlanId(),
                        target == null ? null : target.getRound(),
                        projectId, operatorId, allKeys, loginUser));
                AiTaskAdoption record = new AiTaskAdoption();
                record.setProjectId(projectId);
                record.setTaskId(task.getId());
                record.setExecutionId(executionId);
                record.setProposalKey(item.getKey());
                record.setAction(action);
                record.setOperatorId(operatorId);
                if (outcome != null) {
                    record.setAdoptedRef(outcome.adoptedRef());
                }
                record.setNote(item.getNote());
                // uk_ai_task_adoption 并发兜底：唯一冲突在本事务内转换为 1000018113
                adoptionMapper.insert(record);
                return ItemResult.ok(item.getKey(), action, outcome == null ? null : outcome.createdId());
            });
        } catch (ServiceException e) {
            return ItemResult.fail(item.getKey(), action, e.getCode(), e.getMessage());
        } catch (DuplicateKeyException e) {
            return ItemResult.fail(item.getKey(), action,
                    ErrorCodeConstants.AI_PROPOSAL_ALREADY_CONFIRMED.code(),
                    ErrorCodeConstants.AI_PROPOSAL_ALREADY_CONFIRMED.msg());
        } catch (Exception e) {
            log.warn("[AI] 提案确认逐项失败 taskId={} key={}", task.getId(), item.getKey(), e);
            return ItemResult.fail(item.getKey(), action, ITEM_FAILED.code(), ITEM_FAILED.msg());
        }
    }

    /** 全部待采纳提案处置完毕 → 任务转 closed（总册 3.6.5），条件写与并发确认竞争以先到者为准 */
    private void markClosedIfAllDisposed(UUID taskId, UUID executionId, List<AiTaskProposal> proposals) {
        long pending = proposals.stream()
                .filter(proposal -> Constants.AiProposalConfirmStatus.PENDING
                        .equals(proposal.getConfirmStatus()))
                .count();
        if (pending > 0 && adoptionMapper.countByExecution(executionId) >= pending
                && taskMapper.markFlowStatus(taskId, Constants.AiTaskFlowStatus.CLOSED)) {
            traceRecorder.record(executionId, Constants.AiTraceEventType.STATUS_CHANGE,
                    "任务关闭", Map.of("task", Constants.AiTaskFlowStatus.CLOSED));
        }
    }

    // ---------- 跨层查询入口（迁移计划层 A：禁止直读 ai_task） ----------

    @Override
    public boolean isTaskRunning(UUID taskId) {
        AiTask task = taskId == null ? null : taskMapper.selectById(taskId);
        return task != null && Constants.AiTaskFlowStatus.RUNNING.equals(task.getStatus());
    }

    @Override
    public List<AiTaskSplitSummaryRespDTO> listSplitSummaries(Collection<UUID> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return List.of();
        }
        List<AiTaskSplitSummaryRespDTO> summaries = new ArrayList<>();
        for (AiTask task : taskMapper.selectBatchIds(taskIds)) {
            AiTaskSplitSummaryRespDTO summary = new AiTaskSplitSummaryRespDTO();
            summary.setTaskId(task.getId());
            summary.setTitle(task.getTitle());
            summary.setStatus(task.getStatus());
            summary.setSubmittedBy(task.getSubmittedBy());
            AiTaskExecution latest = executionMapper.selectLatestByTaskId(task.getId());
            if (latest == null) {
                summary.setProposalCount(0);
                summary.setAdoptedCount(0);
            } else {
                AiTaskSplitSummaryRespDTO.LatestExecution latestResp =
                        new AiTaskSplitSummaryRespDTO.LatestExecution();
                latestResp.setExecutionId(latest.getId());
                latestResp.setSeq(latest.getSeq());
                latestResp.setStatus(latest.getStatus());
                summary.setLatestExecution(latestResp);
                summary.setProposalCount((int) proposalMapper.countByExecution(latest.getId()));
                summary.setAdoptedCount((int) adoptionMapper.countAdoptedByExecution(latest.getId()));
            }
            summaries.add(summary);
        }
        return summaries;
    }

    // ---------- 组装 ----------

    /** 提交 / 再次执行响应（3.6.2）：executionId + 本次签发预算，其余场景字段为 null */
    private AiTaskRespDTO buildSubmitResp(AiTask task, AiTaskExecution execution) {
        AiTaskRespDTO resp = new AiTaskRespDTO();
        fillTaskBase(resp, task);
        resp.setExecutionId(execution.getId());
        resp.setBudget(execution.getBudget());
        resp.setResultMeta(task.getResultMeta());
        return resp;
    }

    /** 列表项（3.6.3）：latestExecution 摘要，不下发 resultMeta / proposals / documentMeta */
    private AiTaskRespDTO buildListItem(AiTask task) {
        AiTaskRespDTO resp = new AiTaskRespDTO();
        fillTaskBase(resp, task);
        resp.setLatestExecution(toExecutionResp(executionMapper.selectLatestByTaskId(task.getId())));
        return resp;
    }

    /** 详情（3.6.3）：指定执行（缺省最新）+ 全部执行摘要 + 当前执行提案清单 + documentMeta */
    private AiTaskRespDTO buildDetailResp(AiTask task, UUID executionId, LoginUser loginUser) {
        AiTaskRespDTO resp = new AiTaskRespDTO();
        fillTaskBase(resp, task);
        List<AiTaskExecution> executions = executionMapper.selectListByTaskId(task.getId());
        resp.setExecutions(executions.stream().map(execution -> {
            AiTaskExecutionRespDTO item = toExecutionResp(execution);
            item.setProposalCount((int) proposalMapper.countByExecution(execution.getId()));
            return item;
        }).collect(Collectors.toList()));
        AiTaskExecution current = executionId == null
                ? executionMapper.selectLatestByTaskId(task.getId())
                : requireExecution(task.getId(), executionId);
        resp.setLatestExecution(toExecutionResp(current));
        resp.setResultMeta(task.getResultMeta());
        resp.setAbortMeta(task.getAbortMeta());
        resp.setDocumentMeta(documentMetaOf(task));
        if (current != null && (Constants.AiTaskFlowStatus.PROPOSALS_READY.equals(task.getStatus())
                || Constants.AiTaskFlowStatus.CLOSED.equals(task.getStatus()))) {
            resp.setProposals(proposalSummaries(task.getId(), current.getId()));
        }
        return resp;
    }

    private void fillTaskBase(AiTaskRespDTO resp, AiTask task) {
        resp.setTaskId(task.getId());
        resp.setType(task.getType());
        resp.setTitle(task.getTitle());
        resp.setStatus(task.getStatus());
        resp.setSubmittedBy(task.getSubmittedBy());
        resp.setTokensIn(task.getTokensIn());
        resp.setTokensOut(task.getTokensOut());
        resp.setCreatedAt(task.getCreatedAt());
        resp.setTerminateReason(terminateReason(task.getTerminateCode(), task.getTerminateMsg()));
    }

    private AiTaskExecutionRespDTO toExecutionResp(AiTaskExecution execution) {
        if (execution == null) {
            return null;
        }
        AiTaskExecutionRespDTO resp = new AiTaskExecutionRespDTO();
        resp.setExecutionId(execution.getId());
        resp.setSeq(execution.getSeq());
        resp.setStatus(execution.getStatus());
        resp.setSteps(execution.getSteps());
        resp.setBudget(execution.getBudget());
        resp.setPlan(execution.getPlan());
        resp.setTerminateReason(terminateReason(execution.getTerminateCode(), execution.getTerminateMsg()));
        resp.setCreatedAt(execution.getCreatedAt());
        AiTaskExecutionRespDTO.Consumed consumed = new AiTaskExecutionRespDTO.Consumed();
        consumed.setDurationMs(execution.getDurationMs());
        consumed.setTokensIn(execution.getTokensIn());
        consumed.setTokensOut(execution.getTokensOut());
        consumed.setCost(execution.getCost());
        resp.setConsumed(consumed);
        return resp;
    }

    /** 提案清单摘要（3.6.3）：confirmStatus 与 note 由采纳记录回填，无记录取提案自身状态 */
    private List<AiTaskProposalSummaryRespDTO> proposalSummaries(UUID taskId, UUID executionId) {
        Map<String, AiTaskAdoption> adoptions = new LinkedHashMap<>();
        for (AiTaskAdoption record : adoptionMapper.selectByExecution(executionId)) {
            adoptions.putIfAbsent(record.getProposalKey(), record);
        }
        List<AiTaskProposalSummaryRespDTO> summaries = new ArrayList<>();
        for (AiTaskProposal proposal : proposalMapper.selectByExecution(executionId)) {
            AiTaskProposalSummaryRespDTO summary = new AiTaskProposalSummaryRespDTO();
            summary.setKey(proposal.getProposalKey());
            summary.setKind(proposal.getKind());
            summary.setTitle(proposal.getTitle());
            summary.setParentKey(proposal.getParentKey());
            AiTaskAdoption adoption = adoptions.get(proposal.getProposalKey());
            summary.setConfirmStatus(adoption != null ? adoption.getAction() : proposal.getConfirmStatus());
            summary.setNote(adoption != null ? adoption.getNote() : null);
            summaries.add(summary);
        }
        return summaries;
    }

    private String resolveConfirmStatus(AiTaskProposal proposal) {
        AiTaskAdoption adoption = adoptionMapper.selectByExecutionAndKey(
                proposal.getExecutionId(), proposal.getProposalKey());
        return adoption != null ? adoption.getAction() : proposal.getConfirmStatus();
    }

    /** result_meta 文档级元数据（3.6.3 documentMeta，导入识别版本），无为 null */
    private AiTaskRespDTO.DocumentMeta documentMetaOf(AiTask task) {
        Map<String, Object> meta = task.getResultMeta();
        if (meta == null) {
            return null;
        }
        AiTaskRespDTO.DocumentMeta documentMeta = new AiTaskRespDTO.DocumentMeta();
        documentMeta.setDetectedVersion(asString(ResultMetaReader.read(meta, "detectedVersion")));
        documentMeta.setVersionEvidence(asString(ResultMetaReader.read(meta, "versionEvidence")));
        return documentMeta;
    }

    private AiTaskTraceEventRespDTO toEventResp(AiTaskTraceEvent event) {
        AiTaskTraceEventRespDTO resp = new AiTaskTraceEventRespDTO();
        resp.setSeq(event.getSeq());
        resp.setEventType(event.getEventType());
        resp.setSummary(event.getSummary());
        resp.setDetail(event.getDetail());
        resp.setCreatedAt(event.getCreatedAt());
        return resp;
    }

    private static AiTerminateReasonRespDTO terminateReason(Integer code, String msg) {
        return code == null ? null : new AiTerminateReasonRespDTO(code, msg);
    }

    // ---------- 定位与校验 ----------

    /**
     * 可见性（总册 3.6.3）：带项目上下文看本项目任务，否则只看本人提交的任务；越权按不存在处理。
     */
    private AiTask requireVisible(UUID taskId, LoginUser loginUser) {
        AiTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_NOT_FOUND);
        }
        UUID activeProjectId = loginUser.getActiveProjectId();
        boolean visible = Objects.equals(task.getSubmittedBy(), loginUser.getId())
                || (activeProjectId != null && activeProjectId.equals(task.getProjectId()));
        if (!visible) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_TASK_NOT_FOUND);
        }
        return task;
    }

    /** 执行定位（3.6.4 / 3.6.5）：不存在或不属该任务均按 1000018125 */
    private AiTaskExecution requireExecution(UUID taskId, UUID executionId) {
        AiTaskExecution execution = executionId == null ? null : executionMapper.selectById(executionId);
        if (execution == null || !taskId.equals(execution.getTaskId())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_EXECUTION_NOT_FOUND);
        }
        return execution;
    }

    /** 提案定位（3.6.3 / 3.6.5）：指定执行优先，缺省最新一次执行；缺失按 1000018112 */
    private AiTaskProposal locateProposal(AiTask task, UUID executionId, String proposalKey) {
        UUID targetId;
        if (executionId != null) {
            targetId = requireExecution(task.getId(), executionId).getId();
        } else {
            AiTaskExecution latest = executionMapper.selectLatestByTaskId(task.getId());
            targetId = latest == null ? null : latest.getId();
        }
        AiTaskProposal proposal = targetId == null || proposalKey == null ? null
                : proposalMapper.selectByExecutionAndKey(targetId, proposalKey);
        if (proposal == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.AI_PROPOSAL_NOT_FOUND);
        }
        return proposal;
    }

    private static boolean isTaskTerminal(String status) {
        return Constants.AiTaskFlowStatus.PROPOSALS_READY.equals(status)
                || Constants.AiTaskFlowStatus.CLOSED.equals(status)
                || Constants.AiTaskFlowStatus.ABORTED.equals(status);
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private List<Map<String, Object>> currentUiUnknownCaseIds(UUID executionId) {
        List<AiTaskTraceEvent> events = traceEventMapper.selectRecent(executionId, 200);
        for (AiTaskTraceEvent event : events) {
            if (event.getDetail() == null) {
                continue;
            }
            Object kind = event.getDetail().get("kind");
            if (!"ui_progress".equals(kind)) {
                continue;
            }
            Object status = event.getDetail().get("status");
            if (!"running".equals(status) && !"decomposed".equals(status)) {
                continue;
            }
            Object nodeId = event.getDetail().get("nodeId");
            if (nodeId == null) {
                return List.of();
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("snapshotNodeId", String.valueOf(nodeId));
            Object caseSort = event.getDetail().get("caseSort");
            if (caseSort instanceof Number number) {
                item.put("caseSort", number.intValue());
            }
            item.put("phase", "action");
            return List.of(item);
        }
        return List.of();
    }

    private record CreatedRun(AiTask task, AiTaskExecution execution) {
    }
}
