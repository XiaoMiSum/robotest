/** 批次帧的关联字段（详设 3.2）：所有会话内帧 payload 必带 sessionId。 */
export interface SessionScoped {
  sessionId: string;
}

export function isCorrelationId(value: unknown): value is string {
  return typeof value === 'string' && value.length > 0 && value.length <= 128;
}
