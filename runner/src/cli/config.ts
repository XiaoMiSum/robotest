import { PROTOCOL_VERSION, type ProtocolVersion } from '../protocol/version.js';

const LOG_LEVELS = new Set(['debug', 'info', 'warn', 'error']);
const DEFAULT_MAX_FRAME_BYTES = 524_288;
const DEFAULT_HEARTBEAT_INTERVAL_MS = 15_000;
const MAX_SECRET_LENGTH = 8192;

export interface RunnerConfig {
  /** 通道完整地址（含 /ws/runner）；由编排器注入，不从 apiBaseUrl 推导。 */
  wsUrl: string;
  /** 截图上传使用的文件 API 基础地址；与通道地址分别配置。 */
  apiBaseUrl: string;
  protocolVersion: ProtocolVersion;
  maxFrameBytes: number;
  /** 一次性任务令牌，仅用于握手头；不落日志、不进命令行参数。 */
  taskToken: string;
  logLevel?: 'debug' | 'info' | 'warn' | 'error';
  headless?: boolean;
  proxy?: string;
  cacheDir?: string;
  heartbeatIntervalMs: number;
}

function required(env: NodeJS.ProcessEnv, key: string): string {
  const value = env[key];
  if (typeof value !== 'string' || value.length === 0) {
    throw new Error(`缺少必需环境变量 ${key}`);
  }
  return value;
}

function optionalNonEmpty(env: NodeJS.ProcessEnv, key: string): string | undefined {
  const value = env[key];
  if (value === undefined || value === '') return undefined;
  return value;
}

function parsePositiveInteger(raw: string, key: string): number {
  if (!/^\d+$/.test(raw)) throw new Error(`${key} 必须是正整数`);
  const value = Number(raw);
  if (!Number.isSafeInteger(value) || value <= 0) throw new Error(`${key} 必须是正整数`);
  return value;
}

function normalizeWsUrl(raw: string): string {
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new Error('ROBOTEST_RUNNER_WS_URL 不是合法 URL');
  }
  if (url.protocol !== 'ws:' && url.protocol !== 'wss:') {
    throw new Error('ROBOTEST_RUNNER_WS_URL 必须是 ws:// 或 wss:// 地址');
  }
  if (url.username || url.password) throw new Error('ROBOTEST_RUNNER_WS_URL 不允许包含凭据');
  if (url.search || url.hash) throw new Error('ROBOTEST_RUNNER_WS_URL 不允许包含查询或片段');
  const basePath = url.pathname.replace(/\/+$/, '');
  // 编排配置可能只给基础地址；通道端点固定为 /ws/runner（详设 3.1）。
  url.pathname = basePath.endsWith('/ws/runner') ? basePath : `${basePath}/ws/runner`;
  return url.toString();
}

function normalizeApiBaseUrl(raw: string): string {
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new Error('ROBOTEST_RUNNER_API_BASE_URL 不是合法 URL');
  }
  if (url.protocol !== 'http:' && url.protocol !== 'https:') {
    throw new Error('ROBOTEST_RUNNER_API_BASE_URL 必须是 http:// 或 https:// 地址');
  }
  if (url.username || url.password) throw new Error('ROBOTEST_RUNNER_API_BASE_URL 不允许包含凭据');
  if (url.search || url.hash) throw new Error('ROBOTEST_RUNNER_API_BASE_URL 不允许包含查询或片段');
  return url.toString().replace(/\/$/, '');
}

function parseBool(raw: string): boolean {
  const normalized = raw.toLowerCase();
  if (normalized === 'true' || normalized === '1') return true;
  if (normalized === 'false' || normalized === '0') return false;
  throw new Error('ROBOTEST_RUNNER_HEADLESS 必须是 true/false');
}

/** Runner 零配置文件：全部启动参数来自编排器注入的环境变量（详设 2 / 3.1 / 3.3）。 */
export function loadConfigFromEnv(env: NodeJS.ProcessEnv = process.env): RunnerConfig {
  const wsUrl = normalizeWsUrl(required(env, 'ROBOTEST_RUNNER_WS_URL'));
  const apiBaseUrl = normalizeApiBaseUrl(required(env, 'ROBOTEST_RUNNER_API_BASE_URL'));

  const rawVersion = env['ROBOTEST_RUNNER_PROTOCOL_VERSION'];
  if (rawVersion !== undefined && rawVersion !== PROTOCOL_VERSION) {
    throw new Error(`ROBOTEST_RUNNER_PROTOCOL_VERSION 仅支持 ${PROTOCOL_VERSION}`);
  }

  const taskToken = required(env, 'ROBOTEST_RUNNER_TASK_TOKEN');
  if (taskToken.length > MAX_SECRET_LENGTH || /[\r\n]/.test(taskToken)) {
    throw new Error('ROBOTEST_RUNNER_TASK_TOKEN 格式非法');
  }

  const rawMaxFrame = optionalNonEmpty(env, 'ROBOTEST_RUNNER_MAX_FRAME_BYTES');
  const maxFrameBytes = rawMaxFrame === undefined
    ? DEFAULT_MAX_FRAME_BYTES
    : parsePositiveInteger(rawMaxFrame, 'ROBOTEST_RUNNER_MAX_FRAME_BYTES');

  const rawHeartbeat = optionalNonEmpty(env, 'ROBOTEST_RUNNER_HEARTBEAT_INTERVAL_MS');
  const heartbeatIntervalMs = rawHeartbeat === undefined
    ? DEFAULT_HEARTBEAT_INTERVAL_MS
    : parsePositiveInteger(rawHeartbeat, 'ROBOTEST_RUNNER_HEARTBEAT_INTERVAL_MS');

  const rawLogLevel = optionalNonEmpty(env, 'ROBOTEST_RUNNER_LOG_LEVEL');
  if (rawLogLevel !== undefined && !LOG_LEVELS.has(rawLogLevel)) {
    throw new Error('ROBOTEST_RUNNER_LOG_LEVEL 非法');
  }
  const rawHeadless = optionalNonEmpty(env, 'ROBOTEST_RUNNER_HEADLESS');

  return {
    wsUrl,
    apiBaseUrl,
    protocolVersion: PROTOCOL_VERSION,
    maxFrameBytes,
    taskToken,
    ...(rawLogLevel === undefined ? {} : { logLevel: rawLogLevel as RunnerConfig['logLevel'] }),
    ...(rawHeadless === undefined ? {} : { headless: parseBool(rawHeadless) }),
    ...(optionalNonEmpty(env, 'ROBOTEST_RUNNER_PROXY') === undefined
      ? {}
      : { proxy: optionalNonEmpty(env, 'ROBOTEST_RUNNER_PROXY') }),
    ...(optionalNonEmpty(env, 'ROBOTEST_RUNNER_CACHE_DIR') === undefined
      ? {}
      : { cacheDir: optionalNonEmpty(env, 'ROBOTEST_RUNNER_CACHE_DIR') }),
    heartbeatIntervalMs,
  };
}
