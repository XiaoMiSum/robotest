package io.github.xiaomisum.robotest.service.ai.task.type;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.service.ai.config.AiSettingsReader;
import io.github.xiaomisum.robotest.service.ai.task.TaskSubmitContext;
import io.github.xiaomisum.robotest.service.ai.task.core.TaskExecutionStrategy;
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionInput;
import io.github.xiaomisum.robotest.service.ai.ui.UiExecutionSupport;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.util.List;
import java.util.Map;

/**
 * ui_execution 类型登记（详设 3.8）：输入与预算 profile 在本适配器登记，
 * 通用 Agent 策略明确不接管该类型，避免无 Runner 会话时被误派发。
 */
@Component
public class UiExecutionTypeAdapter implements TaskTypeAdapter {

    @Resource
    private UiExecutionSupport uiExecutionSupport;

    @Override
    public String type() {
        return Constants.AiTaskType.UI_EXECUTION;
    }

    @Override
    public void validateInput(Map<String, Object> input) {
        UiExecutionInput.parse(input);
    }

    @Override
    public void validateInput(Map<String, Object> input, TaskSubmitContext context) {
        if (context == null || context.projectId() == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.CONTEXT_HEADER_MISSING);
        }
        uiExecutionSupport.validate(input, context.projectId());
    }

    @Override
    public TaskExecutionStrategy executionStrategy(TaskExecutionStrategy defaultAgentStrategy) {
        // WP-5.1 不实现主循环；未启用时任何绕过专用提交入口的路径都不得落入通用 Agent 循环
        return null;
    }

    @Override
    public String requiredCapability(Map<String, Object> input) {
        return AiSettingsReader.CAPABILITY_VISION;
    }

    @Override
    public List<String> toolCodes() {
        return List.of();
    }

    @Override
    public Map<String, Object> defaultBudget() {
        // 兜底仅用于绕过专用提交入口的异常路径；正常提交按实际用例数动态签发（UiExecutionInput.budgetDefaults）
        return Map.of("maxSteps", UiExecutionInput.BATCH_ACTION_MIN + 10 * 10 + 50,
                "maxTokens", UiExecutionInput.TOKEN_MIN, "maxCost", UiExecutionInput.COST_MIN);
    }

    @Override
    public String systemPrompt() {
        return "";
    }

    @Override
    public List<ProposalDraft> buildProposals(String finalOutput, Map<String, Object> input) {
        return List.of();
    }
}
