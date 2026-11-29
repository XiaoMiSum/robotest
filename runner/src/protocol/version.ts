export const PROTOCOL_VERSION = 'v1' as const;

/** 批次关联协议版本（详设 3.2）：仅导出供后续批次接线，CLI 控制面仍注册 v1。 */
export const PROTOCOL_VERSION_V2 = 'v2' as const;
export const BATCH_PROTOCOL_VERSION = PROTOCOL_VERSION_V2;

export type ProtocolVersion = typeof PROTOCOL_VERSION | typeof PROTOCOL_VERSION_V2;
