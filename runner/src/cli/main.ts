import { chromium } from 'playwright';
import { loadConfig } from './config.js';
import { redactForLog } from './redaction.js';
import { BATCH_PROTOCOL_VERSION } from '../protocol/version.js';
import { RunnerControlClient } from '../channel/control-client.js';
import { HttpScreenshotUploader } from '../channel/screenshot-uploader.js';
import { BrowserActionExecutor } from '../browser/executor.js';
import { createBatchTokenVerifier } from '../session/batch-token.js';
import { SessionController } from '../session/controller.js';

export async function main(argv: readonly string[]): Promise<number> {
  const [command, flag, value] = argv;
  if (command === '--version') {
    console.log(BATCH_PROTOCOL_VERSION);
    return 0;
  }
  if (command !== 'start' || flag !== '--config' || value === undefined) {
    console.error('用法: runner start --config <path> | runner --version');
    return 1;
  }

  const config = loadConfig(value);
  console.log(`runner: mode=${config.mode} channel=${redactForLog(config.serverUrl)} protocol=${BATCH_PROTOCOL_VERSION}`);
  if (config.mode !== 'cli') {
    console.error('runner: 当前 CLI 仅支持 cli 模式；desktop-hosted 属 WP-7.1');
    return 1;
  }
  if (config.batchTokenIssuer === undefined || config.batchTokenPublicKeys === undefined) {
    throw new Error('cli 模式必须配置 batchTokenIssuer 与 batchTokenPublicKeys');
  }

  const verifier = createBatchTokenVerifier(config.batchTokenIssuer, config.batchTokenPublicKeys);
  const uploader = new HttpScreenshotUploader(config.serverUrl);
  const browser = await chromium.launch({ headless: config.headless ?? true });
  try {
    const executor = new BrowserActionExecutor(browser, { proxy: config.proxy });
    let controller: SessionController | undefined;
    const client = new RunnerControlClient({
      url: config.serverUrl,
      mode: config.mode,
      runnerId: config.runnerId,
      sharedKey: config.sharedKey,
      protocolVersion: BATCH_PROTOCOL_VERSION,
      heartbeatState: () => controller?.heartbeatState() ?? { status: 'idle' },
    });
    controller = new SessionController(client, executor, {
      mode: config.mode,
      runnerId: () => client.currentRunnerId,
      connection: () => client.currentBinding,
      tokenVerifier: verifier,
      uploader,
      // v2 由控制面统一注册并协商版本，控制器不再另发一帧 v1 register。
      register: false,
    });
    controller.start();

    const shutdown = () => {
      console.log('runner: stopping');
      client.stop();
    };
    process.once('SIGINT', shutdown);
    process.once('SIGTERM', shutdown);
    try {
      await client.start();
      return 0;
    } finally {
      process.removeListener('SIGINT', shutdown);
      process.removeListener('SIGTERM', shutdown);
    }
  } finally {
    await browser.close();
  }
}
