import { redactForLog } from '../cli/redaction.js';
import type { RunnerChannel } from './channel.js';
import type { ConnectionIdentity } from '../protocol/connection.js';
import type { RunnerFrame, ServerFrame } from '../protocol/frames.js';
import { PROTOCOL_VERSION, type ProtocolVersion } from '../protocol/version.js';
import type { RunnerHostStatus } from '../cli/host-status.js';
import { WsRunnerChannel, isAuthRejectedHandshake, type WsChannelOptions } from './ws-channel.js';

export interface ControlClientOptions {
  url: string;
  mode: 'cli' | 'desktop-hosted';
  runnerId?: string;
  /** desktop-hosted 登录态业务 access token，由桌面壳经 stdin 受控注入；cli 不带凭据。 */
  accessToken?: string;
  /** 供桌面壳解析的结构化生命周期状态；缺省不发射。 */
  onStatus?: (status: RunnerHostStatus) => void;
  /** 注册协商版本；批次执行须显式传 v2，缺省 v1 仅注册与心跳。 */
  protocolVersion?: ProtocolVersion;
  /** 心跳状态由会话控制器提供，忙时带批次归属；缺省为空闲。 */
  heartbeatState?: () => { status: 'idle' | 'busy'; sessionId?: string };
  /** 仅测试内部回环 fixture 注入；正式 CLI 不得传入。 */
  allowInsecureLocal?: boolean;
  heartbeatIntervalMs?: number;
  connectTimeoutMs?: number;
  registerTimeoutMs?: number;
  initialBackoffMs?: number;
  maxBackoffMs?: number;
  now?: () => number;
  sleep?: (ms: number, signal: AbortSignal) => Promise<void>;
  logger?: Pick<Console, 'info' | 'warn' | 'error'>;
}

type State = 'stopped' | 'connecting' | 'registering' | 'ready' | 'backoff';

const UNRECOVERABLE_CLOSE_CODES = new Set([1008, 4401, 4403]);

function defaultSleep(ms: number, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(new Error('aborted'));
      return;
    }
    const timer = setTimeout(() => {
      signal.removeEventListener('abort', onAbort);
      resolve();
    }, ms);
    timer.unref?.();
    const onAbort = () => {
      clearTimeout(timer);
      signal.removeEventListener('abort', onAbort);
      reject(new Error('aborted'));
    };
    signal.addEventListener('abort', onAbort, { once: true });
  });
}

function sanitizeCloseReason(reason: unknown): string {
  if (typeof reason !== 'string' || reason.length === 0) return 'closed';
  // 关闭原因不可信，限制长度并脱敏。
  return redactForLog(reason.slice(0, 120));
}

/** WP-3.1 注册控制面：握手 Authorization、register/ack、15s 心跳、可中止退避重连；同时作为 v2 批次帧通道。 */
export class RunnerControlClient implements RunnerChannel {
  private readonly logger: Pick<Console, 'info' | 'warn' | 'error'>;
  private readonly now: () => number;
  private readonly sleep: (ms: number, signal: AbortSignal) => Promise<void>;
  private readonly abort = new AbortController();
  private channel: WsRunnerChannel | null = null;
  private heartbeatTimer: NodeJS.Timeout | null = null;
  private registerTimer: NodeJS.Timeout | null = null;
  private state: State = 'stopped';
  private runnerId: string | undefined;
  private binding: ConnectionIdentity | null = null;
  private backoffMs: number;
  private stopped = false;
  private unrecoverable: string | null = null;
  private failureEmitted = false;
  private readonly frameHandlers = new Set<(frame: ServerFrame) => void | Promise<void>>();
  private readonly closeHandlers = new Set<(code: number) => void>();

  constructor(private readonly options: ControlClientOptions) {
    this.logger = options.logger ?? console;
    this.now = options.now ?? Date.now;
    this.sleep = options.sleep ?? defaultSleep;
    this.runnerId = options.runnerId;
    this.backoffMs = options.initialBackoffMs ?? 1000;
  }

  get currentRunnerId(): string | undefined {
    return this.runnerId;
  }

  /** 仅 v2 register.ack 带 connectionNonce 时形成可绑定令牌的连接身份；断连即清空。 */
  get currentBinding(): ConnectionIdentity | null {
    return this.binding;
  }

  get currentState(): State {
    return this.state;
  }

  /** RunnerChannel：批次回执与控制帧共用同一条已认证连接。 */
  send(frame: RunnerFrame): void {
    const channel = this.channel;
    if (channel === null || !channel.isOpen()) throw new Error('runner control channel not connected');
    channel.send(frame);
  }

  onFrame(handler: (frame: ServerFrame) => void | Promise<void>): () => void {
    this.frameHandlers.add(handler);
    return () => { this.frameHandlers.delete(handler); };
  }

  onClose(handler: (code: number) => void): () => void {
    this.closeHandlers.add(handler);
    return () => { this.closeHandlers.delete(handler); };
  }

  close(): void {
    this.stop();
  }

  async start(): Promise<void> {
    if (this.options.mode === 'desktop-hosted' && !this.options.accessToken) {
      throw new Error('desktop-hosted mode requires access token');
    }
    if (!this.options.allowInsecureLocal && !this.options.url.startsWith('wss://')) {
      throw new Error('formal CLI requires wss://');
    }
    this.stopped = false;
    this.unrecoverable = null;
    this.failureEmitted = false;
    this.state = 'connecting';
    while (!this.stopped && !this.unrecoverable) {
      try {
        await this.connectOnce();
        this.backoffMs = this.options.initialBackoffMs ?? 1000;
        await this.waitUntilDisconnected();
      } catch (err) {
        this.cleanupConnection();
        if (this.stopped || this.unrecoverable) break;
        if (isAuthRejectedHandshake(err)) {
          this.unrecoverable = 'auth_rejected';
          this.emitStatus({ event: 'failed', summary: 'registration credential rejected' });
          this.logger.warn(`[runner] control connection rejected: ${redactForLog(err instanceof Error ? err.message : 'handshake rejected')}`);
          break;
        }
        const msg = redactForLog(err instanceof Error ? err.message : 'connect failed');
        this.logger.warn(`[runner] control connection failed: ${msg}`);
      }
      if (this.stopped || this.unrecoverable) break;
      await this.backoff();
    }
    this.cleanupConnection();
    this.state = 'stopped';
  }

  stop(): void {
    const wasActive = this.state === 'ready' || this.state === 'registering';
    this.stopped = true;
    this.state = 'stopped';
    this.abort.abort();
    this.cleanupConnection();
    if (wasActive) this.emitStatus({ event: 'offline' });
  }

  private emitStatus(status: RunnerHostStatus): void {
    if (status.event === 'failed') {
      if (this.failureEmitted) return;
      this.failureEmitted = true;
    }
    this.options.onStatus?.(status);
  }

  private async connectOnce(): Promise<void> {
    this.state = 'connecting';
    const headers: Record<string, string> = {};
    // cli 公共实例不带 Authorization；desktop-hosted 用登录态业务 access token 验签并取归属。
    if (this.options.mode === 'desktop-hosted' && this.options.accessToken) {
      headers['Authorization'] = `Bearer ${this.options.accessToken}`;
    }

    const channel = new WsRunnerChannel({
      url: this.options.url,
      headers,
      allowInsecureLocal: this.options.allowInsecureLocal,
      connectTimeoutMs: this.options.connectTimeoutMs ?? 10_000,
      signal: this.abort.signal,
    } satisfies WsChannelOptions);
    this.channel = channel;

    let resolveDisconnect: () => void = () => undefined;
    const disconnected = new Promise<void>((resolve) => { resolveDisconnect = resolve; });
    this.disconnectPromise = disconnected;

    channel.onFrame((frame) => {
      if (this.channel !== channel) return;
      this.handleFrame(frame, channel, resolveDisconnect);
    });
    channel.onClose((code) => {
      if (this.channel !== channel) return;
      if (UNRECOVERABLE_CLOSE_CODES.has(code)) {
        this.unrecoverable = `closed:${code}`;
        this.emitStatus({ event: 'failed', summary: `control channel rejected: ${code}` });
      }
      this.logger.warn(`[runner] control channel closed code=${code}`);
      this.binding = null;
      this.clearHeartbeat();
      this.clearRegisterTimer();
      this.channel = null;
      for (const handler of [...this.closeHandlers]) handler(code);
      resolveDisconnect?.();
    });

    await channel.connect();
    if (this.stopped) {
      channel.close();
      resolveDisconnect?.();
      return;
    }
    this.state = 'registering';
    this.emitStatus({ event: 'registering' });
    this.sendRegister(channel);
    this.armRegisterTimeout(channel, resolveDisconnect);
  }

  private disconnectPromise: Promise<void> | null = null;

  private async waitUntilDisconnected(): Promise<void> {
    if (this.disconnectPromise) await this.disconnectPromise;
  }

  private sendRegister(channel: WsRunnerChannel): void {
    const frame: RunnerFrame = {
      type: 'register',
      ts: new Date(this.now()).toISOString(),
      payload: {
        mode: this.options.mode,
        protocolVersion: this.options.protocolVersion ?? PROTOCOL_VERSION,
        ...(this.runnerId ? { runnerId: this.runnerId } : {}),
      },
    };
    channel.send(frame);
  }

  private armRegisterTimeout(channel: WsRunnerChannel, resolveDisconnect: (() => void) | null): void {
    this.clearRegisterTimer();
    const ms = this.options.registerTimeoutMs ?? 10_000;
    this.registerTimer = setTimeout(() => {
      if (this.channel !== channel) return;
      this.logger.warn('[runner] register ack timeout');
      this.clearRegisterTimer();
      channel.close();
      resolveDisconnect?.();
    }, ms);
    this.registerTimer.unref?.();
  }

  private handleFrame(frame: ServerFrame, channel: WsRunnerChannel, resolveDisconnect: (() => void) | null): void {
    if (frame.type === 'register.ack') {
      if (this.state !== 'registering') return;
      const runnerId = frame.payload.runnerId;
      if (typeof runnerId === 'string' && runnerId.length > 0) this.runnerId = runnerId;
      const owner = frame.payload.owner;
      const ownerId = typeof owner === 'string' && owner.length > 0 ? owner : null;
      const nonce = frame.payload.connectionNonce;
      this.binding = typeof runnerId === 'string' && runnerId.length > 0
        && typeof nonce === 'string' && nonce.length > 0
        ? { runnerId, mode: this.options.mode, ownerId, connectionNonce: nonce }
        : null;
      this.clearRegisterTimer();
      this.state = 'ready';
      this.logger.info(`[runner] registered runnerId=${redactForLog(this.runnerId ?? 'unknown')}`);
      this.emitStatus({
        event: 'online',
        runnerId: this.runnerId ?? 'unknown',
        at: new Date(this.now()).toISOString(),
      });
      this.startHeartbeat(channel);
      return;
    }
    if (frame.type === 'error') {
      const code = typeof frame.payload.code === 'string' ? frame.payload.code : 'UNKNOWN';
      if (code === 'PROTOCOL_VERSION') this.unrecoverable = 'protocol_incompatible';
      if (code === 'WS_PROTOCOL_INVALID' && this.state === 'registering') this.unrecoverable = 'policy_rejected';
      this.logger.warn(`[runner] server error code=${redactForLog(code)}`);
      if (this.unrecoverable) {
        this.emitStatus({ event: 'failed', summary: `server error: ${code}` });
        channel.close();
        resolveDisconnect?.();
      }
      return;
    }
    // 注册 / 错误已在上面消费；其余批次帧交由会话控制器，不记录原始帧。
    for (const handler of [...this.frameHandlers]) {
      void Promise.resolve(handler(frame)).catch((err) => {
        this.logger.warn(`[runner] batch frame handler failed: ${redactForLog(err instanceof Error ? err.message : 'unknown')}`);
      });
    }
  }

  private startHeartbeat(channel: WsRunnerChannel): void {
    this.clearHeartbeat();
    const interval = this.options.heartbeatIntervalMs ?? 15_000;
    this.heartbeatTimer = setInterval(() => {
      if (this.stopped || this.unrecoverable) return;
      if (!channel.isOpen() || !this.runnerId) return;
      const state = this.options.heartbeatState?.() ?? { status: 'idle' };
      const at = new Date(this.now()).toISOString();
      const frame: RunnerFrame = {
        type: 'heartbeat',
        ts: at,
        payload: {
          runnerId: this.runnerId,
          ...state,
        },
      };
      try {
        channel.send(frame);
        this.emitStatus({ event: 'heartbeat', at });
      } catch (err) {
        this.logger.warn(`[runner] heartbeat send failed: ${redactForLog(err instanceof Error ? err.message : 'unknown')}`);
      }
    }, interval);
    this.heartbeatTimer.unref?.();
  }

  private async backoff(): Promise<void> {
    const ms = this.backoffMs;
    this.backoffMs = Math.min(ms * 2, this.options.maxBackoffMs ?? 30_000);
    this.state = 'backoff';
    this.logger.info(`[runner] reconnect in ${ms}ms`);
    try {
      await this.sleep(ms, this.abort.signal);
    } catch {
      // abort -> stop
    }
  }

  private clearHeartbeat(): void {
    if (this.heartbeatTimer) clearInterval(this.heartbeatTimer);
    this.heartbeatTimer = null;
  }

  private clearRegisterTimer(): void {
    if (this.registerTimer) clearTimeout(this.registerTimer);
    this.registerTimer = null;
  }

  private cleanupConnection(): void {
    this.clearHeartbeat();
    this.clearRegisterTimer();
    this.binding = null;
    this.channel?.close();
    this.channel = null;
  }
}
