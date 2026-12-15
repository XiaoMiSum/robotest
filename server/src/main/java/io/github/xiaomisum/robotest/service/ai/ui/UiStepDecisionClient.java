package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.model.entity.ai.AiModelConfig;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.service.ai.config.AiChatReply;
import io.github.xiaomisum.robotest.service.ai.config.AiChatRequest;
import io.github.xiaomisum.robotest.service.ai.config.AiModelClient;
import io.github.xiaomisum.robotest.service.ai.config.AiPromptScenes;
import io.github.xiaomisum.robotest.service.ai.config.AiPromptService;
import io.github.xiaomisum.robotest.service.ai.config.AiRawResponse;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionControl;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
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

    /** 单次调用结果：正文供解析，原始请求 / 响应按底座口径随 ai_decision 轨迹留存。 */
    public record Call(String content, Map<String, Object> rawRequest, Map<String, Object> rawResponse) {
    }

    /** 决策与判定均不携带图片：截图留证但不进入模型上下文。 */
    public Call call(AiTask task, AiTaskExecution execution, AiModelConfig model, String scene,
                     Map<String, String> variables, String userPrompt, String repairHint,
                     String previousOutput, Map<String, Object> context, ExecutionControl control) {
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
                    List.of(), control::heartbeatDuringStream, true);
            AiChatReply reply = modelClient.chatWithToolDeclarations(request, List.of(), List.of(), false);
            control.commit(reservation, reply.tokensIn(), reply.tokensOut(),
                    AiModelClient.calculateCost(model, reply.tokensIn(), reply.tokensOut()));
            if (reply.content() == null) {
                throw new IllegalArgumentException("模型未输出内容");
            }
            return new Call(reply.content(), rawRequest(model, scene, context), rawResponse(reply));
        } catch (RuntimeException e) {
            control.release(reservation);
            throw e;
        }
    }

    /** 请求摘要只含业务上下文，systemPrompt / options / 密钥不进轨迹（AI 底座 4.2）。 */
    private static Map<String, Object> rawRequest(AiModelConfig model, String scene, Map<String, Object> context) {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("model", model == null ? null : model.getModelName());
        raw.put("promptScene", scene);
        raw.put("context", context == null ? Map.of() : context);
        raw.put("tools", List.of());
        return raw;
    }

    /** 响应侧按原样保留正文、工具调用、结束原因与用量；底层未采集时按本次记账值兜底。 */
    private static Map<String, Object> rawResponse(AiChatReply reply) {
        AiRawResponse raw = reply.rawResponse();
        if (raw == null) {
            raw = new AiRawResponse(reply.content(), reply.toolCalls(), null,
                    Map.of("inputTokens", reply.tokensIn(), "outputTokens", reply.tokensOut(),
                            "totalTokens", reply.tokensIn() + reply.tokensOut()));
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("content", raw.content());
        response.put("toolCalls", raw.toolCalls());
        response.put("finishReason", raw.finishReason());
        response.put("usage", raw.usage());
        return response;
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
