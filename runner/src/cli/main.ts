import { chromium } from 'playwright';
import { loadConfigFromEnv } from './config.js';
import { createSafeLogger } from './logger.js';
import { redactForLog } from './redaction.js';
import { PROTOCOL_VERSION } from '../protocol/version.js';
import { RunnerControlClient } from '../channel/control-client.js';
import { HttpScreenshotUploader } from '../channel/screenshot-uploader.js';
import { BrowserActionExecutor } from '../browser/executor.js';
import { SessionController } from '../session/controller.js';

/** Runner 零配置文件：启动参数全部来自编排器注入的环境变量（详设 2 / 3.1）。 */
export async function main(argv: readonly string[]): Promise<number> {
  const [command] = argv;
  if (command === '--version') {
    console.log(PROTOCOL_VERSION);
    return 0;
  }
  if (command !== 'start') {
    console.error('用法: runner start（参数经环境变量注入）| runner --version');
    return 1;
  }

  const config = loadConfigFromEnv();
  const logger = createSafeLogger(config.logLevel ?? 'info', [config.taskToken]);
  logger.info(`runner: channel=${redactForLog(config.wsUrl)} protocol=${config.protocolVersion}`);

  // 截图上传地址由编排器按数据库配置注入；上传凭据在会话内下发，不依赖用户登录态。
  const uploader = new HttpScreenshotUploader(config.apiBaseUrl);
  const browser = await chromium.launch({ headless: config.headless ?? true });
  try {
    const executor = new BrowserActionExecutor(browser, { proxy: config.proxy });
    const client = new RunnerControlClient({
      url: config.wsUrl,
      taskToken: config.taskToken,
      protocolVersion: config.protocolVersion,
      maxFrameBytes: config.maxFrameBytes,
      logger,
    });
    const controller = new SessionController(client, executor, {
      uploader,
      heartbeatIntervalMs: config.heartbeatIntervalMs,
    });
    controller.start();

    const shutdown = () => {
      logger.info('runner: stopping');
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
      controller.stop();
    }
  } finally {
    await browser.close();
  }
}
