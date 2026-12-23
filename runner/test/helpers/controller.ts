import type { ScreenshotUploadRequest, ScreenshotUploader } from '../../src/channel/screenshot-uploader.js';
import { SessionController } from '../../src/session/controller.js';
import type { ActionExecutor } from '../../src/session/executor.js';
import { FIXED_NOW_MS } from './ids.js';
import { LoopbackChannel } from './loopback-channel.js';
import { StubExecutor } from './stub-executor.js';

export const TEST_SCREENSHOT_REF = 'b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3';

export class RecordingUploader implements ScreenshotUploader {
  readonly requests: ScreenshotUploadRequest[] = [];
  nextRef = TEST_SCREENSHOT_REF;
  fail = false;

  async upload(request: ScreenshotUploadRequest): Promise<string> {
    this.requests.push(request);
    if (this.fail) throw new Error('upload failed');
    return this.nextRef;
  }
}

export interface TestControllerOptions<T extends ActionExecutor = StubExecutor> {
  now?: number;
  executor?: T;
  uploader?: RecordingUploader;
  /** 自动心跳间隔；契约测试默认关闭，手动调用 controller.heartbeat。 */
  heartbeatIntervalMs?: number;
}

/** 本地回环控制器装配：上传用测试替身，不接触真实服务、浏览器或对象存储。 */
export function createTestController<T extends ActionExecutor = StubExecutor>(
  options: TestControllerOptions<T> = {},
) {
  const channel = new LoopbackChannel();
  const executor: T = options.executor ?? (new StubExecutor() as unknown as T);
  const uploader = options.uploader ?? new RecordingUploader();
  const controller = new SessionController(channel, executor, {
    uploader,
    heartbeatIntervalMs: options.heartbeatIntervalMs ?? 0,
    now: () => options.now ?? FIXED_NOW_MS,
  });
  return { channel, executor, controller, uploader };
}
