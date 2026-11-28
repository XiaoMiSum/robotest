import WebSocket from 'ws';
import type { ClientRequest, IncomingMessage } from 'node:http';
import type { RunnerChannel } from './channel.js';
import type { RunnerFrame, ServerFrame } from '../protocol/frames.js';
import { isServerFrame } from '../protocol/validate.js';
import { redactForLog } from '../cli/redaction.js';

export interface WsChannelOptions {
  url: string;
  headers?: Record<string, string>;
  /** 仅测试内部回环 fixture 注入；正式 CLI 不得传入。 */
  allowInsecureLocal?: boolean;
  connectTimeoutMs?: number;
  signal?: AbortSignal;
}

export class WsHandshakeError extends Error {
  readonly statusCode: number | undefined;

  constructor(message: string, statusCode?: number) {
    super(message);
    this.name = 'WsHandshakeError';
    this.statusCode = statusCode;
  }
}

export function isAuthRejectedHandshake(err: unknown): boolean {
  return err instanceof WsHandshakeError && (err.statusCode === 401 || err.statusCode === 403);
}

function assertAllowedUrl(url: string, allowInsecureLocal: boolean): URL {
  let parsed: URL;
  try {
    parsed = new URL(url);
  } catch {
    throw new Error('invalid runner url');
  }
  const secure = parsed.protocol === 'wss:';
  const localInsecure = parsed.protocol === 'ws:' && allowInsecureLocal
    && (parsed.hostname === '127.0.0.1' || parsed.hostname === 'localhost' || parsed.hostname === '::1');
  if (!secure && !localInsecure) {
    throw new Error('runner control channel requires wss:// (ws:// only for internal loopback tests)');
  }
  if (parsed.username || parsed.password) {
    throw new Error('runner url must not contain credentials');
  }
  return parsed;
}

/** WP-3.1 注册控制面传输；不跟随重定向，不记录凭据/原始帧。 */
export class WsRunnerChannel implements RunnerChannel {
  private readonly handlers: Array<(frame: ServerFrame) => void | Promise<void>> = [];
  private readonly closeHandlers: Array<(code: number) => void> = [];
  private socket: WebSocket | null = null;
  private closed = false;

  constructor(private readonly options: WsChannelOptions) {}

  async connect(): Promise<void> {
    if (this.closed) throw new Error('channel closed');
    const url = assertAllowedUrl(this.options.url, this.options.allowInsecureLocal === true);
    const timeoutMs = this.options.connectTimeoutMs ?? 10_000;
    const signal = this.options.signal;

    await new Promise<void>((resolve, reject) => {
      if (signal?.aborted) {
        reject(new WsHandshakeError('runner connect aborted'));
        return;
      }

      const ws = new WebSocket(url, {
        headers: this.options.headers,
        followRedirects: false,
        rejectUnauthorized: true,
        handshakeTimeout: timeoutMs,
      });
      let settled = false;

      const cleanup = () => {
        clearTimeout(timer);
        signal?.removeEventListener('abort', onAbort);
        ws.removeListener('open', onOpen);
        ws.removeListener('error', onError);
        ws.removeListener('unexpected-response', onUnexpectedResponse);
      };
      const fail = (err: Error) => {
        if (settled) return;
        settled = true;
        cleanup();
        // 终止后 ws 可能异步发出 error；已移除监听器，补 no-op 防止未处理异常。
        ws.on('error', () => undefined);
        try { ws.terminate(); } catch { /* ignore */ }
        reject(err);
      };
      const timer = setTimeout(() => fail(new WsHandshakeError('runner connect timeout')), timeoutMs);
      timer.unref?.();

      const onAbort = () => fail(new WsHandshakeError('runner connect aborted'));
      signal?.addEventListener('abort', onAbort, { once: true });

      const onUnexpectedResponse = (_req: ClientRequest, res: IncomingMessage) => {
        const status = res.statusCode;
        // 只提取状态码；响应体/headers 不可信且可能含敏感信息，不读取不记录。
        res.resume();
        const message = status === 401 || status === 403
          ? `runner handshake rejected (${status})`
          : 'runner connect failed';
        fail(new WsHandshakeError(message, status));
      };

      const onOpen = () => {
        if (settled) return;
        settled = true;
        cleanup();
        this.socket = ws;
        ws.on('message', (data) => this.handleMessage(data));
        ws.on('error', (err) => {
          // 连接后 error 也需监听，避免未处理错误；不暴露原始错误对象。
          console.warn(`[runner] channel error: ${redactForLog(err instanceof Error ? err.message : 'unknown')}`);
        });
        ws.on('close', (code) => {
          if (this.socket === ws) this.socket = null;
          for (const handler of [...this.closeHandlers]) handler(code);
        });
        resolve();
      };

      const onError = () => {
        fail(new WsHandshakeError('runner connect failed'));
      };

      ws.once('open', onOpen);
      ws.once('error', onError);
      ws.once('unexpected-response', onUnexpectedResponse);
    });
  }

  private handleMessage(data: WebSocket.RawData): void {
    let text: string;
    try {
      text = typeof data === 'string' ? data : Buffer.isBuffer(data) ? data.toString('utf8') : Buffer.from(data as ArrayBuffer).toString('utf8');
    } catch {
      return;
    }
    let parsed: unknown;
    try {
      parsed = JSON.parse(text);
    } catch {
      return;
    }
    if (!isServerFrame(parsed)) return;
    for (const handler of [...this.handlers]) {
      void Promise.resolve(handler(parsed)).catch((err) => {
        console.warn(`[runner] frame handler error: ${redactForLog(err instanceof Error ? err.message : 'unknown')}`);
      });
    }
  }

  send(frame: RunnerFrame): void {
    const ws = this.socket;
    if (this.closed || ws === null || ws.readyState !== WebSocket.OPEN) {
      throw new Error('runner channel not connected');
    }
    ws.send(JSON.stringify(frame));
  }

  onFrame(handler: (frame: ServerFrame) => void | Promise<void>): () => void {
    this.handlers.push(handler);
    return () => {
      const index = this.handlers.indexOf(handler);
      if (index >= 0) this.handlers.splice(index, 1);
    };
  }

  onClose(handler: (code: number) => void): () => void {
    this.closeHandlers.push(handler);
    return () => {
      const index = this.closeHandlers.indexOf(handler);
      if (index >= 0) this.closeHandlers.splice(index, 1);
    };
  }

  isOpen(): boolean {
    return !this.closed && this.socket?.readyState === WebSocket.OPEN;
  }

  close(): void {
    this.closed = true;
    const ws = this.socket;
    this.socket = null;
    if (ws && (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING)) {
      try { ws.close(1000, 'client stop'); } catch { ws.terminate(); }
    }
  }
}
