import type { ExecutionAction, ActionParams } from '../protocol/action.js';
import type { ObservePayload, ResolvedSessionStart } from '../protocol/frames.js';
import type { Observation } from '../protocol/observation.js';
import type { ReasonCode } from '../protocol/reason-code.js';

/** PNG 字节只供上传客户端使用，不进观察结构、帧或日志。 */
export interface ObservationCapture {
  observation: Observation;
  screenshot?: Uint8Array;
}

/**
 * 动作执行器接缝。真实浏览器 / CDP 执行器在 Server P3 契约确认后接入；
 * 当前由契约测试替身实现，保证控制器逻辑可独立验证。
 */
export interface ActionExecutor {
  begin?(config: ResolvedSessionStart): Promise<void> | void;
  execute(action: ExecutionAction, params: ActionParams, config: ResolvedSessionStart): Promise<ExecutionOutcome>;
  observe(reason: ObservePayload['reason'], config: ResolvedSessionStart): Promise<ObservationCapture>;
  end?(): Promise<void> | void;
}

export interface ExecutionOutcome {
  ok: boolean;
  observation: Observation;
  reasonCode?: ReasonCode;
  stale: boolean;
  screenshot?: Uint8Array;
}
