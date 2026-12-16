package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlan;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import io.github.xiaomisum.robotest.repository.ai.AiModelConfigMapper;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanModuleSnapshotMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanNodeSnapshotMapper;
import io.github.xiaomisum.robotest.service.ai.config.AiSettingsReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import xyz.migoo.framework.common.exception.ServiceException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 提交期模型选型（详设 3.8）：UI 执行只校验可用性，不要求图像能力。 */
@ExtendWith(MockitoExtension.class)
class UiExecutionSupportTest {

    private static final UUID PROJECT_ID = UUID.randomUUID();
    private static final UUID PLAN_ID = UUID.randomUUID();
    private static final UUID CASE_ID = UUID.randomUUID();
    private static final UUID ENV_ID = UUID.randomUUID();
    private static final UUID MODEL_ID = UUID.randomUUID();

    @Mock private UiExecutionPresets uiExecutionPresets;
    @Mock private TestPlanMapper testPlanMapper;
    @Mock private TestPlanNodeSnapshotMapper nodeSnapshotMapper;
    @Mock private TestPlanModuleSnapshotMapper moduleSnapshotMapper;
    @Mock private FtEnvironmentMapper environmentMapper;
    @Mock private AiModelConfigMapper modelMapper;
    @Mock private AiSettingsReader settingsReader;
    @Mock private PlanSnapshotRevisionCalculator revisionCalculator;
    @InjectMocks private UiExecutionSupport support;

    @BeforeEach
    void setUp() {
        TestPlan plan = new TestPlan();
        plan.setId(PLAN_ID);
        plan.setProjectId(PROJECT_ID);
        plan.setStatus(Constants.Status.NEW);
        when(testPlanMapper.selectById(PLAN_ID)).thenReturn(plan);

        TestPlanNodeSnapshot node = new TestPlanNodeSnapshot();
        node.setId(CASE_ID);
        // 计划状态门即失败的用例不会消费快照与环境桩，故按需放行
        org.mockito.Mockito.lenient().when(nodeSnapshotMapper.listCaseSnapshotsByPlanId(PLAN_ID))
                .thenReturn(List.of(node));

        FtEnvironment environment = new FtEnvironment();
        environment.setId(ENV_ID);
        environment.setEntryUrl("https://example.test/login");
        org.mockito.Mockito.lenient().when(environmentMapper.findByProjectIdAndId(PROJECT_ID, ENV_ID))
                .thenReturn(environment);
    }

    @Test
    void selectedTextOnlyModel_isAccepted() {
        when(revisionCalculator.calculate(any(), any())).thenReturn("rev");
        AiModelConfig textModel = model(true);
        when(modelMapper.selectById(MODEL_ID)).thenReturn(textModel);

        UiExecutionSupport.Validated validated = support.validate(input(MODEL_ID.toString()), PROJECT_ID);

        assertSame(textModel, validated.model());
        verify(modelMapper, never()).selectList(any());
    }

    @Test
    void missingModelId_usesEnabledDefaultWithoutVisionCapability() {
        when(revisionCalculator.calculate(any(), any())).thenReturn("rev");
        AiModelConfig defaultModel = model(true);
        when(settingsReader.resolveModel(null)).thenReturn(defaultModel);

        UiExecutionSupport.Validated validated = support.validate(input(null), PROJECT_ID);

        assertSame(defaultModel, validated.model());
        verify(settingsReader).resolveModel(null);
    }

    @Test
    void freezeCarriesEnvironmentPriorWithoutCredentials() {
        FtEnvironment.Account account = new FtEnvironment.Account();
        account.setRole("管理员");
        account.setUsername("root");
        account.setPassword("cipher");
        FtEnvironment environment = new FtEnvironment();
        environment.setId(ENV_ID);
        environment.setName("staging");
        environment.setEntryUrl("https://example.test/login");
        environment.setAccount(account);
        environment.setDataState("已初始化基础数据");
        environment.setTips("不要在正式环境执行");
        when(environmentMapper.findByProjectIdAndId(PROJECT_ID, ENV_ID)).thenReturn(environment);
        when(revisionCalculator.calculate(any(), any())).thenReturn("rev");
        when(uiExecutionPresets.freeze(environment)).thenReturn(Map.of());
        when(modelMapper.selectById(MODEL_ID)).thenReturn(model(true));

        UiExecutionSupport.Validated validated = support.validate(input(MODEL_ID.toString()), PROJECT_ID);
        Map<String, Object> frozen = (Map<String, Object>) support.freeze(validated, Map.of()).get("frozen");

        @SuppressWarnings("unchecked")
        Map<String, Object> env = (Map<String, Object>) frozen.get("environment");
        assertEquals("staging", env.get("name"));
        assertEquals(List.of(Map.of("name", "默认入口", "url", "https://example.test/login")), env.get("entryUrls"));
        assertEquals("已初始化基础数据", env.get("dataState"));
        assertEquals("不要在正式环境执行", env.get("tips"));
        assertEquals(List.of(Map.of("alias", "default", "role", "管理员")), env.get("accounts"));
        assertEquals(false, env.toString().contains("cipher"));
        assertEquals(false, env.toString().contains("root"));
    }

    @Test
    void unavailableSelectedModel_isRejectedWithModelUnavailable() {
        AiModelConfig disabled = model(false);
        disabled.setEnabled(false);
        when(modelMapper.selectById(MODEL_ID)).thenReturn(disabled);

        ServiceException thrown = assertThrows(ServiceException.class,
                () -> support.validate(input(MODEL_ID.toString()), PROJECT_ID));

        assertEquals(ErrorCodeConstants.FT_MODEL_UNAVAILABLE.code(), thrown.getCode());
    }

    @Test
    void completedPlan_canBeLaunchedAgain() {
        TestPlan completed = new TestPlan();
        completed.setId(PLAN_ID);
        completed.setProjectId(PROJECT_ID);
        completed.setStatus(Constants.Status.COMPLETED);
        when(testPlanMapper.selectById(PLAN_ID)).thenReturn(completed);
        when(revisionCalculator.calculate(any(), any())).thenReturn("rev");
        when(modelMapper.selectById(MODEL_ID)).thenReturn(model(true));

        UiExecutionSupport.Validated validated = support.validate(input(MODEL_ID.toString()), PROJECT_ID);

        assertEquals(Constants.Status.COMPLETED, validated.plan().getStatus());
    }

    @Test
    void closedPlan_isRejectedWithStatusNotAllowed() {
        TestPlan closed = new TestPlan();
        closed.setId(PLAN_ID);
        closed.setProjectId(PROJECT_ID);
        closed.setStatus(Constants.Status.CLOSED);
        when(testPlanMapper.selectById(PLAN_ID)).thenReturn(closed);

        ServiceException thrown = assertThrows(ServiceException.class,
                () -> support.validate(input(MODEL_ID.toString()), PROJECT_ID));

        assertEquals(ErrorCodeConstants.FT_PLAN_STATUS_NOT_ALLOWED.code(), thrown.getCode());
    }

    private static Map<String, Object> input(String modelId) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("planId", PLAN_ID.toString());
        input.put("scope", "all");
        input.put("snapshotRevision", "rev");
        input.put("environmentId", ENV_ID.toString());
        input.put("modelId", modelId);
        return input;
    }

    private static AiModelConfig model(boolean enabled) {
        AiModelConfig model = new AiModelConfig();
        model.setId(MODEL_ID);
        model.setName("text-model");
        model.setCapabilities(List.of("chat"));
        model.setEnabled(enabled);
        return model;
    }
}
