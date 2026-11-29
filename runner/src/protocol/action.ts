/** 详设 4.1：15 个执行原语；`done` 是服务端语义，Runner 不实现。 */
export const EXECUTION_ACTIONS = [
  'navigate',
  'back',
  'switch_tab',
  'close_tab',
  'click',
  'fill',
  'press',
  'select',
  'hover',
  'scroll',
  'find_text',
  'wait',
  'screenshot',
  'dialog',
  'evaluate',
] as const;

export type ExecutionAction = (typeof EXECUTION_ACTIONS)[number];

export function isExecutionAction(value: unknown): value is ExecutionAction {
  return typeof value === 'string' && (EXECUTION_ACTIONS as readonly string[]).includes(value);
}

/** 预置动作通道不接受 evaluate（详设 4.6）。 */
export function isPresetAction(action: ExecutionAction): boolean {
  return action !== 'evaluate';
}

export interface ActionRefHint {
  text?: string;
  placeholder?: string;
  selector?: string;
}

/**
 * `params` 只承载详设列出的字段形态：ref、占位符原文、JS 源码、键名、秒数等。
 * `value` 在凭据场景是占位符原文，明文只在内存替换后出现。
 */
export interface ActionParams {
  ref?: string;
  refHint?: ActionRefHint;
  value?: string;
  key?: string;
  seconds?: number;
  direction?: string;
  anchor?: string;
  handle?: string;
  mode?: 'accept' | 'dismiss';
  source?: string;
  url?: string;
}

export interface PresetStep {
  action: ExecutionAction;
  params: ActionParams;
  credentialAlias?: string;
}
