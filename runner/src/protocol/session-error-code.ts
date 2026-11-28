/**
 * 进程级错误码。Runner 上报用 SESSION_ERROR_CODES；服务端 WP-3.1 控制面还会下发
 * WS_PROTOCOL_INVALID / PROTOCOL_VERSION（详设 3.2.1）。上下行 error 帧同名但方向不同。
 */
export const SESSION_ERROR_CODES = [
  'OWNER_MISMATCH',
  'READONLY_NOT_PROVEN',
  'PROTOCOL_VERSION',
  'WS_PROTOCOL_INVALID',
  'BROWSER_CRASHED',
] as const;

export type SessionErrorCode = (typeof SESSION_ERROR_CODES)[number];

export function isSessionErrorCode(value: unknown): value is SessionErrorCode {
  return typeof value === 'string' && (SESSION_ERROR_CODES as readonly string[]).includes(value);
}
