/** 通道协议版本（详设 3.2）：仅接受 v3，v1 / v2 已废止。 */
export const PROTOCOL_VERSION = 'v3' as const;

export type ProtocolVersion = typeof PROTOCOL_VERSION;

export function isSupportedProtocolVersion(value: unknown): value is ProtocolVersion {
  return value === PROTOCOL_VERSION;
}
