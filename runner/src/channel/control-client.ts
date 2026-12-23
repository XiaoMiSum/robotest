import { redactForLog } from '../cli/redaction.js';
import type { RunnerLogger } from '../cli/logger.js';
import type { RunnerChannel } from './channel.js';
import type { RunnerFrame, ServerFrame } from '../protocol/frames.js';
import { PROTOCOL_VERSION, type ProtocolVersion } from '../protocol/version.js';
import { WsRunnerChannel, type WsChannelOptions } from './ws-channel.js';

export interface ControlClientOptions {
  /** 通道完整地址（含 /ws/runner）。 */
  url: string;
  /** 一次性任务令牌；仅用于握手头，不进日志。 */
  taskToken: string;
  protocolVersion?: ProtocolVersion;
  maxFrameBytes?: number;
  connectTimeoutMs?: number;
  now?: () => number;
  logger?: RunnerLogger;
}

type State = 'stopped' | 'connecting' | 'connected';

const PROTOCOL_ERROR_CODES = new Set(['PROTOCOL_VERSION', 'WS_PROTOCOL_INVALID']);

/** 一次性任务通道客户端：单连接握手、无注册帧、无空闲心跳、断连不重连。 */
export class RunnerControlClient implements RunnerChannel {
  private readonly logger: RunnerLogger;
  private readonly abort = new AbortController();
  private channel: WsRunnerChannel | null = null;
  private state: State = 'stopped';
  private stopped = false;
  private resolveDisconnect: (() => void) | null = null;
  private readonly frameHandlers = new Set<(frame: ServerFrame) => void | Promise<void>>();
  private readonly closeHandlers = new Set<(code: number) => void>();

  constructor(private readonly options: ControlClientOptions) {
    this.logger = options.logger ?? console;
  }

  get currentState(): State {
    return this.state;
  }

  /** RunnerChannel：会话回执复用同一条已鉴权连接。 */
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

  /** 建立单次出站连接并等待连接结束；握手被拒或连接失败直接抛出，不重连。 */
  async start(): Promise<void> {
    const protocolVersion = this.options.protocolVersion ?? PROTOCOL_VERSION;
    this.stopped = false;
    this.state = 'connecting';

    const headers: Record<string, string> = {
      Authorization: `Bearer ${this.options.taskToken}`,
      'X-Runner-Protocol-Version': protocolVersion,
    };
    const channel = new WsRunnerChannel({
      url: this.options.url,
      headers,
      connectTimeoutMs: this.options.connectTimeoutMs ?? 10_000,
      signal: this.abort.signal,
      ...(this.options.maxFrameBytes === undefined ? {} : { maxFrameBytes: this.options.maxFrameBytes }),
      logger: this.logger,
    } satisfies WsChannelOptions);
    this.channel = channel;

    let resolveDisconnect: () => void = () => undefined;
    const disconnected = new Promise<void>((resolve) => { resolveDisconnect = resolve; });
    this.resolveDisconnect = resolveDisconnect;

    channel.onFrame((frame) => {
      if (this.channel !== channel) return;
      this.handleFrame(frame, channel);
    });
    channel.onClose((code) => {
      if (this.channel !== channel) return;
      this.logger.warn(`[runner] control channel closed code=${code}`);
      this.channel = null;
      this.state = 'stopped';
      this.resolveDisconnect = null;
      for (const handler of [...this.closeHandlers]) handler(code);
      resolveDisconnect();
    });

    try {
      await channel.connect();
    } catch (err) {
      if (this.channel === channel) this.channel = null;
      this.state = 'stopped';
      this.resolveDisconnect = null;
      resolveDisconnect();
      throw new Error(redactForLog(err instanceof Error ? err.message : 'runner connect failed'));
    }
    if (this.stopped) {
      channel.close();
      this.resolveDisconnect = null;
      resolveDisconnect();
      return;
    }
    this.state = 'connected';
    this.logger.info(`[runner] connected protocol=${protocolVersion}`);
    await disconnected;
  }

  stop(): void {
    this.stopped = true;
    this.abort.abort();
    this.state = 'stopped';
    const channel = this.channel;
    if (channel === null) {
      this.resolveDisconnect?.();
      this.resolveDisconnect = null;
      return;
    }
    channel.close();
  }

  private handleFrame(frame: ServerFrame, channel: WsRunnerChannel): void {
    if (frame.type === 'error') {
      const code = typeof frame.payload.code === 'string' ? frame.payload.code : 'UNKNOWN';
      this.logger.warn(`[runner] server error code=${redactForLog(code)}`);
      if (PROTOCOL_ERROR_CODES.has(code)) channel.close(1008, 'protocol error');
      return;
    }
    for (const handler of [...this.frameHandlers]) {
      void Promise.resolve(handler(frame)).catch((err) => {
        this.logger.warn(`[runner] batch frame handler failed: ${redactForLog(err instanceof Error ? err.message : 'unknown')}`);
      });
    }
  }
}
