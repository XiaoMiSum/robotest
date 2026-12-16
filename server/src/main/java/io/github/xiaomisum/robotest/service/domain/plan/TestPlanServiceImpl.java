package io.github.xiaomisum.robotest.service.domain.plan;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.convert.TestPlanConvertMapper;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.model.dto.request.plan.TestPlanCasesUpdateReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.plan.TestPlanCreateReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.plan.TestPlanRecordReqDTO;
import io.github.xiaomisum.robotest.model.dto.request.plan.TestPlanUpdateReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.TestPlanListRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.TestPlanDetailRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.TestPlanSnapshotNodeRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.TestPlanProgressRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.TestPlanEnvironmentRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.PlannedCasesRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.requirement.RequirementRefRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.tcase.SnapshotModuleTreeRespDTO;
import io.github.xiaomisum.robotest.model.entity.admin.SysUser;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlan;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanModuleSnapshot;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import io.github.xiaomisum.robotest.model.entity.tcase.ProjectModule;
import io.github.xiaomisum.robotest.model.entity.workspace.Project;
import io.github.xiaomisum.robotest.model.entity.tcase.TestCaseDocument;
import io.github.xiaomisum.robotest.model.entity.tcase.TestCaseNode;
import io.github.xiaomisum.robotest.model.entity.requirement.Requirement;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanModuleSnapshotMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanNodeSnapshotMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanExecutionRecordMapper;
import io.github.xiaomisum.robotest.repository.tcase.ProjectModuleMapper;
import io.github.xiaomisum.robotest.repository.tcase.TestCaseDocumentMapper;
import io.github.xiaomisum.robotest.repository.tcase.TestCaseNodeMapper;
import io.github.xiaomisum.robotest.repository.requirement.RequirementMapper;
import io.github.xiaomisum.robotest.repository.workspace.ProjectMapper;
import io.github.xiaomisum.robotest.repository.workspace.WorkspaceUserMapper;
import io.github.xiaomisum.robotest.service.ai.ui.PlanSnapshotLock;
import io.github.xiaomisum.robotest.service.domain.tcasedoc.TestCaseRequirementService;
import io.github.xiaomisum.robotest.service.project.ProjectActivityService;
import io.github.xiaomisum.robotest.repository.admin.SysUserMapper;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;
import xyz.migoo.framework.common.pojo.PageParam;
import xyz.migoo.framework.common.pojo.PageResult;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class TestPlanServiceImpl implements TestPlanService {

    private static final Logger log = LoggerFactory.getLogger(TestPlanServiceImpl.class);

    @Resource
    private TestPlanMapper testPlanMapper;
    @Resource
    private FtEnvironmentMapper environmentMapper;
    @Resource
    private TestPlanModuleSnapshotMapper planModuleSnapshotMapper;
    @Resource
    private TestPlanNodeSnapshotMapper planNodeSnapshotMapper;
    @Resource
    private PlanSnapshotLock planSnapshotLock;
    @Resource
    private TestPlanExecutionRecordMapper planExecutionRecordMapper;
    @Resource
    private PlanExecutionRecordAppender planExecutionRecordAppender;
    @Resource
    private TestCaseDocumentMapper testCaseDocumentMapper;
    @Resource
    private ProjectModuleMapper projectModuleMapper;
    @Resource
    private TestCaseNodeMapper testCaseNodeMapper;
    @Resource
    private SysUserMapper userMapper;
    @Resource
    private RequirementMapper requirementMapper;
    @Resource
    private ProjectAccessGuard projectAccessGuard;
    @Resource
    private TestPlanConvertMapper testPlanConvertMapper;
    @Resource
    private ProjectActivityService projectActivityService;
    @Resource
    private TestCaseRequirementService testCaseRequirementService;
    @Resource
    private ProjectMapper projectMapper;
    @Resource
    private WorkspaceUserMapper workspaceUserMapper;
    // 自身代理：使 @Async 与 @Transactional 在内部调用时仍然生效，@Lazy 打破自注入循环
    @Lazy
    @Resource
    private TestPlanService self;

    @Override
    public PageResult<TestPlanListRespDTO> getPlanPage(UUID projectId, UUID userId, String status,
            String keyword, Integer pageNo, Integer pageSize) {
        projectAccessGuard.requireProjectMember(projectId, userId);
        PageResult<TestPlan> page = testPlanMapper.findPage(
                new PageParam() {{
                    setPageNo(pageNo);
                    setPageSize(pageSize);
                }}, projectId, keyword, status);

        // 列表展示进度/通过率：批量查本页全部关联用例快照，避免逐行 N+1
        List<UUID> planIds = page.getList().stream().map(TestPlan::getId).toList();
        Map<UUID, List<TestPlanNodeSnapshot>> snapshotsByPlan = planIds.isEmpty()
                ? Map.of()
                : planNodeSnapshotMapper.listAssociatedByPlanIds(planIds, Constants.NodeType.CASE)
                        .stream().collect(Collectors.groupingBy(TestPlanNodeSnapshot::getPlanId));

        Set<UUID> environmentIds = page.getList().stream().map(TestPlan::getEnvironmentId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, String> environmentNames = environmentIds.isEmpty() ? Collections.emptyMap()
                : environmentMapper.listByIds(environmentIds).stream()
                        .collect(Collectors.toMap(FtEnvironment::getId, FtEnvironment::getName, (a, b) -> a));

        // 关联需求数量同样批量回填，需求已删除时不计数
        Set<UUID> allRequirementIds = page.getList().stream()
                .flatMap(plan -> plan.getRequirementIds() == null
                        ? java.util.stream.Stream.<UUID>empty() : plan.getRequirementIds().stream())
                .collect(Collectors.toSet());
        Set<UUID> existingRequirementIds = allRequirementIds.isEmpty() ? Set.of()
                : requirementMapper.listByIds(allRequirementIds).stream()
                        .map(Requirement::getId)
                        .collect(Collectors.toSet());

        List<TestPlanListRespDTO> dtos = page.getList().stream().map(plan -> {
            TestPlanListRespDTO dto = new TestPlanListRespDTO();
            dto.setId(plan.getId());
            dto.setName(plan.getName());
            dto.setStatus(plan.getStatus());
            dto.setEnvironment(toEnvironmentInfo(plan.getEnvironmentId(),
                    environmentNames.get(plan.getEnvironmentId()), plan.getEnvironment()));
            dto.setStartTime(plan.getStartTime());
            dto.setEndTime(plan.getEndTime());
            dto.setCreatedAt(plan.getCreatedAt());

            if (plan.getExecutorId() != null) {
                SysUser executor = userMapper.selectById(plan.getExecutorId());
                if (executor != null) {
                    TestPlanListRespDTO.ExecutorInfo info = new TestPlanListRespDTO.ExecutorInfo();
                    info.setId(executor.getId());
                    info.setName(executor.getName());
                    dto.setExecutor(info);
                }
            }

            List<TestPlanNodeSnapshot> snapshots = snapshotsByPlan.getOrDefault(plan.getId(), List.of());
            long passed = snapshots.stream()
                    .filter(s -> Constants.ExecutionResult.PASS.equals(s.getLastResult())).count();
            long untested = snapshots.stream()
                    .filter(s -> s.getLastResult() == null
                            || Constants.ExecutionResult.UNTESTED.equals(s.getLastResult())).count();
            long total = snapshots.size();
            dto.setTotalAssociated(total);
            dto.setPassed(passed);
            dto.setProgressPercent(total > 0
                    ? Math.round((total - untested) * 10000.0 / total) / 100.0
                    : 0.0);
            dto.setPassRate(total > 0
                    ? Math.round(passed * 10000.0 / total) / 100.0
                    : 0.0);
            dto.setRequirementCount(plan.getRequirementIds() == null ? 0
                    : plan.getRequirementIds().stream().filter(existingRequirementIds::contains).count());
            return dto;
        }).collect(Collectors.toList());

        return new PageResult<>(dtos, page.getTotal());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TestPlanDetailRespDTO createPlan(UUID projectId, UUID userId,
            TestPlanCreateReqDTO reqDTO) {
        projectAccessGuard.requireProjectMember(projectId, userId);
        List<UUID> requirementIds = normalizeRequirementIds(reqDTO.getRequirementIds());
        List<TestPlanCreateReqDTO.SelectedNode> selectedNodes = mergeSelectedNodes(
                reqDTO.getSelectedNodes(),
                testCaseRequirementService.resolvePlannedCases(projectId, requirementIds));

        validateEnvironment(projectId, reqDTO.getEnvironmentId());
        TestPlan plan = testPlanConvertMapper.toEntity(reqDTO);
        plan.setProjectId(projectId);
        plan.setRequirementIds(requirementIds);
        plan.setStatus(Constants.Status.NEW);
        plan.setSnapshotSyncedAt(LocalDateTime.now());
        testPlanMapper.insert(plan);

        generateSnapshots(plan.getId(), selectedNodes);
        projectActivityService.record(projectId, userId, "TEST_PLAN", plan.getId(),
                plan.getName(), "PLAN_CREATED", "创建测试计划「" + plan.getName() + "」");

        return convertToDetailDTO(plan);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TestPlanDetailRespDTO updatePlan(UUID projectId, UUID planId, UUID userId, TestPlanUpdateReqDTO reqDTO) {
        TestPlan plan = requirePlan(projectId, planId, userId);
        requireNotBlocked(plan);
        if (!Constants.Status.NEW.equals(plan.getStatus())
                && !Constants.Status.IN_PROGRESS.equals(plan.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.TEST_PLAN_FINISHED);
        }

        List<UUID> currentRequirementIds = normalizeRequirementIds(plan.getRequirementIds());
        List<UUID> nextRequirementIds = currentRequirementIds;
        if (reqDTO.getRequirementIds() != null) {
            nextRequirementIds = normalizeRequirementIds(reqDTO.getRequirementIds());
            validateRequirementIds(projectId, nextRequirementIds);
        }
        if (reqDTO.getExecutorId() != null) {
            validateWorkspaceMember(projectId, reqDTO.getExecutorId());
        }
        boolean requirementChanged = reqDTO.getRequirementIds() != null
                && !new HashSet<>(currentRequirementIds).equals(new HashSet<>(nextRequirementIds));
        boolean shouldReplan = requirementChanged && Boolean.TRUE.equals(reqDTO.getReplan());

        TestPlan update = new TestPlan();
        update.setId(planId);
        if (reqDTO.getName() != null) {
            update.setName(reqDTO.getName());
            plan.setName(reqDTO.getName());
        }
        if (reqDTO.getDescription() != null) {
            update.setDescription(reqDTO.getDescription());
            plan.setDescription(reqDTO.getDescription());
        }
        if (reqDTO.getExecutorId() != null) {
            update.setExecutorId(reqDTO.getExecutorId());
            plan.setExecutorId(reqDTO.getExecutorId());
        }
        if (reqDTO.getStartTime() != null) {
            update.setStartTime(reqDTO.getStartTime());
            plan.setStartTime(reqDTO.getStartTime());
        }
        if (reqDTO.getEndTime() != null) {
            update.setEndTime(reqDTO.getEndTime());
            plan.setEndTime(reqDTO.getEndTime());
        }
        if (reqDTO.getEnvironmentId() != null) {
            validateEnvironment(projectId, reqDTO.getEnvironmentId());
            update.setEnvironmentId(reqDTO.getEnvironmentId());
            plan.setEnvironmentId(reqDTO.getEnvironmentId());
        }
        if (reqDTO.getRequirementIds() != null) {
            update.setRequirementIds(nextRequirementIds);
            plan.setRequirementIds(nextRequirementIds);
        }
        testPlanMapper.updateById(update);
        if (shouldReplan) {
            triggerReplan(projectId, planId);
        }
        return convertToDetailDTO(plan);
    }

    private void validateRequirementIds(UUID projectId, List<UUID> requirementIds) {
        if (requirementIds.isEmpty()) {
            return;
        }
        Set<UUID> validIds = requirementMapper.listByIds(requirementIds).stream()
                .filter(requirement -> projectId.equals(requirement.getProjectId()))
                .map(Requirement::getId)
                .collect(Collectors.toSet());
        if (!validIds.containsAll(requirementIds)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.REQUIREMENT_NOT_FOUND);
        }
    }

    private void validateEnvironment(UUID projectId, UUID environmentId) {
        if (environmentId == null) {
            return;
        }
        if (environmentMapper.findByProjectIdAndId(projectId, environmentId) == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ENV_NOT_IN_PROJECT);
        }
    }

    private TestPlanEnvironmentRespDTO toEnvironmentInfo(UUID environmentId, String environmentName,
            String legacyEnvironmentText) {
        TestPlanEnvironmentRespDTO dto = new TestPlanEnvironmentRespDTO();
        dto.setEnvironmentId(environmentId);
        dto.setEnvironmentName(environmentName);
        dto.setLegacyEnvironmentText(legacyEnvironmentText);
        return dto;
    }

    private void validateWorkspaceMember(UUID projectId, UUID memberId) {
        Project project = projectMapper.selectById(projectId);
        if (project == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.PROJECT_NOT_FOUND);
        }
        if (workspaceUserMapper.findByWorkspaceIdAndUserId(project.getWorkspaceId(), memberId) == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.NO_PERMISSION);
        }
    }

    private void triggerReplan(UUID projectId, UUID planId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            self.runReplanAsync(projectId, planId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                self.runReplanAsync(projectId, planId);
            }
        });
    }

    @Override
    @Async
    public void runReplanAsync(UUID projectId, UUID planId) {
        try {
            self.executeReplan(projectId, planId);
        } catch (Exception e) {
            log.warn("计划用例重规划失败：planId={}", planId, e);
        }
    }

    private List<UUID> normalizeRequirementIds(List<UUID> requirementIds) {
        return requirementIds == null ? List.of()
                : requirementIds.stream().filter(Objects::nonNull).distinct().toList();
    }

    /** 需求关联用例先入，显式选中的用例补充，按文档合并去重 */
    private List<TestPlanCreateReqDTO.SelectedNode> mergeSelectedNodes(
            List<TestPlanCreateReqDTO.SelectedNode> explicit, Map<UUID, Set<UUID>> resolved) {
        Map<UUID, Set<UUID>> merged = new LinkedHashMap<>();
        resolved.forEach((documentId, caseIds) ->
                merged.computeIfAbsent(documentId, key -> new LinkedHashSet<>()).addAll(caseIds));
        if (explicit != null) {
            for (TestPlanCreateReqDTO.SelectedNode node : explicit) {
                if (node == null || node.getDocumentId() == null || node.getCaseIds() == null) {
                    continue;
                }
                merged.computeIfAbsent(node.getDocumentId(), key -> new LinkedHashSet<>())
                        .addAll(node.getCaseIds().stream().filter(Objects::nonNull).toList());
            }
        }
        return merged.entrySet().stream().filter(entry -> !entry.getValue().isEmpty()).map(entry -> {
            TestPlanCreateReqDTO.SelectedNode node = new TestPlanCreateReqDTO.SelectedNode();
            node.setDocumentId(entry.getKey());
            node.setCaseIds(new ArrayList<>(entry.getValue()));
            return node;
        }).toList();
    }

    /**
     * 按路径 ID 载入计划（backlog SEC-014）：计划归属必须等于 X-Active-Project 活动项目，
     * 跨项目按不存在处理，不泄露计划存在性；随后做工作空间成员校验。
     */
    private TestPlan requirePlan(UUID projectId, UUID planId, UUID userId) {
        TestPlan plan = testPlanMapper.selectById(planId);
        if (plan == null || !plan.getProjectId().equals(projectId)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.TEST_PLAN_NOT_FOUND);
        }
        projectAccessGuard.requireProjectMember(plan.getProjectId(), userId);
        return plan;
    }

    // 阻塞是执行期暂停态，先于「未结束」判断给出更精确的语义错误（1000011025 而非 1000011027）
    private void requireNotBlocked(TestPlan plan) {
        if (Constants.Status.BLOCKED.equals(plan.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.PLAN_IS_BLOCKED);
        }
    }

    @Override
    public TestPlanDetailRespDTO getPlanDetail(UUID projectId, UUID planId, UUID userId) {
        TestPlan plan = requirePlan(projectId, planId, userId);
        return convertToDetailDTO(plan);
    }

    @Override
    public List<TestPlanSnapshotNodeRespDTO> getPlanSnapshotTree(UUID projectId, UUID planId, UUID documentId,
            UUID userId) {
        TestPlan plan = requirePlan(projectId, planId, userId);

        List<TestPlanNodeSnapshot> allNodes = planNodeSnapshotMapper.listByPlanIdAndDocumentId(planId, documentId);
        List<TestPlanSnapshotNodeRespDTO> dtos = allNodes.stream()
                .map(this::convertToSnapshotNodeDTO)
                .collect(Collectors.toList());

        return pruneSnapshotTree(dtos);
    }

    @Override
    public List<SnapshotModuleTreeRespDTO> getPlanModuleTree(UUID projectId, UUID planId, UUID userId) {
        TestPlan plan = requirePlan(projectId, planId, userId);

        List<TestPlanModuleSnapshot> modules = planModuleSnapshotMapper.listSortedByPlanId(planId);

        List<SnapshotModuleTreeRespDTO> dtos = modules.stream().map(m -> {
            SnapshotModuleTreeRespDTO dto = new SnapshotModuleTreeRespDTO();
            dto.setId(m.getId());
            dto.setParentId(m.getParentId());
            dto.setName(m.getName());
            dto.setType(m.getType());
            dto.setSortOrder(m.getSortOrder());
            return dto;
        }).collect(Collectors.toList());

        return buildModuleTree(dtos);
    }

    private List<SnapshotModuleTreeRespDTO> buildModuleTree(List<SnapshotModuleTreeRespDTO> nodes) {
        Map<String, List<SnapshotModuleTreeRespDTO>> parentMap = nodes.stream()
                .collect(Collectors.groupingBy(
                        n -> n.getParentId() != null ? n.getParentId().toString() : Constants.Tree.ROOT_KEY));
        List<SnapshotModuleTreeRespDTO> roots = parentMap.getOrDefault(Constants.Tree.ROOT_KEY, new ArrayList<>());
        roots.forEach(root -> fillModuleChildren(root, parentMap));
        return roots;
    }

    private void fillModuleChildren(SnapshotModuleTreeRespDTO node,
            Map<String, List<SnapshotModuleTreeRespDTO>> parentMap) {
        List<SnapshotModuleTreeRespDTO> children = parentMap.getOrDefault(node.getId().toString(), new ArrayList<>());
        node.setChildren(children);
        children.forEach(child -> fillModuleChildren(child, parentMap));
    }

    @Override
    public List<PlannedCasesRespDTO> getPlanPlannedCases(UUID projectId, UUID planId, UUID userId) {
        TestPlan plan = requirePlan(projectId, planId, userId);

        List<PlannedCasesRespDTO> result = new ArrayList<>();
        for (TestPlanModuleSnapshot docSnap : selectDocumentSnapshots(planId)) {
            List<UUID> caseIds = planNodeSnapshotMapper.listAssociatedByPlanIdAndDocumentId(planId, docSnap.getId())
                    .stream()
                    .map(TestPlanNodeSnapshot::getOriginalNodeId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
            if (caseIds.isEmpty()) {
                continue;
            }
            PlannedCasesRespDTO dto = new PlannedCasesRespDTO();
            dto.setDocumentId(docSnap.getOriginalModuleId());
            dto.setCaseIds(caseIds);
            result.add(dto);
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updatePlanCases(UUID projectId, UUID planId, UUID userId, TestPlanCasesUpdateReqDTO reqDTO) {
        // 与 UI 批次快照版本复核共用同一把锁：防止提交重算后新插入的快照节点漏读
        planSnapshotLock.lock(planId);
        TestPlan plan = requirePlan(projectId, planId, userId);
        requireNotBlocked(plan);
        // 未结束（待开始/进行中）才允许调整规划
        if (!Constants.Status.NEW.equals(plan.getStatus())
                && !Constants.Status.IN_PROGRESS.equals(plan.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.TEST_PLAN_FINISHED);
        }

        applyCaseUpdate(plan, reqDTO.getSelectedNodes());
        markSnapshotSynced(planId);
        projectActivityService.record(plan.getProjectId(), userId, "TEST_PLAN", planId,
                plan.getName(), "PLAN_CASES_UPDATED", "调整测试计划「" + plan.getName() + "」的用例");
    }

    private void applyCaseUpdate(TestPlan plan, List<TestPlanCreateReqDTO.SelectedNode> selectedNodes) {
        UUID planId = plan.getId();
        // 批量校验选中文档：一次 IN 查询替代逐条 selectById，避免 N+1
        Set<UUID> selectedDocIds = selectedNodes.stream()
                .map(TestPlanCreateReqDTO.SelectedNode::getDocumentId)
                .collect(Collectors.toSet());
        Map<UUID, TestCaseDocument> docsById = testCaseDocumentMapper.listByIds(selectedDocIds).stream()
                .collect(Collectors.toMap(TestCaseDocument::getId, m -> m));

        Map<UUID, Set<UUID>> newSelection = new LinkedHashMap<>();
        for (TestPlanCreateReqDTO.SelectedNode sn : selectedNodes) {
            TestCaseDocument doc = docsById.get(sn.getDocumentId());
            if (doc == null || !doc.getProjectId().equals(plan.getProjectId())) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.TEST_CASE_DOCUMENT_NOT_FOUND);
            }
            newSelection.put(sn.getDocumentId(), new HashSet<>(sn.getCaseIds()));
        }

        Map<UUID, TestPlanModuleSnapshot> existingDocs = selectDocumentSnapshots(planId).stream()
                .collect(Collectors.toMap(TestPlanModuleSnapshot::getOriginalModuleId, m -> m));

        // 1. 移除文档：删节点快照与文档快照（执行记录保留作审计），再清理空目录快照
        for (Map.Entry<UUID, TestPlanModuleSnapshot> entry : existingDocs.entrySet()) {
            if (newSelection.containsKey(entry.getKey())) {
                continue;
            }
            planNodeSnapshotMapper.deleteByPlanIdAndDocumentId(planId, entry.getValue().getId());
            planModuleSnapshotMapper.deleteById(entry.getValue().getId());
        }
        pruneEmptyDirectorySnapshots(planId);

        // 2. 新增文档：复用创建时的快照生成（内部已预置库中已有模块，不会重复复制目录）
        List<TestPlanCreateReqDTO.SelectedNode> added = selectedNodes.stream()
                .filter(sn -> !existingDocs.containsKey(sn.getDocumentId()))
                .collect(Collectors.toList());
        if (!added.isEmpty()) {
            generateSnapshots(planId, added);
        }

        // 3. 保留文档：补全快照后新增的节点，并按新选择重刷关联标记
        for (Map.Entry<UUID, Set<UUID>> entry : newSelection.entrySet()) {
            TestPlanModuleSnapshot docSnap = existingDocs.get(entry.getKey());
            if (docSnap != null) {
                refreshDocumentSnapshot(planId, docSnap, entry.getValue());
            }
        }
    }

    // 快照结构调整后回写同步时间，供执行顺序推荐判断快照新鲜度；载体只携带该字段（C9）
    private void markSnapshotSynced(UUID planId) {
        TestPlan planUpdate = new TestPlan();
        planUpdate.setId(planId);
        planUpdate.setSnapshotSyncedAt(LocalDateTime.now());
        testPlanMapper.updateById(planUpdate);
    }

    private List<TestPlanModuleSnapshot> selectDocumentSnapshots(UUID planId) {
        return planModuleSnapshotMapper.listByPlanIdAndType(planId, Constants.ModuleType.DOCUMENT);
    }

    // 移除文档后其祖先目录可能不再挂任何快照，自底向上循环清理，避免快照树残留空目录
    private void pruneEmptyDirectorySnapshots(UUID planId) {
        boolean removed = true;
        while (removed) {
            removed = false;
            List<TestPlanModuleSnapshot> all = planModuleSnapshotMapper.listByPlanId(planId);
            Set<UUID> referencedParents = all.stream()
                    .map(TestPlanModuleSnapshot::getParentId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            for (TestPlanModuleSnapshot snap : all) {
                if (Constants.ModuleType.DIRECTORY.equals(snap.getType())
                        && !referencedParents.contains(snap.getId())) {
                    planModuleSnapshotMapper.deleteById(snap.getId());
                    removed = true;
                }
            }
        }
    }

    // 补全快照缺失节点（快照后新建的用例，sync 只更新不新增）并重刷 isAssociated
    private void refreshDocumentSnapshot(UUID planId, TestPlanModuleSnapshot docSnap, Set<UUID> caseIds) {
        Map<UUID, TestPlanNodeSnapshot> snapByOriginal = planNodeSnapshotMapper.listByPlanIdAndDocumentId(planId, docSnap.getId())
                .stream()
                .filter(s -> s.getOriginalNodeId() != null)
                .collect(Collectors.toMap(TestPlanNodeSnapshot::getOriginalNodeId, s -> s, (a, b) -> a));

        Map<UUID, TestCaseNode> currentById = testCaseNodeMapper.listByDocumentId(docSnap.getOriginalModuleId())
                .stream()
                .collect(Collectors.toMap(TestCaseNode::getId, n -> n));

        for (TestCaseNode node : currentById.values()) {
            ensureNodeSnapshot(planId, docSnap.getId(), node, currentById, snapByOriginal, caseIds);
        }

        for (TestPlanNodeSnapshot snap : snapByOriginal.values()) {
            boolean associated = caseIds.contains(snap.getOriginalNodeId());
            if (!Objects.equals(associated, snap.getIsAssociated())) {
                // 仅回写关联标记，避免整行覆盖并发产生的执行结果
                TestPlanNodeSnapshot snapUpdate = new TestPlanNodeSnapshot();
                snapUpdate.setId(snap.getId());
                snapUpdate.setIsAssociated(associated);
                planNodeSnapshotMapper.updateById(snapUpdate);
            }
        }
    }

    // 递归保证父链先于子节点入快照（库返回顺序任意，逆序插入会产生父映射落空的孤儿根），返回该节点的快照 ID
    private UUID ensureNodeSnapshot(UUID planId, UUID docSnapshotId, TestCaseNode node,
            Map<UUID, TestCaseNode> currentById,
            Map<UUID, TestPlanNodeSnapshot> snapByOriginal,
            Set<UUID> associatedCaseIds) {
        TestPlanNodeSnapshot existing = snapByOriginal.get(node.getId());
        if (existing != null) {
            return existing.getId();
        }
        UUID parentSnapshotId = null;
        if (node.getParentId() != null) {
            TestCaseNode parent = currentById.get(node.getParentId());
            if (parent != null) {
                parentSnapshotId = ensureNodeSnapshot(planId, docSnapshotId, parent, currentById, snapByOriginal,
                        associatedCaseIds);
            }
        }
        TestPlanNodeSnapshot snapshot = new TestPlanNodeSnapshot();
        snapshot.setPlanId(planId);
        snapshot.setOriginalNodeId(node.getId());
        snapshot.setDocumentSnapshotId(docSnapshotId);
        snapshot.setParentId(parentSnapshotId);
        snapshot.setTitle(node.getTitle());
        snapshot.setType(node.getType());
        snapshot.setPriority(node.getPriority());
        snapshot.setIsAssociated(associatedCaseIds.contains(node.getId()));
        snapshot.setLastResult(Constants.ExecutionResult.UNTESTED);
        snapshot.setSortOrder(node.getSortOrder());
        snapshot.setAiGenerated(node.getAiGenerated());
        planNodeSnapshotMapper.insert(snapshot);
        snapByOriginal.put(node.getId(), snapshot);
        return snapshot.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submitExecutionRecord(UUID projectId, UUID planId, UUID userId,
            TestPlanRecordReqDTO reqDTO) {
        // 计划状态必须在锁内读取：与追加执行记录、计划状态迁移共用同一把锁，避免与结束状态竞争
        planSnapshotLock.lock(planId);
        TestPlan plan = requirePlan(projectId, planId, userId);
        requireNotBlocked(plan);

        TestPlanNodeSnapshot snapshotNode = planNodeSnapshotMapper.selectById(
                reqDTO.getSnapshotNodeId());
        if (snapshotNode == null || !snapshotNode.getPlanId().equals(planId)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.TEST_CASE_NODE_NOT_FOUND);
        }
        if (!Boolean.TRUE.equals(snapshotNode.getIsAssociated())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.ONLY_ASSOCIATED_CASE_CAN_MARK_PLAN);
        }
        if (!Constants.NodeType.CASE.equals(snapshotNode.getType())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.ONLY_ASSOCIATED_CASE_CAN_MARK_PLAN);
        }

        String result = reqDTO.getResult();
        if (Constants.ExecutionResult.SKIPPED.equals(result)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_SKIPPED_MANUAL_REJECTED);
        }
        if (!Constants.ExecutionResult.PASS.equals(result) && !Constants.ExecutionResult.FAIL.equals(result)
                && !Constants.ExecutionResult.BLOCK.equals(result)
                && !Constants.ExecutionResult.UNTESTED.equals(result)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.VALIDATION_FAILED);
        }

        // 人工与 AI 共用追加入口：锁内追加、从最新有效记录派生快照状态，不覆盖历史判定
        if (planExecutionRecordAppender.append(new PlanExecutionRecordAppender.Command(planId,
                reqDTO.getSnapshotNodeId(), userId, null, Constants.ExecutionRecordSource.MANUAL,
                result, reqDTO.getNote(), null)) != PlanExecutionRecordAppender.AppendResult.APPENDED) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.TEST_CASE_NODE_NOT_FOUND);
        }

        // 需求：标记执行结果后待开始计划自动转入进行中（已取代单独的开始执行操作）
        boolean started = false;
        if (Constants.Status.NEW.equals(plan.getStatus())) {
            TestPlan planUpdate = new TestPlan();
            planUpdate.setId(plan.getId());
            planUpdate.setStatus(Constants.Status.IN_PROGRESS);
            testPlanMapper.updateById(planUpdate);
            started = true;
        }

        if (started) {
            projectActivityService.record(plan.getProjectId(), userId, "TEST_PLAN", planId,
                    plan.getName(), "PLAN_STARTED", "开始执行测试计划「" + plan.getName() + "」");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void startPlanForAiExecution(UUID projectId, UUID planId, UUID userId) {
        // 批次创建已持有计划锁，此处同事务重入；锁内复核状态，避免预检后被阻塞或关闭
        planSnapshotLock.lock(planId);
        TestPlan plan = requirePlan(projectId, planId, userId);
        if (Constants.Status.IN_PROGRESS.equals(plan.getStatus())) {
            return;
        }
        // 已完成计划再次发起即回退进行中：允许重跑已执行用例，统计按最新判定聚合
        if (!Constants.Status.NEW.equals(plan.getStatus())
                && !Constants.Status.COMPLETED.equals(plan.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PLAN_STATUS_NOT_ALLOWED);
        }
        TestPlan update = new TestPlan();
        update.setId(planId);
        update.setStatus(Constants.Status.IN_PROGRESS);
        testPlanMapper.updateById(update);
        projectActivityService.record(plan.getProjectId(), userId, "TEST_PLAN", planId,
                plan.getName(), "PLAN_STARTED", "开始执行测试计划「" + plan.getName() + "」");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void syncPlan(UUID projectId, UUID planId, UUID userId) {
        // 与 UI 批次快照版本复核共用同一把锁：防止提交重算后新插入的快照节点漏读
        planSnapshotLock.lock(planId);
        TestPlan plan = requirePlan(projectId, planId, userId);
        requireNotBlocked(plan);
        // 已结束的计划快照已定格，不再允许同步；待开始/进行中均允许
        if (!Constants.Status.NEW.equals(plan.getStatus())
                && !Constants.Status.IN_PROGRESS.equals(plan.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.TEST_PLAN_FINISHED);
        }

        List<TestPlanNodeSnapshot> snapshotNodes = planNodeSnapshotMapper.listByPlanId(planId);

        // 1. 同步模块快照：名称、排序与原始模块保持一致；已删除的模块移除快照
        List<TestPlanModuleSnapshot> snapshotModules = planModuleSnapshotMapper.listByPlanId(planId);

        Set<UUID> validModuleSnapshotIds = new HashSet<>();
        for (TestPlanModuleSnapshot moduleSnap : snapshotModules) {
            if (moduleSnap.getOriginalModuleId() == null) {
                validModuleSnapshotIds.add(moduleSnap.getId());
                continue;
            }
            // 根据快照类型查不同表：document→ft_case_document, directory→project_module
            String name = null;
            Integer sortOrder = null;
            Boolean isDeleted = null;
            if (Constants.ModuleType.DOCUMENT.equals(moduleSnap.getType())) {
                TestCaseDocument doc = testCaseDocumentMapper.selectById(moduleSnap.getOriginalModuleId());
                if (doc != null) {
                    name = doc.getName();
                    sortOrder = doc.getSortOrder();
                    isDeleted = doc.getIsDeleted();
                }
            } else {
                ProjectModule mod = projectModuleMapper.selectById(moduleSnap.getOriginalModuleId());
                if (mod != null) {
                    name = mod.getName();
                    sortOrder = mod.getSortOrder();
                    isDeleted = mod.getIsDeleted();
                }
            }
            if (name == null || Boolean.TRUE.equals(isDeleted)) {
                // 原始模块已删除，移除对应的模块快照和节点快照
                planModuleSnapshotMapper.deleteById(moduleSnap.getId());
                // 移除属于该模块快照的节点快照
                for (TestPlanNodeSnapshot nodeSnap : snapshotNodes) {
                    if (moduleSnap.getId().equals(nodeSnap.getDocumentSnapshotId())) {
                        planNodeSnapshotMapper.deleteById(nodeSnap.getId());
                    }
                }
            } else {
                // 原始模块仍存在，同步名称和排序；载体只携带同步字段，避免整行覆盖并发变更
                TestPlanModuleSnapshot moduleUpdate = new TestPlanModuleSnapshot();
                moduleUpdate.setId(moduleSnap.getId());
                moduleUpdate.setName(name);
                moduleUpdate.setSortOrder(sortOrder);
                planModuleSnapshotMapper.updateById(moduleUpdate);
                validModuleSnapshotIds.add(moduleSnap.getId());
            }
        }

        // 批量加载快照引用的原始节点，避免循环内逐条 selectById（N+1）
        Map<UUID, TestCaseNode> originalNodesById = testCaseNodeMapper
                .listByIds(snapshotNodes.stream()
                        .map(TestPlanNodeSnapshot::getOriginalNodeId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(TestCaseNode::getId, n -> n));

        // 2. 同步节点快照：标题、类型、优先级与原始节点保持一致；排序不覆盖，保留采纳 / 人工调整的稳定顺序；已删除的节点标记 isDeleted
        for (TestPlanNodeSnapshot snapshot : snapshotNodes) {
            if (snapshot.getOriginalNodeId() == null) {
                continue;
            }
            // 如果所属模块快照已被删除，跳过
            if (snapshot.getDocumentSnapshotId() != null
                    && !validModuleSnapshotIds.contains(snapshot.getDocumentSnapshotId())) {
                continue;
            }
            TestCaseNode currentNode = originalNodesById.get(snapshot.getOriginalNodeId());
            // 载体只携带同步字段，避免整行覆盖并发写入的执行结果
            TestPlanNodeSnapshot nodeUpdate = new TestPlanNodeSnapshot();
            nodeUpdate.setId(snapshot.getId());
            if (currentNode == null || currentNode.getIsDeleted()) {
                nodeUpdate.setIsDeleted(true);
            } else {
                nodeUpdate.setTitle(currentNode.getTitle());
                nodeUpdate.setType(currentNode.getType());
                nodeUpdate.setPriority(currentNode.getPriority());
                nodeUpdate.setAiGenerated(currentNode.getAiGenerated());
            }
            planNodeSnapshotMapper.updateById(nodeUpdate);
        }

        markSnapshotSynced(planId);
    }

    @Override
    public TestPlanProgressRespDTO getPlanProgress(UUID projectId, UUID planId, UUID userId) {
        TestPlan plan = requirePlan(projectId, planId, userId);

        List<TestPlanNodeSnapshot> snapshots = planNodeSnapshotMapper.listAssociatedByPlanId(planId, Constants.NodeType.CASE);

        TestPlanProgressRespDTO dto = new TestPlanProgressRespDTO();
        dto.setTotalAssociated(snapshots.size());

        long passed = 0, failed = 0, blocked = 0, untested = 0, skipped = 0;
        for (TestPlanNodeSnapshot snap : snapshots) {
            String result = snap.getLastResult();
            if (result == null || Constants.ExecutionResult.UNTESTED.equals(result)) {
                untested++;
            } else {
                switch (result) {
                    case Constants.ExecutionResult.PASS -> passed++;
                    case Constants.ExecutionResult.FAIL -> failed++;
                    // 历史脏数据兼容：旧统计误用 blocked，前端一贯发 block
                    case Constants.ExecutionResult.BLOCK, "blocked" -> blocked++;
                    case Constants.ExecutionResult.SKIPPED -> skipped++;
                    default -> untested++;
                }
            }
        }
        dto.setPassed(passed);
        dto.setFailed(failed);
        dto.setBlocked(blocked);
        dto.setUntested(untested);
        dto.setSkipped(skipped);

        long total = dto.getTotalAssociated();
        dto.setProgressPercent(total > 0
                ? Math.round((total - untested) * 10000.0 / total) / 100.0
                : 0.0);

        return dto;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void completePlan(UUID projectId, UUID planId, UUID userId) {
        // 结束态与执行记录追加同锁：锁内读状态后才允许迁移，杜绝交错写入
        planSnapshotLock.lock(planId);
        TestPlan plan = requirePlan(projectId, planId, userId);
        requireNotBlocked(plan);
        TestPlan update = new TestPlan();
        update.setId(planId);
        update.setStatus(Constants.Status.COMPLETED);
        testPlanMapper.updateById(update);
        projectActivityService.record(plan.getProjectId(), userId, "TEST_PLAN", planId,
                plan.getName(), "PLAN_COMPLETED", "完成测试计划「" + plan.getName() + "」");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void blockPlan(UUID projectId, UUID planId, UUID userId) {
        planSnapshotLock.lock(planId);
        TestPlan plan = requirePlan(projectId, planId, userId);
        if (!Constants.Status.NEW.equals(plan.getStatus())
                && !Constants.Status.IN_PROGRESS.equals(plan.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.PLAN_ONLY_ACTIVE_CAN_BLOCK);
        }
        // 部分更新：更新载体只携带本次变更字段（C11）
        TestPlan update = new TestPlan();
        update.setId(planId);
        update.setStatus(Constants.Status.BLOCKED);
        testPlanMapper.updateById(update);
        projectActivityService.record(plan.getProjectId(), userId, "TEST_PLAN", planId,
                plan.getName(), "PLAN_BLOCKED", "阻塞测试计划「" + plan.getName() + "」");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void resumePlan(UUID projectId, UUID planId, UUID userId) {
        planSnapshotLock.lock(planId);
        TestPlan plan = requirePlan(projectId, planId, userId);
        if (!Constants.Status.BLOCKED.equals(plan.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.PLAN_ONLY_BLOCKED_CAN_RESUME);
        }
        // 恢复回执行中而非新建：阻塞只是暂停，已产生的进度保留
        TestPlan update = new TestPlan();
        update.setId(planId);
        update.setStatus(Constants.Status.IN_PROGRESS);
        testPlanMapper.updateById(update);
        projectActivityService.record(plan.getProjectId(), userId, "TEST_PLAN", planId,
                plan.getName(), "PLAN_RESUMED", "恢复测试计划「" + plan.getName() + "」");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deletePlan(UUID projectId, UUID planId, UUID userId) {
        // 删除会清空快照结构，与 UI 批次版本复核共用计划级事务锁
        planSnapshotLock.lock(planId);
        TestPlan plan = requirePlan(projectId, planId, userId);
        if (!userId.equals(plan.getExecutorId())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.NO_PERMISSION);
        }
        // 无物理外键，需显式级联删除快照与执行记录
        planExecutionRecordMapper.deleteByPlanId(planId);
        planNodeSnapshotMapper.deleteByPlanId(planId);
        planModuleSnapshotMapper.deleteByPlanId(planId);
        testPlanMapper.deleteById(planId);
        projectActivityService.record(plan.getProjectId(), userId, "TEST_PLAN", planId,
                plan.getName(), "PLAN_DELETED", "删除测试计划「" + plan.getName() + "」");
    }

    private void generateSnapshots(UUID planId, List<TestPlanCreateReqDTO.SelectedNode> selectedNodes) {
        Map<UUID, Set<UUID>> docCaseMap = new LinkedHashMap<>();
        for (TestPlanCreateReqDTO.SelectedNode sn : selectedNodes) {
            docCaseMap.put(sn.getDocumentId(), new HashSet<>(sn.getCaseIds()));
        }

        Set<UUID> copiedModuleIds = planModuleSnapshotMapper.listByPlanId(planId)
                .stream()
                .map(TestPlanModuleSnapshot::getOriginalModuleId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));

        for (Map.Entry<UUID, Set<UUID>> entry : docCaseMap.entrySet()) {
            UUID documentId = entry.getKey();

            List<UUID> modulePath = getModulePath(documentId);
            for (UUID moduleId : modulePath) {
                if (copiedModuleIds.contains(moduleId)) {
                    continue;
                }
                copiedModuleIds.add(moduleId);

                // 根据路径节点类型查不同表：document→ft_case_document, directory→project_module
                String name = null;
                UUID parentId = null;
                Integer sortOrder = null;
                String type = null;
                TestCaseDocument doc = testCaseDocumentMapper.selectById(moduleId);
                if (doc != null) {
                    name = doc.getName();
                    parentId = doc.getModuleId();
                    sortOrder = doc.getSortOrder();
                    type = Constants.ModuleType.DOCUMENT;
                } else {
                    ProjectModule mod = projectModuleMapper.selectById(moduleId);
                    if (mod != null) {
                        name = mod.getName();
                        parentId = mod.getParentId();
                        sortOrder = mod.getSortOrder();
                        type = Constants.ModuleType.DIRECTORY;
                    }
                }
                if (name == null) {
                    continue;
                }
                TestPlanModuleSnapshot snapshot = new TestPlanModuleSnapshot();
                snapshot.setPlanId(planId);
                snapshot.setOriginalModuleId(moduleId);
                snapshot.setParentId(findCopiedModuleParentId(parentId, planId));
                snapshot.setName(name);
                snapshot.setType(type);
                snapshot.setSortOrder(sortOrder);
                planModuleSnapshotMapper.insert(snapshot);
            }

            List<TestCaseNode> docNodes = testCaseNodeMapper.listByDocumentId(documentId);

            UUID snapshotDocId = findSnapshotModuleId(documentId, planId);
            Set<UUID> caseIds = entry.getValue();

            // 递归插入保证父先于子，避免库返回顺序导致父映射落空
            Map<UUID, TestCaseNode> currentById = docNodes.stream()
                    .collect(Collectors.toMap(TestCaseNode::getId, n -> n));
            Map<UUID, TestPlanNodeSnapshot> snapByOriginal = new HashMap<>();
            for (TestCaseNode node : docNodes) {
                ensureNodeSnapshot(planId, snapshotDocId, node, currentById, snapByOriginal, caseIds);
            }
        }
    }

    private List<UUID> getModulePath(UUID documentId) {
        List<UUID> path = new ArrayList<>();
        UUID currentId = documentId;
        while (currentId != null) {
            path.add(0, currentId);
            // 尝试 project_module（目录节点）
            ProjectModule module = projectModuleMapper.selectById(currentId);
            if (module != null) {
                currentId = module.getParentId();
                continue;
            }
            // 尝试 ft_case_document（文档节点，叶子节点）
            TestCaseDocument doc = testCaseDocumentMapper.selectById(currentId);
            currentId = doc != null ? doc.getModuleId() : null;
        }
        return path;
    }

    private UUID findCopiedModuleParentId(UUID originalParentId, UUID planId) {
        if (originalParentId == null) {
            return null;
        }
        TestPlanModuleSnapshot snapshot = planModuleSnapshotMapper.findByPlanIdAndOriginalModuleId(planId, originalParentId);
        return snapshot != null ? snapshot.getId() : null;
    }

    private UUID findSnapshotModuleId(UUID originalModuleId, UUID planId) {
        TestPlanModuleSnapshot snapshot = planModuleSnapshotMapper.findByPlanIdAndOriginalModuleId(planId, originalModuleId);
        return snapshot != null ? snapshot.getId() : null;
    }

    private List<TestPlanSnapshotNodeRespDTO> pruneSnapshotTree(
            List<TestPlanSnapshotNodeRespDTO> allNodes) {

        Set<UUID> associatedIds = allNodes.stream()
                .filter(n -> Boolean.TRUE.equals(n.getIsAssociated()))
                .map(TestPlanSnapshotNodeRespDTO::getId)
                .collect(Collectors.toSet());

        Map<UUID, TestPlanSnapshotNodeRespDTO> nodeMap = allNodes.stream()
                .collect(Collectors.toMap(
                        TestPlanSnapshotNodeRespDTO::getId, n -> n));

        Set<UUID> keepIds = new HashSet<>(associatedIds);

        for (UUID assocId : associatedIds) {
            UUID parentId = nodeMap.get(assocId) != null ? nodeMap.get(assocId).getParentId() : null;
            while (parentId != null) {
                keepIds.add(parentId);
                TestPlanSnapshotNodeRespDTO parentNode = nodeMap.get(parentId);
                parentId = parentNode != null ? parentNode.getParentId() : null;
            }
        }

        for (UUID assocId : associatedIds) {
            collectDescendants(assocId, nodeMap, keepIds);
        }

        List<TestPlanSnapshotNodeRespDTO> filtered = allNodes.stream()
                .filter(n -> keepIds.contains(n.getId()))
                .collect(Collectors.toList());

        return buildSnapshotTree(filtered);
    }

    private void collectDescendants(UUID nodeId, Map<UUID, TestPlanSnapshotNodeRespDTO> nodeMap,
            Set<UUID> keepIds) {
        for (TestPlanSnapshotNodeRespDTO node : nodeMap.values()) {
            if (nodeId.equals(node.getParentId())) {
                keepIds.add(node.getId());
                collectDescendants(node.getId(), nodeMap, keepIds);
            }
        }
    }

    /**
     * 快照树同级排序：sortOrder 升序、空值排尾（稳定排序，顺序建议采纳后计划树即按该列展示，
     * 采纳只重排 sortOrder 不改快照，见辅助功能详设 4.4）。
     */
    private static final Comparator<TestPlanSnapshotNodeRespDTO> BY_SNAPSHOT_ORDER = Comparator.comparingInt(
            (TestPlanSnapshotNodeRespDTO node) -> {
                Integer order = node.getSortOrder();
                return order == null ? Integer.MAX_VALUE : order;
            });

    private List<TestPlanSnapshotNodeRespDTO> buildSnapshotTree(
            List<TestPlanSnapshotNodeRespDTO> nodes) {
        Map<String, List<TestPlanSnapshotNodeRespDTO>> parentMap = nodes.stream()
                .collect(Collectors.groupingBy(
                        n -> n.getParentId() != null ? n.getParentId().toString() : Constants.Tree.ROOT_KEY));

        List<TestPlanSnapshotNodeRespDTO> roots = new ArrayList<>(
                parentMap.getOrDefault(Constants.Tree.ROOT_KEY, new ArrayList<>()));
        roots.sort(BY_SNAPSHOT_ORDER);
        roots.forEach(root -> fillSnapshotChildren(root, parentMap));
        return roots;
    }

    private void fillSnapshotChildren(TestPlanSnapshotNodeRespDTO node,
            Map<String, List<TestPlanSnapshotNodeRespDTO>> parentMap) {
        List<TestPlanSnapshotNodeRespDTO> children = new ArrayList<>(
                parentMap.getOrDefault(node.getId().toString(), new ArrayList<>()));
        children.sort(BY_SNAPSHOT_ORDER);
        node.setChildren(children);
        children.forEach(child -> fillSnapshotChildren(child, parentMap));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void executeReplan(UUID projectId, UUID planId) {
        // 与 UI 批次版本复核共用计划级锁，避免 replan 新插入快照节点在提交重算后漏读
        planSnapshotLock.lock(planId);
        TestPlan plan = requireReplanTarget(projectId, planId);
        // 需求条目无物理删除，仍按当前项目过滤，避免历史脏 ID 使解析整体失败
        List<UUID> requirementIds = requirementMapper.listByIds(plan.getRequirementIds()).stream()
                .filter(requirement -> projectId.equals(requirement.getProjectId()))
                .map(Requirement::getId)
                .toList();
        Map<UUID, Set<UUID>> resolved = testCaseRequirementService.resolvePlannedCases(projectId, requirementIds);
        applyCaseUpdate(plan, toSelectedNodes(resolved));
        markSnapshotSynced(planId);
    }

    private TestPlan requireReplanTarget(UUID projectId, UUID planId) {
        TestPlan plan = testPlanMapper.selectById(planId);
        if (plan == null || !projectId.equals(plan.getProjectId())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.TEST_PLAN_NOT_FOUND);
        }
        return plan;
    }

    private List<TestPlanCreateReqDTO.SelectedNode> toSelectedNodes(Map<UUID, Set<UUID>> resolved) {
        return resolved.entrySet().stream().map(entry -> {
            TestPlanCreateReqDTO.SelectedNode node = new TestPlanCreateReqDTO.SelectedNode();
            node.setDocumentId(entry.getKey());
            node.setCaseIds(new ArrayList<>(entry.getValue()));
            return node;
        }).toList();
    }

    private TestPlanDetailRespDTO convertToDetailDTO(TestPlan plan) {
        TestPlanDetailRespDTO dto = testPlanConvertMapper.toDetailDTO(plan);

        if (plan.getExecutorId() != null) {
            SysUser executor = userMapper.selectById(plan.getExecutorId());
            if (executor != null) {
                TestPlanDetailRespDTO.ExecutorInfo info = new TestPlanDetailRespDTO.ExecutorInfo();
                info.setId(executor.getId());
                info.setName(executor.getName());
                dto.setExecutor(info);
            }
        }
        FtEnvironment environment = plan.getEnvironmentId() == null ? null
                : environmentMapper.findByProjectIdAndId(plan.getProjectId(), plan.getEnvironmentId());
        dto.setEnvironment(toEnvironmentInfo(plan.getEnvironmentId(),
                environment == null ? null : environment.getName(), plan.getEnvironment()));
        dto.setRequirements(testCaseRequirementService.listRequirementRefs(
                plan.getProjectId(), plan.getRequirementIds()));
        return dto;
    }

    private TestPlanSnapshotNodeRespDTO convertToSnapshotNodeDTO(TestPlanNodeSnapshot snapshot) {
        return testPlanConvertMapper.toSnapshotNodeDTO(snapshot);
    }
}
