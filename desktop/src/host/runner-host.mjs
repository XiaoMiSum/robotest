import { spawn as nodeSpawn } from 'node:child_process';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { DESKTOP_ERRORS, ACCESS_TOKEN_LIMIT, RUNNER_STATES } from '../shared/ipc-contract.mjs';
import { RUNNER_EVENTS, initialRunnerState, reduceRunnerState } from './runner-lifecycle.mjs';

export const HOST_STATUS_PREFIX = 'ROBOTEST_RUNNER_STATUS ';
export const LOG_TAIL_CAPACITY = 200;
const EXIT_GRACE_MS = 3000;

// 本地联调默认值：仅 --dev 生效，生产仍要求 runtime-config 与部署环境变量显式提供。
const DEV_SERVER_URL = 'ws://127.0.0.1:58080/ws/runner';
const DEV_API_BASE_URL = 'http://127.0.0.1:58080';
const DEV_BATCH_TOKEN_ISSUER = 'robotest-dev';
const DEV_BATCH_TOKEN_KEY_ID = 'dev';
const DEV_BATCH_TOKEN_PUBLIC_KEY = `-----BEGIN PUBLIC KEY-----
MCowBQYDK2VwAyEAtOFbD14x1kch/SeDDdDso6uK0tALw+ZkOfdg1NHAYnE=
-----END PUBLIC KEY-----`;

const SECRET_PATTERNS = [
  { pattern: /("?(?:Authorization|authorization)"?\s*[:=]\s*"?Bearer\s+)[^\s",}]+/g, replacement: '$1***' },
  { pattern: /("(?:password|passwd|pwd|credentials|accessToken|token)"\s*:\s*)("[^"]*"|\{[^}]*\}|[^\s,}]+)/gi, replacement: '$1"***"' },
  { pattern: /\b(password|passwd|pwd|credentials|accessToken|token)\s*=\s*[^\s,}"']+/gi, replacement: '$1=***' },
];

function isRecord(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

/** 壳侧二次脱敏：即使 Runner 日志异常携带明文凭据，也不进入渲染进程。 */
export function redactLogText(input) {
  if (typeof input !== 'string') return '';
  let out = input.replace(/[\u0000-\u001f\u007f]/g, ' ').slice(0, 500);
  for (const { pattern, replacement } of SECRET_PATTERNS) out = out.replace(pattern, replacement);
  return out.trim();
}

function levelOf(line) {
  if (/\b(?:error|failed|fatal)\b/i.test(line)) return 'ERROR';
  if (/\b(?:warn|rejected|timeout)\b/i.test(line)) return 'WARN';
  return 'INFO';
}

export function createLogBuffer(capacity = LOG_TAIL_CAPACITY) {
  const lines = [];
  return Object.freeze({
    push(text, now = Date.now()) {
      const message = redactLogText(text);
      if (message === '') return;
      lines.push({ time: new Date(now).toISOString(), level: levelOf(message), message });
      if (lines.length > capacity) lines.splice(0, lines.length - capacity);
    },
    tail(limit) {
      return lines.slice(-limit).map((line) => ({ ...line }));
    },
    clear() {
      lines.length = 0;
    },
  });
}

/** 只接受 Runner 白名单事件；未知事件不改变生命周期。 */
export function parseRunnerStatusLine(line) {
  if (typeof line !== 'string' || !line.startsWith(HOST_STATUS_PREFIX)) return null;
  let payload;
  try {
    payload = JSON.parse(line.slice(HOST_STATUS_PREFIX.length));
  } catch {
    return null;
  }
  if (!isRecord(payload)) return null;
  if (!['registering', 'online', 'heartbeat', 'failed', 'offline'].includes(payload['event'])) return null;
  return Object.freeze({ ...payload });
}

export function toLifecycleEvent(status) {
  switch (status.event) {
    case 'registering':
      return { type: RUNNER_EVENTS.START_REQUESTED };
    case 'online':
      return { type: RUNNER_EVENTS.REGISTERED, runnerId: status.runnerId, lastHeartbeatAt: status.at };
    case 'heartbeat':
      return { type: RUNNER_EVENTS.HEARTBEAT, at: status.at };
    case 'failed':
      return { type: RUNNER_EVENTS.FAILED, summary: status.summary };
    case 'offline':
      return { type: RUNNER_EVENTS.STOPPED };
    default:
      return null;
  }
}

/** http(s) origin 与 WebSocket 同源地址一一对应，ws/wss 都允许。 */
function toWsOrigin(origin) {
  const trimmed = origin.replace(/\/$/, '');
  if (trimmed.startsWith('https://')) return `wss://${trimmed.slice('https://'.length)}`;
  if (trimmed.startsWith('http://')) return `ws://${trimmed.slice('http://'.length)}`;
  return null;
}

/**
 * 部署级参数来源：WebSocket 通道地址与截图上传 API 基础地址由冻结 HTTP(S) origin 派生，
 * 批次验签配置来自受控环境变量。生产缺失部署配置不臆造占位值，start 会以脱敏失败态拒绝；
 * 仅 --dev 允许使用本机联调缺省值。
 */
export function resolveRunnerHostConfig({ runtimeConfig = null, env = process.env, configDir = null, runnerEntry = null, dev = false } = {}) {
  const origin = isRecord(runtimeConfig) && typeof runtimeConfig.serverOrigin === 'string'
    ? runtimeConfig.serverOrigin
    : null;
  const wsOrigin = origin !== null ? toWsOrigin(origin) : null;
  const fromOrigin = wsOrigin !== null ? `${wsOrigin}/ws/runner` : null;
  const fromEnv = typeof env['ROBOTEST_RUNNER_WS_URL'] === 'string' ? env['ROBOTEST_RUNNER_WS_URL'] : null;
  const apiBaseUrl = typeof env['ROBOTEST_RUNNER_API_BASE_URL'] === 'string' && env['ROBOTEST_RUNNER_API_BASE_URL'] !== ''
    ? env['ROBOTEST_RUNNER_API_BASE_URL']
    : origin ?? (dev ? DEV_API_BASE_URL : null);

  let publicKeys = null;
  const rawKeys = env['ROBOTEST_RUNNER_BATCH_PUBLIC_KEYS'];
  if (typeof rawKeys === 'string' && rawKeys !== '') {
    try {
      const parsed = JSON.parse(rawKeys);
      if (isRecord(parsed) && Object.keys(parsed).length > 0
        && Object.values(parsed).every((value) => typeof value === 'string' && value !== '')) {
        publicKeys = parsed;
      }
    } catch {
      publicKeys = null;
    }
  } else if (dev) {
    publicKeys = { [DEV_BATCH_TOKEN_KEY_ID]: DEV_BATCH_TOKEN_PUBLIC_KEY };
  }

  return Object.freeze({
    serverUrl: fromEnv ?? fromOrigin ?? (dev ? DEV_SERVER_URL : null),
    apiBaseUrl,
    batchTokenIssuer: typeof env['ROBOTEST_RUNNER_BATCH_ISSUER'] === 'string'
      ? env['ROBOTEST_RUNNER_BATCH_ISSUER']
      : dev ? DEV_BATCH_TOKEN_ISSUER : null,
    batchTokenPublicKeys: publicKeys,
    runnerEntry: runnerEntry ?? (typeof env['ROBOTEST_RUNNER_ENTRY'] === 'string' ? env['ROBOTEST_RUNNER_ENTRY'] : null),
    configDir,
  });
}

export function validateRunnerHostConfig(config) {
  if (!isRecord(config)) return '执行端配置缺失';
  if (typeof config.serverUrl !== 'string'
    || (!config.serverUrl.startsWith('ws://') && !config.serverUrl.startsWith('wss://'))) {
    return '缺少合法的 ws:// 或 wss:// 通道地址';
  }
  if (typeof config.apiBaseUrl !== 'string'
    || (!config.apiBaseUrl.startsWith('http://') && !config.apiBaseUrl.startsWith('https://'))) {
    return '缺少合法的 http:// 或 https:// API 基础地址';
  }
  if (typeof config.batchTokenIssuer !== 'string' || config.batchTokenIssuer === '') {
    return '缺少批次令牌签发方配置';
  }
  if (!isRecord(config.batchTokenPublicKeys) || Object.keys(config.batchTokenPublicKeys).length === 0) {
    return '缺少批次令牌验签公钥配置';
  }
  if (typeof config.runnerEntry !== 'string' || config.runnerEntry === '') {
    return '缺少 Runner 入口配置';
  }
  return null;
}

function writeRunnerConfig(configDir, config) {
  const dir = mkdtempSync(path.join(configDir ?? tmpdir(), 'robotest-runner-'));
  const file = path.join(dir, 'runner.config.json');
  // 配置只含部署级通道与验签参数，绝不含 accessToken 或其他业务凭据。
  const content = {
    serverUrl: config.serverUrl,
    apiBaseUrl: config.apiBaseUrl,
    mode: 'desktop-hosted',
    batchTokenIssuer: config.batchTokenIssuer,
    batchTokenPublicKeys: config.batchTokenPublicKeys,
    headless: true,
  };
  writeFileSync(file, JSON.stringify(content), { mode: 0o600 });
  return { dir, file };
}

const CHILD_ENV_KEYS = ['PATH', 'HOME', 'TMPDIR', 'LANG', 'LC_ALL'];

// Electron 下 process.execPath 是 electron.exe，必须用 ELECTRON_RUN_AS_NODE 让同一二进制以 Node 模式运行 Runner。
function childEnvironment() {
  const env = { ELECTRON_RUN_AS_NODE: '1' };
  for (const key of CHILD_ENV_KEYS) {
    if (typeof process.env[key] === 'string') env[key] = process.env[key];
  }
  return env;
}

export function createRunnerHost({
  config = {},
  spawn = nodeSpawn,
  writeConfig = writeRunnerConfig,
  onChange = () => {},
  logCapacity = LOG_TAIL_CAPACITY,
  exitGraceMs = EXIT_GRACE_MS,
} = {}) {
  let child = null;
  let currentDir = null;
  let state = initialRunnerState();
  const logs = createLogBuffer(logCapacity);
  const pending = { stdout: '', stderr: '' };
  let resolveExit = null;

  function setState(next) {
    state = next;
    onChange(state);
  }

  function consumeLine(stream, raw) {
    const line = raw.trim();
    if (line === '') return;
    const status = parseRunnerStatusLine(line);
    if (status !== null) {
      const event = toLifecycleEvent(status);
      if (event !== null) setState(reduceRunnerState(state, event));
      return;
    }
    logs.push(`[${stream}] ${line}`);
  }

  function feed(stream, chunk) {
    pending[stream] += chunk.toString();
    const parts = pending[stream].split(/\r?\n/);
    pending[stream] = parts.pop() ?? '';
    for (const line of parts) consumeLine(stream, line);
  }

  function flush(stream) {
    const rest = pending[stream];
    pending[stream] = '';
    if (rest.trim() !== '') consumeLine(stream, rest);
  }

  function fail(summary) {
    setState(reduceRunnerState(state, { type: RUNNER_EVENTS.FAILED, summary: redactLogText(summary) }));
  }

  function cleanupConfig() {
    if (currentDir === null) return;
    try {
      rmSync(currentDir, { recursive: true, force: true });
    } catch {
      // 临时目录清理失败不影响执行端状态，下次启动会另建目录。
    }
    currentDir = null;
  }

  async function start(accessToken) {
    if (typeof accessToken !== 'string' || accessToken.length < ACCESS_TOKEN_LIMIT.min
      || accessToken.length > ACCESS_TOKEN_LIMIT.max) {
      fail('access token 无效');
      throw new Error(DESKTOP_ERRORS.HOST_FAILURE);
    }
    if (child !== null) return state;

    const invalid = validateRunnerHostConfig(config);
    if (invalid !== null) {
      fail(invalid);
      throw new Error(DESKTOP_ERRORS.HOST_FAILURE);
    }

    setState(reduceRunnerState(state, { type: RUNNER_EVENTS.START_REQUESTED }));
    try {
      const written = writeConfig(config.configDir, config);
      currentDir = written.dir;
      logs.clear();
      pending.stdout = '';
      pending.stderr = '';

      const processHandle = spawn(process.execPath, [config.runnerEntry, 'start', '--config', written.file], {
        stdio: ['pipe', 'pipe', 'pipe'],
        env: childEnvironment(),
        cwd: path.dirname(config.runnerEntry),
      });
      child = processHandle;
      processHandle.stdout.on('data', (chunk) => feed('stdout', chunk));
      processHandle.stderr.on('data', (chunk) => feed('stderr', chunk));
      processHandle.stdout.on('end', () => flush('stdout'));
      processHandle.stderr.on('end', () => flush('stderr'));
      processHandle.on('error', (error) => {
        child = null;
        fail(error instanceof Error ? error.message : '子进程启动失败');
        cleanupConfig();
        resolveExit?.();
        resolveExit = null;
      });
      processHandle.on('exit', (code) => {
        child = null;
        cleanupConfig();
        flush('stdout');
        flush('stderr');
        if (state.status !== RUNNER_STATES.FAILED) {
          const event = code === 0
            ? { type: RUNNER_EVENTS.STOPPED }
            : { type: RUNNER_EVENTS.FAILED, summary: `Runner 进程退出 code=${code}` };
          setState(reduceRunnerState(state, event));
        }
        resolveExit?.();
        resolveExit = null;
      });

      // 唯一受控注入点：凭据只写子进程 stdin，不落配置、不进参数、不写日志。
      processHandle.stdin.write(`${accessToken}\n`, (error) => {
        if (error) fail('access token 注入失败');
      });
      return state;
    } catch (error) {
      child = null;
      cleanupConfig();
      fail(error instanceof Error ? error.message : '启动失败');
      throw new Error(DESKTOP_ERRORS.HOST_FAILURE);
    }
  }

  async function stop() {
    if (child === null) {
      setState(initialRunnerState());
      return state;
    }
    const exited = new Promise((resolve) => { resolveExit = resolve; });
    const handle = child;
    handle.kill('SIGTERM');
    const timer = setTimeout(() => {
      if (child === handle) handle.kill('SIGKILL');
      resolveExit?.();
      resolveExit = null;
    }, exitGraceMs);
    try {
      await exited;
    } finally {
      clearTimeout(timer);
    }
    setState(initialRunnerState());
    return state;
  }

  return Object.freeze({
    start,
    stop,
    getState: () => state,
    getLogTail: (limit) => logs.tail(limit),
  });
}
