import type { RunnerChannel } from '../../src/channel/channel.js';
import type { RunnerFrame, ServerFrame } from '../../src/protocol/frames.js';

/** 本地回环通道替身：不触碰真实服务端，仅验证帧契约。 */
export class LoopbackChannel implements RunnerChannel {
  private readonly sentFrames: RunnerFrame[] = [];
  private readonly handlers: Array<(frame: ServerFrame) => void | Promise<void>> = [];
  private closed = false;

  send(frame: RunnerFrame): void {
    if (this.closed) throw new Error('channel closed');
    this.sentFrames.push(frame);
  }

  onFrame(handler: (frame: ServerFrame) => void | Promise<void>): () => void {
    this.handlers.push(handler);
    return () => {
      const index = this.handlers.indexOf(handler);
      if (index >= 0) this.handlers.splice(index, 1);
    };
  }

  close(): void {
    this.closed = true;
  }

  async emit(frame: ServerFrame): Promise<void> {
    for (const handler of [...this.handlers]) await handler(frame);
  }

  sent(): readonly RunnerFrame[] {
    return this.sentFrames;
  }

  last(): RunnerFrame | undefined {
    return this.sentFrames.at(-1);
  }

  clearSent(): void {
    this.sentFrames.length = 0;
  }
}
