/**
 * 详设 3.1 / 3.2.2 中 `error` 帧使用的进程级错误码。
 * 与 REASON_CODES（动作失败分类）分列，避免把会话拒收码误当动作原因码上报。
 */
export const SESSION_ERROR_CODES = [
  'OWNER_MISMATCH',
  'READONLY_NOT_PROVEN',
  'PROTOCOL_VERSION',
  'BROWSER_CRASHED',
] as const;

export type SessionErrorCode = (typeof SESSION_ERROR_CODES)[number];

export function isSessionErrorCode(value: unknown): value is SessionErrorCode {
  return typeof value === 'string' && (SESSION_ERROR_CODES as readonly string[]).includes(value);
}
