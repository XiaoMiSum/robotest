import type { RunnerFrame, ServerFrame } from '../protocol/frames.js';

/** 传输无关通道：真实 WSS 适配器待 Server P3 契约确认后实现。 */
export interface RunnerChannel {
  send(frame: RunnerFrame): void;
  onFrame(handler: (frame: ServerFrame) => void | Promise<void>): () => void;
  onClose?(handler: (code: number) => void): () => void;
  close(): void;
}
