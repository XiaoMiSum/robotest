/** 批次帧的关联字段，只用于归属与去重，不替代 batchToken 鉴权（详设 3.2）。 */
export interface SessionScoped {
  sessionId: string;
}

export function isCorrelationId(value: unknown): value is string {
  return typeof value === 'string' && value.length > 0 && value.length <= 128;
}
