package io.github.xiaomisum.robotest.service.ai.ui;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTask;
import io.github.xiaomisum.robotest.service.ai.task.core.ExecutionLifecycle;
import io.github.xiaomisum.robotest.service.ai.task.core.TraceRecorder;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerBatchSessions;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerPresetResult;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class UiExecutionSessionStarter {
    private final RunnerBatchSessions sessions;
    private final ExecutionLifecycle lifecycle;
    private final RunnerInstanceService instances;
    private final TraceRecorder traces;
    private final UiPresetCredentials credentials;
    private final UiExecutionLoop loop;

    public UiExecutionSessionStarter(RunnerBatchSessions sessions, ExecutionLifecycle lifecycle,
                                     RunnerInstanceService instances, TraceRecorder traces,
                                     UiPresetCredentials credentials, UiExecutionLoop loop) {
        this.sessions = sessions;
        this.lifecycle = lifecycle;
        this.instances = instances;
        this.traces = traces;
        this.credentials = credentials;
        this.loop = loop;
    }

    @Async
    public void start(AiTask task, UUID executionId, RunnerInstanceService.DispatchResult dispatch, Instant deadline) {
        if (!sessions.start(dispatch, task.getId(), task.getSubmittedBy(), task.getInput(), deadline)) {
            fail(task.getId(), executionId, dispatch.runnerId());
            return;
        }
        PresetFailure failure;
        try {
            failure = runPresets(task, executionId, dispatch, deadline);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            failure = new PresetFailure("preset_failed", "预置动作等待中断");
        } catch (UiPresetCredentials.Unavailable e) {
            failure = new PresetFailure("preset_unresolved", "预置账号凭据不可用或未获准入");
        } catch (IOException | ExecutionException | RuntimeException e) {
            failure = new PresetFailure("preset_failed", "预置动作执行或记录失败");
        }
        if (failure != null) {
            abortPreset(task.getId(), executionId, dispatch.runnerId(), failure.reason(), failure.message());
            return;
        }
        loop.run(task, executionId, dispatch, deadline);
    }

    private PresetFailure runPresets(AiTask task, UUID executionId, RunnerInstanceService.DispatchResult dispatch,
                                     Instant deadline) throws IOException, ExecutionException, InterruptedException {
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
        var remaining = Duration.between(Instant.now(), deadline);
        var limit = Duration.ofSeconds(30L * steps.size());
        var timeout = remaining.compareTo(limit) < 0 ? remaining : limit;
        var source = (String) presets.get("source");
        RunnerPresetResult result;
        if (aliases.isEmpty()) {
            result = sessions.executePresets(dispatch, task.getId(), source, steps, timeout);
        } else {
            if (!(snapshot.get("environment") instanceof Map<?, ?> environment)
                    || !(environment.get("id") instanceof String environmentId)) {
                throw new UiPresetCredentials.Unavailable();
            }
            var authorized = new AtomicBoolean();
            try {
                result = sessions.executePresets(dispatch, task.getId(), source, steps, timeout,
                        () -> {
                            var grant = credentials.grant(task.getProjectId(), UUID.fromString(environmentId),
                                    dispatch, aliases, deadline);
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

    private void abortPreset(UUID taskId, UUID executionId, String runnerId, String reason, String message) {
        sessions.end(taskId, "done");
        try {
            lifecycle.terminateWithAbortMeta(taskId, executionId, ErrorCodeConstants.FT_PRESET_ACTION_INVALID.code(),
                    message, Map.of("reason", reason, "unknownCaseIds", List.of()));
        } finally {
            instances.release(runnerId, taskId);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void fail(UUID taskId, UUID executionId, String runnerId) {
        lifecycle.terminateWithAbortMeta(taskId, executionId, ErrorCodeConstants.RUNNER_NOT_AVAILABLE.code(),
                "执行端会话启动失败", Map.of("reason", "session_start_failed", "unknownCaseIds", List.of()));
        instances.release(runnerId, taskId);
    }
}
