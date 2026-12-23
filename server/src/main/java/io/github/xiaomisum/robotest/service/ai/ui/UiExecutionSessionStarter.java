package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.ai.task.core.TraceRecorder;
import io.github.xiaomisum.robotest.service.runner.RunnerJobLifecycle;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerBatchSessions;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerPresetResult;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerSessionRef;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 会话就绪后的批次执行入口（AI UI 详设 4.2）：先执行批次预置动作，再进入步进式用例主循环。
 * <p>会话的建立与 {@code session.start} 下发由编排服务/通道完成，本组件只消费已就绪会话。
 */
@Component
public class UiExecutionSessionStarter {
    private final RunnerBatchSessions sessions;
    private final ExecutionLifecycle lifecycle;
    private final RunnerJobLifecycle jobLifecycle;
    private final TraceRecorder traces;
    private final UiPresetCredentials credentials;
    private final UiExecutionLoop loop;

    public UiExecutionSessionStarter(RunnerBatchSessions sessions, ExecutionLifecycle lifecycle,
                                     RunnerJobLifecycle jobLifecycle, TraceRecorder traces,
                                     UiPresetCredentials credentials, UiExecutionLoop loop) {
        this.sessions = sessions;
        this.lifecycle = lifecycle;
        this.jobLifecycle = jobLifecycle;
        this.traces = traces;
        this.credentials = credentials;
        this.loop = loop;
    }

    /** 在编排线程内运行：会话已 ready 且租约已建立。 */
    public void run(AiTask task, UUID executionId, RunnerSessionRef ref) {
        PresetFailure failure;
        try {
            failure = runPresets(task, executionId, ref);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            failure = new PresetFailure("preset_failed", "预置动作等待中断");
        } catch (UiPresetCredentials.Unavailable e) {
            failure = new PresetFailure("preset_unresolved", "预置账号凭据不可用或未获准入");
        } catch (IOException | ExecutionException | RuntimeException e) {
            failure = new PresetFailure("preset_failed", "预置动作执行或记录失败");
        }
        if (failure != null) {
            abortPreset(task.getId(), executionId, ref.jobId(), failure.reason(), failure.message());
            return;
        }
        loop.run(task, executionId, ref);
    }

    private PresetFailure runPresets(AiTask task, UUID executionId, RunnerSessionRef ref)
            throws IOException, ExecutionException, InterruptedException {
        if (!(task.getInput().get("frozen") instanceof Map<?, ?> snapshot)
                || !(snapshot.get("presets") instanceof Map<?, ?> presets) || presets.isEmpty()) {
            return null;
        }
        if (presets.get("failedStep") instanceof Integer index) {
            return new PresetFailure((String) presets.get("reason"),
                    "第 " + (index + 1) + " 步：" + presets.get("message"));
        }
        if (!(presets.get("steps") instanceof List<?> rawSteps)) {
            throw new IllegalArgumentException("Missing frozen presets");
        }
        List<Map<String, Object>> steps = new ArrayList<>();
        var aliases = new LinkedHashSet<String>();
        for (Object raw : rawSteps) {
            if (!(raw instanceof Map<?, ?> step) || !(step.get("action") instanceof String action)
                    || !(step.get("params") instanceof Map<?, ?> params)) {
                throw new IllegalArgumentException("Invalid frozen preset step");
            }
            if (step.get("credentialAlias") instanceof String alias) {
                aliases.add(alias);
                steps.add(Map.of("action", action, "params", params, "credentialAlias", alias));
            } else {
                steps.add(Map.of("action", action, "params", params));
            }
        }
        var timeout = Duration.ofSeconds(30L * steps.size());
        var source = (String) presets.get("source");
        RunnerPresetResult result;
        if (aliases.isEmpty()) {
            result = sessions.executePresets(ref, source, steps, timeout);
        } else {
            if (!(snapshot.get("environment") instanceof Map<?, ?> environment)
                    || !(environment.get("id") instanceof String environmentId)) {
                throw new UiPresetCredentials.Unavailable();
            }
            var authorized = new AtomicBoolean();
            try {
                result = sessions.executePresets(ref, source, steps, timeout,
                        () -> {
                            var grant = credentials.grant(task.getProjectId(), UUID.fromString(environmentId),
                                    aliases);
                            if (!credentialEvent(executionId, "authorized", aliases.size())) {
                                throw new UiPresetCredentials.Unavailable();
                            }
                            authorized.set(true);
                            return grant;
                        });
            } finally {
                if (authorized.get()) {
                    traces.record(executionId, Constants.AiTraceEventType.STATUS_CHANGE, "预置凭据授权范围关闭",
                            credentialDetail("closed", aliases.size()));
                }
            }
        }
        for (var step : result.steps()) {
            var detail = new LinkedHashMap<String, Object>();
            detail.put("kind", "action");
            detail.put("phase", "precondition");
            detail.put("stepIndex", step.index());
            detail.put("action", steps.get(step.index()).get("action"));
            detail.put("ok", step.ok());
            if (steps.get(step.index()).containsKey("credentialAlias")) {
                detail.put("credentialScoped", true);
            }
            if (step.reasonCode() != null) {
                detail.put("reasonCode", step.reasonCode());
            }
            if (step.summary() != null) {
                detail.put("observationSummary", step.summary());
            }
            if (!traces.recordIfActive(executionId, Constants.AiTraceEventType.TOOL_RESULT,
                    "预置动作第 " + (step.index() + 1) + " 步", detail)) {
                return null;
            }
        }
        if (!result.ok()) {
            return new PresetFailure("preset_failed",
                    "第 " + (result.failedStep() + 1) + " 步：" + result.reasonCode());
        }
        return null;
    }

    private boolean credentialEvent(UUID executionId, String event, int count) {
        return traces.recordIfActive(executionId, Constants.AiTraceEventType.STATUS_CHANGE, "预置凭据授权范围",
                credentialDetail(event, count));
    }

    private static Map<String, Object> credentialDetail(String event, int count) {
        return Map.of("kind", "preset_credential_scope", "event", event, "accountCount", count);
    }

    private record PresetFailure(String reason, String message) {}

    private void abortPreset(UUID taskId, UUID executionId, UUID jobId, String reason, String message) {
        sessions.endByJob(jobId, "done");
        try {
            lifecycle.terminateWithAbortMeta(taskId, executionId, ErrorCodeConstants.FT_PRESET_ACTION_INVALID.code(),
                    message, Map.of("reason", reason, "unknownCaseIds", List.of()));
        } finally {
            jobLifecycle.fail(jobId, "预置动作失败");
            sessions.forget(jobId);
        }
    }
}
