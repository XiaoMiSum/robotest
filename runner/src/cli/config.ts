import { readFileSync } from 'node:fs';
import type { RunnerMode } from '../protocol/frames.js';

const ALLOWED_KEYS = new Set([
  'serverUrl',
  'apiBaseUrl',
  'mode',
  'runnerId',
  'logLevel',
  'headless',
  'proxy',
  'cacheDir',
  'batchTokenIssuer',
  'batchTokenPublicKeys',
]);
const LOG_LEVELS = new Set(['debug', 'info', 'warn', 'error']);

export interface RunnerConfig {
  serverUrl: string;
  /** 截图上传使用的平台 API 基础地址；由桌面壳显式注入，不从 ws(s) 地址推导。 */
  apiBaseUrl?: string;
  mode: RunnerMode;
  runnerId?: string;
  logLevel?: 'debug' | 'info' | 'warn' | 'error';
  headless?: boolean;
  proxy?: string;
  cacheDir?: string;
  batchTokenIssuer?: string;
  batchTokenPublicKeys?: Record<string, string>;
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
  if (typeof serverUrl !== 'string' || (!serverUrl.startsWith('ws://') && !serverUrl.startsWith('wss://'))) {
    throw new Error('serverUrl 必须是 ws:// 或 wss:// 通道地址');
  }
  try {
    const u = new URL(serverUrl);
    if (u.username || u.password) throw new Error('serverUrl 不允许包含凭据');
  } catch (e) {
    if (e instanceof Error && e.message === 'serverUrl 不允许包含凭据') throw e;
    throw new Error('serverUrl 不是合法 URL');
  }

  const rawApiBaseUrl = parsed['apiBaseUrl'];
  let apiBaseUrl: string | undefined;
  if (rawApiBaseUrl !== undefined) {
    if (typeof rawApiBaseUrl !== 'string' || rawApiBaseUrl.length === 0) {
      throw new Error('apiBaseUrl 必须是非空字符串');
    }
    try {
      const u = new URL(rawApiBaseUrl);
      if (u.protocol !== 'http:' && u.protocol !== 'https:') {
        throw new Error('apiBaseUrl 必须是 http:// 或 https:// 地址');
      }
      if (u.username || u.password) throw new Error('apiBaseUrl 不允许包含凭据');
      if (u.search || u.hash) throw new Error('apiBaseUrl 不允许包含查询或片段');
    } catch (e) {
      if (e instanceof Error && e.message.startsWith('apiBaseUrl')) throw e;
      throw new Error('apiBaseUrl 不是合法 URL');
    }
    apiBaseUrl = rawApiBaseUrl;
  }

  const mode = parsed['mode'];
  if (mode !== 'cli' && mode !== 'desktop-hosted') throw new Error('mode 必须是 cli 或 desktop-hosted');
  if (mode === 'desktop-hosted' && apiBaseUrl === undefined) {
    throw new Error('desktop-hosted 模式必须配置 apiBaseUrl');
  }

  // desktop-hosted 的业务 access token 由桌面壳经 stdin 注入，配置中不接受任何注册凭据（详设 2 / 5）。

  const logLevel = parsed['logLevel'];
  if (logLevel !== undefined && (typeof logLevel !== 'string' || !LOG_LEVELS.has(logLevel))) {
    throw new Error('logLevel 非法');
  }
  const headless = parsed['headless'];
  if (headless !== undefined && typeof headless !== 'boolean') throw new Error('headless 必须是布尔值');

  const batchTokenIssuer = optionalString(parsed['batchTokenIssuer'], 'batchTokenIssuer');
  const rawKeys = parsed['batchTokenPublicKeys'];
  let batchTokenPublicKeys: Record<string, string> | undefined;
  if (rawKeys !== undefined) {
    if (!isRecord(rawKeys) || Object.keys(rawKeys).length === 0) {
      throw new Error('batchTokenPublicKeys 必须是非空对象');
    }
    batchTokenPublicKeys = {};
    for (const [kid, pem] of Object.entries(rawKeys)) {
      if (kid.length === 0 || typeof pem !== 'string' || pem.length === 0) {
        throw new Error('batchTokenPublicKeys 的 kid 与公钥必须是非空字符串');
      }
      batchTokenPublicKeys[kid] = pem;
    }
  }
  if (batchTokenIssuer === undefined || batchTokenPublicKeys === undefined) {
    throw new Error('必须配置 batchTokenIssuer 与 batchTokenPublicKeys');
  }

  const config: RunnerConfig = {
    serverUrl,
    apiBaseUrl,
    mode,
    runnerId: optionalString(parsed['runnerId'], 'runnerId'),
    logLevel: logLevel as RunnerConfig['logLevel'],
    headless,
    proxy: optionalString(parsed['proxy'], 'proxy'),
    cacheDir: optionalString(parsed['cacheDir'], 'cacheDir'),
    batchTokenIssuer,
    batchTokenPublicKeys,
  };
  return config;
}
