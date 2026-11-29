package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlan;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanModuleSnapshot;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import io.github.xiaomisum.robotest.repository.ai.AiModelConfigMapper;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanModuleSnapshotMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanNodeSnapshotMapper;
import io.github.xiaomisum.robotest.service.ai.config.AiSettingsReader;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * UI 批次只读校验与冻结：计划归属 / 状态、scope 与用例归属、环境、模型能力、快照版本。
 * <p>本组件不写业务数据、不侵占 Runner；提交事务内的版本复核由调用方加锁后复用同一计算器。</p>
 */
@Component
public class UiExecutionSupport {
    @Resource
    private UiExecutionPresets uiExecutionPresets;

    @Resource
    private TestPlanMapper testPlanMapper;
    @Resource
    private TestPlanNodeSnapshotMapper nodeSnapshotMapper;
    @Resource
    private TestPlanModuleSnapshotMapper moduleSnapshotMapper;
    @Resource
    private FtEnvironmentMapper environmentMapper;
    @Resource
    private AiModelConfigMapper modelMapper;
    @Resource
    private AiSettingsReader settingsReader;
    @Resource
    private PlanSnapshotRevisionCalculator revisionCalculator;

    public record Validated(UiExecutionInput input, TestPlan plan, List<TestPlanNodeSnapshot> cases,
                            AiModelConfig model, FtEnvironment environment, String snapshotRevision) {
    }

    /** 提交前置校验（事务外）：只读，不抢占执行端。 */
    public Validated validate(Map<String, Object> rawInput, UUID projectId) {
        UiExecutionInput input = UiExecutionInput.parse(rawInput);
        TestPlan plan = testPlanMapper.selectById(input.planId());
        if (plan == null || (projectId != null && !projectId.equals(plan.getProjectId()))) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.TEST_PLAN_NOT_FOUND);
        }
        if (!Constants.Status.NEW.equals(plan.getStatus())
                && !Constants.Status.IN_PROGRESS.equals(plan.getStatus())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PLAN_STATUS_NOT_ALLOWED);
        }
        List<TestPlanNodeSnapshot> allCases = nodeSnapshotMapper.listCaseSnapshotsByPlanId(plan.getId());
        if (allCases.isEmpty()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_NO_CASE_TO_EXECUTE);
        }
        List<TestPlanNodeSnapshot> cases = selectCases(input, allCases);
        FtEnvironment environment = environmentMapper.findByProjectIdAndId(projectId, input.environmentId());
        if (environment == null || environment.getEntryUrls() == null || environment.getEntryUrls().isEmpty()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ENV_NOT_IN_PROJECT);
        }
        AiModelConfig model = resolveModel(input);
        String revision = currentRevision(plan.getId());
        return new Validated(input, plan, cases, model, environment, revision);
    }

    /** 事务内复核版本：调用方必须先取 PlanSnapshotLock。 */
    public String currentRevision(UUID planId) {
        return revisionCalculator.calculate(
                nodeSnapshotMapper.listRevisionNodesByPlanId(planId),
                moduleSnapshotMapper.listRevisionModulesByPlanId(planId));
    }

    /**
     * 冻结结构写入 ai_task.input：只含结构、环境标识与入口 origin，绝不携带账号 / 密码 / 明文凭据。
     */
    public Map<String, Object> freeze(Validated validated, Map<String, Object> budget) {
        UiExecutionInput input = validated.input();
        Map<String, Object> frozen = new LinkedHashMap<>();
        frozen.put("planId", validated.plan().getId().toString());
        frozen.put("planName", validated.plan().getName());
        frozen.put("scope", input.scope());
        frozen.put("snapshotRevision", validated.snapshotRevision());
        frozen.put("modelId", validated.model().getId().toString());
        frozen.put("budget", budget);

        FtEnvironment environment = validated.environment();
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("id", environment.getId().toString());
        env.put("name", environment.getName());
        env.put("entryOrigins", environment.getEntryUrls().stream()
                .map(FtEnvironment.EntryUrl::getUrl)
                .map(this::origin)
                .filter(value -> value != null && !value.isBlank())
                .distinct()
                .toList());
        if (environment.getExecParams() != null) {
            Map<String, Object> params = new LinkedHashMap<>();
            var source = environment.getExecParams();
            if (source.getViewport() != null) {
                params.put("viewport", Map.of("width", source.getViewport().getWidth(),
                        "height", source.getViewport().getHeight()));
            }
            if (source.getActionTimeoutMs() != null) {
                params.put("actionTimeoutMs", source.getActionTimeoutMs());
            }
            params.put("readOnly", !Boolean.FALSE.equals(source.getReadOnly()));
            params.put("allowEvaluate", Boolean.TRUE.equals(source.getAllowEvaluate()));
            env.put("execParams", params);
        }
        frozen.put("environment", env);
        frozen.put("presets", uiExecutionPresets.freeze(environment));

        List<TestPlanNodeSnapshot> structural = nodeSnapshotMapper.listStructuralNodesByPlanId(validated.plan().getId());
        List<TestPlanModuleSnapshot> modules = revisionCalculator.relatedModules(
                structural, moduleSnapshotMapper.listRevisionModulesByPlanId(validated.plan().getId()));
        Set<UUID> caseIds = validated.cases().stream()
                .map(TestPlanNodeSnapshot::getId).collect(Collectors.toSet());
        Map<UUID, List<TestPlanNodeSnapshot>> childrenByParent = structural.stream()
                .collect(Collectors.groupingBy(node -> node.getParentId() == null ? UUID.randomUUID() : node.getParentId()));

        List<Object> cases = new ArrayList<>(validated.cases().size());
        for (TestPlanNodeSnapshot caseNode : validated.cases()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("nodeId", caseNode.getId().toString());
            item.put("documentSnapshotId", str(caseNode.getDocumentSnapshotId()));
            item.put("title", caseNode.getTitle());
            item.put("priority", caseNode.getPriority());
            item.put("sortOrder", caseNode.getSortOrder());
            List<Object> children = childrenByParent.getOrDefault(caseNode.getId(), List.of()).stream()
                    .filter(node -> !caseIds.contains(node.getId()))
                    .map(node -> {
                        Map<String, Object> child = new LinkedHashMap<>();
                        child.put("nodeId", node.getId().toString());
                        child.put("type", node.getType());
                        child.put("title", node.getTitle());
                        child.put("parentId", str(node.getParentId()));
                        child.put("sortOrder", node.getSortOrder());
                        return child;
                    })
                    .map(value -> (Object) value)
                    .toList();
            item.put("children", children);
            cases.add(item);
        }
        frozen.put("cases", cases);
        frozen.put("modules", modules.stream().map(module -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", module.getId().toString());
            item.put("name", module.getName());
            item.put("type", module.getType());
            item.put("parentId", str(module.getParentId()));
            item.put("sortOrder", module.getSortOrder());
            return item;
        }).map(value -> (Object) value).toList());

        Map<String, Object> inputMap = new LinkedHashMap<>(input.toInputMap());
        inputMap.put("frozen", frozen);
        return inputMap;
    }

    /** 共享分派所需账号别名：只取别名，不触碰密码。 */
    public Set<String> credentialAliases(FtEnvironment environment) {
        if (environment.getAccounts() == null) {
            return Set.of();
        }
        return environment.getAccounts().stream()
                .map(FtEnvironment.Account::getAlias)
                .filter(alias -> alias != null && !alias.isBlank())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public boolean readOnly(FtEnvironment environment) {
        return environment.getExecParams() == null
                || !Boolean.FALSE.equals(environment.getExecParams().getReadOnly());
    }

    private List<TestPlanNodeSnapshot> selectCases(UiExecutionInput input, List<TestPlanNodeSnapshot> allCases) {
        if ("all".equals(input.scope())) {
            return allCases;
        }
        Map<UUID, TestPlanNodeSnapshot> byId = allCases.stream()
                .collect(Collectors.toMap(TestPlanNodeSnapshot::getId, node -> node, (left, right) -> left));
        List<TestPlanNodeSnapshot> selected = new ArrayList<>(input.caseIds().size());
        for (UUID caseId : input.caseIds()) {
            TestPlanNodeSnapshot node = byId.get(caseId);
            if (node == null) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_CASE_NOT_IN_PLAN);
            }
            selected.add(node);
        }
        return selected;
    }

    private AiModelConfig resolveModel(UiExecutionInput input) {
        if (input.modelId() == null) {
            AiModelConfig model = settingsReader.resolveModel(null, AiSettingsReader.CAPABILITY_VISION);
            if (model == null) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_MODEL_NO_VISION);
            }
            return model;
        }
        AiModelConfig model = modelMapper.selectById(input.modelId());
        if (model == null || !Boolean.TRUE.equals(model.getEnabled())) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_MODEL_UNAVAILABLE);
        }
        if (model.getCapabilities() == null
                || !model.getCapabilities().contains(AiSettingsReader.CAPABILITY_VISION)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_MODEL_NO_VISION);
        }
        return model;
    }

    private String origin(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(url);
            return uri.getScheme() == null || uri.getHost() == null
                    ? null : uri.getScheme() + "://" + uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String str(UUID value) {
        return value == null ? null : value.toString();
    }
}
