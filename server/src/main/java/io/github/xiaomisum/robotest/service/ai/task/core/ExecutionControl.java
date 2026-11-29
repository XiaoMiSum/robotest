package io.github.xiaomisum.robotest.service.ai.task.core;

import io.github.xiaomisum.robotest.framework.common.Constants;
import io.github.xiaomisum.robotest.model.entity.ai.AiTaskExecution;
import io.github.xiaomisum.robotest.repository.ai.AiTaskExecutionMapper;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 单轮执行控制：维护本地计量，并在每次外部调用前后执行活动状态、预算、心跳与轨迹检查。
 * 所有检查都是短事务或条件写，不跨越模型、向量或工具调用。
 */
public final class ExecutionControl {

    private final AiTaskExecution execution;
    private final BudgetGuard budgetGuard;
    private final AiTaskExecutionMapper executionMapper;
    private final TraceRecorder traceRecorder;
    private final ExecutionLifecycle executionLifecycle;
    private final long startedAtMs;

    private int steps;
    private long tokensIn;
    private long tokensOut;
    private BigDecimal cost;
    /** 调用前硬预留；只在本控制实例内结算，不产生第二条预算账。 */
    private final Map<UUID, Reservation> reservations = new LinkedHashMap<>();

    public ExecutionControl(AiTaskExecution execution, BudgetGuard budgetGuard,
            AiTaskExecutionMapper executionMapper, TraceRecorder traceRecorder,
            ExecutionLifecycle executionLifecycle) {
        this.execution = execution;
        this.budgetGuard = budgetGuard;
        this.executionMapper = executionMapper;
        this.traceRecorder = traceRecorder;
        this.executionLifecycle = executionLifecycle;
        this.startedAtMs = System.currentTimeMillis();
        this.steps = value(execution.getSteps());
        this.tokensIn = value(execution.getTokensIn());
        this.tokensOut = value(execution.getTokensOut());
        this.cost = execution.getCost() == null ? BigDecimal.ZERO : execution.getCost();
    }

    /** 外部调用前检查（步数闸门）；旧轮次或已终止轮次会立即停止，不触发网络或工具调用。 */
    public void beforeCall() {
        ensureActive();
        ensureWithinBudget(steps);
    }

    /**
     * 调用前硬预留（UI 步进 4.6）：预留上限参与同一预算账，超限立即拒绝调用。
     * 预留不写库、不推进步数；结算与释放只影响本执行控制实例。
     */
    public UUID reserve(long maxTokens, BigDecimal maxCost) {
        ensureActive();
        if (maxTokens < 0 || maxCost == null || maxCost.signum() < 0) {
            throw new IllegalArgumentException("invalid budget reservation");
        }
        long reservedTokens = reservations.values().stream().mapToLong(Reservation::tokens).sum();
        BigDecimal reservedCost = reservations.values().stream()
                .map(Reservation::cost).reduce(BigDecimal.ZERO, BigDecimal::add);
        long projectedTokens = tokensIn + tokensOut + reservedTokens + maxTokens;
        BigDecimal projectedCost = cost.add(reservedCost).add(maxCost);
        if (projectedTokens >= limitLong(budget().get("maxTokens"), Long.MAX_VALUE)
                || projectedCost.compareTo(limitDecimal(budget().get("maxCost"),
                        BigDecimal.valueOf(Double.MAX_VALUE))) >= 0) {
            throw new BudgetExceededException();
        }
        UUID id = UUID.randomUUID();
        reservations.put(id, new Reservation(maxTokens, maxCost));
        return id;
    }

    /** 实际用量结算：移除预留后按常规调用后口径推进步数、心跳与预算复验。 */
    public void commit(UUID reservationId, long consumedTokensIn, long consumedTokensOut, BigDecimal consumedCost) {
        Reservation reservation = reservations.remove(reservationId);
        if (reservation == null) {
            throw new IllegalStateException("unknown budget reservation");
        }
        afterModelCall(consumedTokensIn, consumedTokensOut, consumedCost);
    }

    /** 总量口径的结算便捷重载（无法区分输入输出时使用）。 */
    public void commit(UUID reservationId, long consumedTokens, BigDecimal consumedCost) {
        commit(reservationId, consumedTokens, 0, consumedCost);
    }

    /** 调用失败 / 终态竞争：仅释放预留，不计量用量。 */
    public void release(UUID reservationId) {
        if (reservationId != null) {
            reservations.remove(reservationId);
        }
    }

    /** 模型调用只在响应返回后计量一次，并在继续处理输出前完成心跳及预算复验。 */
    public void afterModelCall(long consumedTokensIn, long consumedTokensOut, BigDecimal consumedCost) {
        steps++;
        tokensIn += consumedTokensIn;
        tokensOut += consumedTokensOut;
        cost = cost.add(consumedCost == null ? BigDecimal.ZERO : consumedCost);
        heartbeatAndCheck();
    }

    /**
     * 长流期间的心跳保活：仅刷新 heartbeat_at，避免单次长模型调用期间被清扫器误判超时。
     * 不检查预算与终态、不抛异常——活跃与预算校验仍在流结束后的 afterModelCall 统一执行，
     * 防止迟到调用经 Reactor 异常通道改写任务终态。
     */
    public void heartbeatDuringStream() {
        try {
            executionMapper.heartbeat(execution.getId(), steps, clamp(tokensIn), clamp(tokensOut), cost);
        } catch (RuntimeException ignored) {
            // 保活失败不影响本次调用，由后续 afterModelCall 与清扫器兜底
        }
    }

    /** 工具计为一步；达到步数上限时在工具执行前终止。 */
    public void beforeToolCall() {
        beforeCall();
        steps++;
        heartbeatAndCheck();
    }

    /** 工具返回后再次检查活动状态、时长及其他预算维度。 */
    public void afterToolCall() {
        heartbeatAndCheck();
    }

    /**
     * 策略返回后的收尾检查：活动状态必查（终态竞争的最后闸门），预算按「已走步数落在上限内」判定——
     * 刚完成的最后一步允许正好占满步数预算（助手 5 跳用尽正常 done 的先到者口径），时长 / token /
     * 成本维度仍按耗尽即超限。
     */
    public void ensureFinishing() {
        ensureActive();
        ensureWithinBudget(Math.max(steps - 1, 0));
    }

    public void recordTrace(String eventType, String summary, Map<String, Object> detail) {
        if (!traceRecorder.recordIfActive(execution.getId(), eventType, summary, detail)) {
            throw new InactiveExecutionException();
        }
    }

    public void recordPlan(Map<String, Object> plan) {
        recordTrace(Constants.AiTraceEventType.PLAN, "执行计划", plan);
        if (!executionMapper.markPlan(execution.getId(), plan)) {
            throw new InactiveExecutionException();
        }
    }

    public int maxSteps(int fallback) {
        Object configured = budget().get("maxSteps");
        return configured instanceof Number number ? number.intValue() : fallback;
    }

    public ExecutionLifecycle.Usage usage() {
        return new ExecutionLifecycle.Usage(steps, clamp(tokensIn), clamp(tokensOut), cost,
                clamp(System.currentTimeMillis() - startedAtMs));
    }

    private void heartbeatAndCheck() {
        if (!executionMapper.heartbeat(execution.getId(), steps, clamp(tokensIn), clamp(tokensOut), cost)) {
            throw new InactiveExecutionException();
        }
        ensureActive();
        // 步数按「本步已走完、可占满上限」判定：步数闸门只在 beforeCall 拦截下一步，
        // 否则恰好走满上限的收尾（如助手 5 跳）会被本步心跳误杀为预算耗尽
        ensureWithinBudget(Math.max(steps - 1, 0));
    }

    private void ensureActive() {
        if (!executionLifecycle.isCurrentActive(execution.getTaskId(), execution.getId())) {
            throw new InactiveExecutionException();
        }
    }

    private void ensureWithinBudget(int budgetedSteps) {
        if (budgetGuard.exceeded(budget(), BudgetGuard.Consumed.of(
                budgetedSteps, tokensIn, tokensOut, cost))) {
            throw new BudgetExceededException();
        }
    }

    private Map<String, Object> budget() {
        return execution.getBudget() == null ? Map.of() : execution.getBudget();
    }

    private static int value(Integer number) {
        return number == null ? 0 : number;
    }

    private static int clamp(long number) {
        return (int) Math.min(Math.max(number, 0), Integer.MAX_VALUE);
    }

    private static long limitLong(Object raw, long fallback) {
        return raw instanceof Number number ? number.longValue() : fallback;
    }

    private static BigDecimal limitDecimal(Object raw, BigDecimal fallback) {
        return raw instanceof Number number ? new BigDecimal(number.toString()) : fallback;
    }

    private record Reservation(long tokens, BigDecimal cost) {
        private Reservation {
            Objects.requireNonNull(cost);
        }
    }

    /** 终态竞争 / 执行已被中止：赢家收尾，迟到调用方不得再写汇总与终态（策略层可识别并按需收口）。 */
    public static final class InactiveExecutionException extends RuntimeException {
    }

    /** 预算任一维度耗尽（总册 4.2，终止码 1000018127 口径）。 */
    public static final class BudgetExceededException extends RuntimeException {
    }
}
