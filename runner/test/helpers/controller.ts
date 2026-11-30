import type { ScreenshotUploadRequest, ScreenshotUploader } from '../../src/channel/screenshot-uploader.js';
import type { ConnectionIdentity } from '../../src/protocol/connection.js';
import type { RunnerMode } from '../../src/protocol/frames.js';
import type { BatchTokenVerifier } from '../../src/session/batch-token.js';
import { SessionController } from '../../src/session/controller.js';
import type { ActionExecutor } from '../../src/session/executor.js';
import { AcceptingTokenVerifier, DEFAULT_TOKEN_FIXTURE } from './batch-token.js';
import { CONNECTION_NONCE, FIXED_NOW_MS, OWNER_ID, RUNNER_ID } from './ids.js';
import { LoopbackChannel } from './loopback-channel.js';
import { StubExecutor } from './stub-executor.js';

export const TEST_SCREENSHOT_REF = 'ai-ui/70d00cf4-5fe6-47c5-922c-f59c33c78826/'
  + 'c543da03-748f-4619-962a-e984d072898c/b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3.png';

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
  mode?: RunnerMode;
  ownerId?: string | null;
  nonce?: string;
  now?: number;
  executor?: T;
  verifier?: BatchTokenVerifier;
  uploader?: RecordingUploader;
}

/** 本地回环控制器装配：令牌验签与上传均用测试替身，不接触真实服务、浏览器或对象存储。 */
export function createTestController<T extends ActionExecutor = StubExecutor>(
  options: TestControllerOptions<T> = {},
) {
  const mode = options.mode ?? 'cli';
  const channel = new LoopbackChannel();
  const executor: T = options.executor ?? (new StubExecutor() as unknown as T);
  const tokens = DEFAULT_TOKEN_FIXTURE;
  const binding: { current: ConnectionIdentity | null } = {
    current: {
      runnerId: RUNNER_ID,
      mode,
      ownerId: mode === 'cli' ? null : options.ownerId ?? OWNER_ID,
      connectionNonce: options.nonce ?? CONNECTION_NONCE,
    },
  };
  const uploader = options.uploader ?? new RecordingUploader();
  const controller = new SessionController(channel, executor, {
    mode,
    runnerId: () => RUNNER_ID,
    connection: () => binding.current,
    tokenVerifier: options.verifier ?? new AcceptingTokenVerifier(),
    uploader,
    now: () => options.now ?? FIXED_NOW_MS,
  });
  return { channel, executor, controller, tokens, binding, uploader };
}
