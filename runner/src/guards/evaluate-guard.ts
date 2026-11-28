import type { ResolvedExecParams } from '../protocol/frames.js';

export type EvaluateGuard = { allowed: true } | { allowed: false; code: 'allow_evaluate_disabled' };

export function guardEvaluate(params: ResolvedExecParams): EvaluateGuard {
  // readOnly 优先判定：只读模式下 evaluate 恒定关闭，且先于 allowEvaluate 开关（详设 4.1 / 4.7）。
  if (params.readOnly || !params.allowEvaluate) {
    return { allowed: false, code: 'allow_evaluate_disabled' };
  }
  return { allowed: true };
}
