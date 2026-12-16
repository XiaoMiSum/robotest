/**
 * 操作节奏：连续原语以机器速度压到目标界面时，按钮防重复提交与埋点节流会把它们当作重复 / 无效操作吞掉，
 * 因此每次原语执行前留一段 500–1000ms 随机间隔（详设 4.2）。
 */
export const ACTION_DELAY_MIN_MS = 500;
export const ACTION_DELAY_MAX_MS = 1000;

export type ActionDelayMs = () => number;

/** 随机源外置只为让区间边界可断言，运行期用 Math.random。 */
export function actionDelayIn(minMs: number, maxMs: number, random: () => number): number {
  return minMs + Math.round(random() * (maxMs - minMs));
}

export const randomActionDelay: ActionDelayMs = () =>
  actionDelayIn(ACTION_DELAY_MIN_MS, ACTION_DELAY_MAX_MS, Math.random);
