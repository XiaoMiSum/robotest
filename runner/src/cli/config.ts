import { readFileSync } from 'node:fs';
import type { RunnerMode } from '../protocol/frames.js';

const ALLOWED_KEYS = new Set([
  'serverUrl',
  'mode',
  'runnerId',
  'sharedKey',
  'logLevel',
  'headless',
  'proxy',
  'cacheDir',
]);
const LOG_LEVELS = new Set(['debug', 'info', 'warn', 'error']);

export interface RunnerConfig {
  serverUrl: string;
  mode: RunnerMode;
  runnerId?: string;
  sharedKey?: string;
  logLevel?: 'debug' | 'info' | 'warn' | 'error';
  headless?: boolean;
  proxy?: string;
  cacheDir?: string;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function optionalString(value: unknown, field: string): string | undefined {
  if (value === undefined) return undefined;
  if (typeof value !== 'string' || value.length === 0) throw new Error(`${field} 必须是非空字符串`);
  return value;
}

/** 进程级 Runner 配置只允许详设列出的字段，杜绝业务数据与模型凭据混入。 */
export function loadConfig(filePath: string): RunnerConfig {
  const parsed: unknown = JSON.parse(readFileSync(filePath, 'utf8'));
  if (!isRecord(parsed)) throw new Error('runner.config 必须是 JSON 对象');

  for (const key of Object.keys(parsed)) {
    if (!ALLOWED_KEYS.has(key)) throw new Error(`runner.config 不接受字段: ${key}`);
  }

  const serverUrl = parsed['serverUrl'];
  if (typeof serverUrl !== 'string' || !serverUrl.startsWith('wss://')) {
    throw new Error('serverUrl 必须是 wss:// 通道地址');
  }
  try {
    const u = new URL(serverUrl);
    if (u.username || u.password) throw new Error('serverUrl 不允许包含凭据');
  } catch (e) {
    if (e instanceof Error && e.message === 'serverUrl 不允许包含凭据') throw e;
    throw new Error('serverUrl 不是合法 URL');
  }

  const mode = parsed['mode'];
  if (mode !== 'cli' && mode !== 'desktop-hosted') throw new Error('mode 必须是 cli 或 desktop-hosted');

  const sharedKey = optionalString(parsed['sharedKey'], 'sharedKey');
  if (mode === 'cli' && (sharedKey === undefined || sharedKey.length < 32)) {
    throw new Error('cli 模式必须配置 ≥256 bit 的部署级 sharedKey');
  }
  // desktop-hosted 由桌面壳以受控通道注入 ownerToken，不读配置凭据项（详设 2 / 5）。
  if (mode === 'desktop-hosted' && sharedKey !== undefined) {
    throw new Error('desktop-hosted 模式不接受 sharedKey');
  }

  const logLevel = parsed['logLevel'];
  if (logLevel !== undefined && (typeof logLevel !== 'string' || !LOG_LEVELS.has(logLevel))) {
    throw new Error('logLevel 非法');
  }
  const headless = parsed['headless'];
  if (headless !== undefined && typeof headless !== 'boolean') throw new Error('headless 必须是布尔值');

  const config: RunnerConfig = {
    serverUrl,
    mode,
    runnerId: optionalString(parsed['runnerId'], 'runnerId'),
    sharedKey,
    logLevel: logLevel as RunnerConfig['logLevel'],
    headless,
    proxy: optionalString(parsed['proxy'], 'proxy'),
    cacheDir: optionalString(parsed['cacheDir'], 'cacheDir'),
  };
  return config;
}
