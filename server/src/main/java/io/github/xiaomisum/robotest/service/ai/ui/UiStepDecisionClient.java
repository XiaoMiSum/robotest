package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.service.ai.config.AiChatMedia;
import io.github.xiaomisum.robotest.service.ai.config.AiChatReply;
import io.github.xiaomisum.robotest.service.ai.config.AiChatRequest;
import io.github.xiaomisum.robotest.service.ai.config.AiModelClient;
import io.github.xiaomisum.robotest.service.ai.config.AiPromptScenes;
import io.github.xiaomisum.robotest.service.ai.config.AiPromptService;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionControl;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** UI 决策 / 判定的模型调用门面：每个调用都有调用前预留与调用后结算。 */
@Component
public class UiStepDecisionClient {

    static final String DECISION_SCENE = "ui_execution_decision";
    static final String VERDICT_SCENE = "ui_execution_verdict";
    private static final long RESERVE_TOKENS = 32_000;
    private static final BigDecimal RESERVE_COST = new BigDecimal("2");

    @Resource
    private AiModelClient modelClient;
    @Resource
    private AiPromptService promptService;

    public String call(AiTask task, AiTaskExecution execution, AiModelConfig model, String scene,
                       Map<String, String> variables, String userPrompt, String repairHint,
                       String previousOutput, ExecutionControl control) {
        return call(task, execution, model, scene, variables, userPrompt, repairHint, previousOutput,
                List.of(), control);
    }

    /** 判定场景携带本次验证截图（单图），决策场景传空媒体列表。 */
    public String call(AiTask task, AiTaskExecution execution, AiModelConfig model, String scene,
                       Map<String, String> variables, String userPrompt, String repairHint,
                       String previousOutput, List<AiChatMedia> media, ExecutionControl control) {
        UUID reservation = control.reserve(RESERVE_TOKENS, RESERVE_COST);
        try {
            StringBuilder prompt = new StringBuilder(userPrompt);
            if (repairHint != null && !repairHint.isBlank()) {
                prompt.append("\n\n【输出修正要求】\n").append(repairHint);
            }
            if (previousOutput != null && !previousOutput.isBlank()) {
                prompt.append("\n上一次原始输出：\n").append(previousOutput);
            }
            AiChatRequest request = new AiChatRequest(task.getId(), execution.getId(), task.getProjectId(),
                    task.getSubmittedBy(), scene, model,
                    promptService.render(scene, AiPromptScenes.builtin(scene), variables), prompt.toString(),
                    media, control::heartbeatDuringStream, true);
            AiChatReply reply = modelClient.chatWithToolDeclarations(request, List.of(), List.of(), false);
            control.commit(reservation, reply.tokensIn(), reply.tokensOut(),
                    AiModelClient.calculateCost(model, reply.tokensIn(), reply.tokensOut()));
            if (reply.content() == null) {
                throw new IllegalArgumentException("模型未输出内容");
            }
            return reply.content();
        } catch (RuntimeException e) {
            control.release(reservation);
            throw e;
        }
    }

    /** 决策场景变量：页面文本属于不可信数据，仅在明确标签内传入。 */
    public Map<String, String> decisionVariables(String caseContext, String stepContext, String observation,
                                                 String history, String hints) {
        return Map.of("caseContext", caseContext, "stepContext", stepContext,
                "observation", observation, "history", history, "hints", hints == null ? "" : hints);
    }

    public Map<String, String> verdictVariables(String caseContext, String evidence, String hints) {
        return Map.of("caseContext", caseContext, "evidence", evidence, "hints", hints == null ? "" : hints);
    }
}
