import { redactForLog } from './redaction.js';

/** 桌面壳从 stdout 解析的结构化生命周期状态；字段白名单，绝不含凭据。 */
export type RunnerHostStatus =
  | { readonly event: 'registering' }
  | { readonly event: 'online'; readonly runnerId: string; readonly at: string }
  | { readonly event: 'heartbeat'; readonly at: string }
  | { readonly event: 'failed'; readonly summary: string }
  | { readonly event: 'offline' };

export const HOST_STATUS_PREFIX = 'ROBOTEST_RUNNER_STATUS ';

function safeText(value: unknown): string {
  if (typeof value !== 'string') return '';
  return redactForLog(value.replace(/[\u0000-\u001f\u007f]/g, ' ').slice(0, 200));
}

/** 逐事件白名单序列化：新增字段不会意外进入壳通道，字符串统一去控制字符并脱敏。 */
export function formatHostStatus(status: RunnerHostStatus): string {
  switch (status.event) {
    case 'registering':
      return `${HOST_STATUS_PREFIX}{"event":"registering"}`;
    case 'online':
      return `${HOST_STATUS_PREFIX}${JSON.stringify({
        event: 'online',
        runnerId: safeText(status.runnerId),
        at: safeText(status.at),
      })}`;
    case 'heartbeat':
      return `${HOST_STATUS_PREFIX}${JSON.stringify({ event: 'heartbeat', at: safeText(status.at) })}`;
    case 'failed':
      return `${HOST_STATUS_PREFIX}${JSON.stringify({ event: 'failed', summary: safeText(status.summary) })}`;
    case 'offline':
      return `${HOST_STATUS_PREFIX}{"event":"offline"}`;
  }
}
