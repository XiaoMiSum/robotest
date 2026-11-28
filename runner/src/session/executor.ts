import type { ExecutionAction, ActionParams } from '../protocol/action.js';
import type { ObservePayload, ResolvedSessionStart } from '../protocol/frames.js';
import type { Observation } from '../protocol/observation.js';
import type { ReasonCode } from '../protocol/reason-code.js';

/**
 * 动作执行器接缝。真实浏览器 / CDP 执行器在 Server P3 契约确认后接入；
 * 当前由契约测试替身实现，保证控制器逻辑可独立验证。
 */
export interface ActionExecutor {
  execute(action: ExecutionAction, params: ActionParams, config: ResolvedSessionStart): Promise<ExecutionOutcome>;
  observe(reason: ObservePayload['reason'], config: ResolvedSessionStart): Promise<Observation>;
}

export interface ExecutionOutcome {
  ok: boolean;
  observation: Observation;
  reasonCode?: ReasonCode;
  stale: boolean;
  screenshotRef?: string;
}
