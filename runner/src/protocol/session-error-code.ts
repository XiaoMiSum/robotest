/**
 * 进程级 / 协议级错误码。服务端下行控制面会下发 WS_PROTOCOL_INVALID / PROTOCOL_VERSION；
 * 上下行 error 帧同名但方向不同（详设 3.2.1 / 3.2.2）。
 */
export const SESSION_ERROR_CODES = [
  'PROTOCOL_VERSION',
  'WS_PROTOCOL_INVALID',
  'BROWSER_CRASHED',
] as const;

export type SessionErrorCode = (typeof SESSION_ERROR_CODES)[number];

export function isSessionErrorCode(value: unknown): value is SessionErrorCode {
  return typeof value === 'string' && (SESSION_ERROR_CODES as readonly string[]).includes(value);
}
