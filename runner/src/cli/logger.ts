import { redactForLog } from './redaction.js';

export type LogLevel = 'debug' | 'info' | 'warn' | 'error';

export interface RunnerLogger {
  debug(message: string): void;
  info(message: string): void;
  warn(message: string): void;
  error(message: string): void;
}

const LEVEL_RANK: Record<LogLevel, number> = { debug: 0, info: 1, warn: 2, error: 3 };

/** 日志统一出口：按级别过滤并脱敏，已知秘密（任务令牌 / 上传凭据）原文一律替换。 */
export function createSafeLogger(
  level: LogLevel = 'info',
  secrets: readonly string[] = [],
): RunnerLogger {
  const threshold = LEVEL_RANK[level];
  const secretList = secrets.filter((secret) => secret.length > 0).sort((a, b) => b.length - a.length);
  const safe = (message: string): string => {
    let out = redactForLog(message);
    for (const secret of secretList) out = out.split(secret).join('***');
    return out;
  };
  const emit = (rank: number, sink: (text: string) => void, message: string): void => {
    if (rank < threshold) return;
    sink(safe(message));
  };
  return {
    debug: (message) => emit(LEVEL_RANK.debug, (text) => console.debug(text), message),
    info: (message) => emit(LEVEL_RANK.info, (text) => console.log(text), message),
    warn: (message) => emit(LEVEL_RANK.warn, (text) => console.warn(text), message),
    error: (message) => emit(LEVEL_RANK.error, (text) => console.error(text), message),
  };
}
