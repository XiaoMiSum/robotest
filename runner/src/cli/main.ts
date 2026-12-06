import type { Readable } from 'node:stream';
import { chromium } from 'playwright';
import { loadConfig } from './config.js';
import { redactForLog } from './redaction.js';
import { formatHostStatus, type RunnerHostStatus } from './host-status.js';
import { readAccessTokenFromStdin } from './access-token.js';
import { BATCH_PROTOCOL_VERSION } from '../protocol/version.js';
import { RunnerControlClient } from '../channel/control-client.js';
import { HttpScreenshotUploader, UnavailableScreenshotUploader } from '../channel/screenshot-uploader.js';
import { BrowserActionExecutor } from '../browser/executor.js';
import { createBatchTokenVerifier } from '../session/batch-token.js';
import { SessionController } from '../session/controller.js';

export interface MainDependencies {
  /** stdin 受控通道；缺省为进程 stdin。 */
  input?: Readable;
  /** 登录态业务 access token 读取器；仅测试注入，正式运行从 stdin 读一行。 */
  readAccessToken?: (input: Readable) => Promise<string>;
  /** 生命周期状态出口；缺省写 stdout 供桌面壳解析。 */
  emitStatus?: (status: RunnerHostStatus) => void;
}

export async function main(argv: readonly string[], deps: MainDependencies = {}): Promise<number> {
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
  if (config.batchTokenIssuer === undefined || config.batchTokenPublicKeys === undefined) {
    throw new Error('必须配置 batchTokenIssuer 与 batchTokenPublicKeys');
  }

  const emitStatus = deps.emitStatus ?? ((status: RunnerHostStatus) => {
    process.stdout.write(`${formatHostStatus(status)}\n`);
  });
  // 凭据来源按模式隔离：cli 公共实例不带凭据，desktop-hosted 仅从 stdin 受控读取登录态业务 access token。
  const accessToken = config.mode === 'cli'
    ? undefined
    : await (deps.readAccessToken ?? readAccessTokenFromStdin)(deps.input ?? process.stdin);

  const verifier = createBatchTokenVerifier(config.batchTokenIssuer, config.batchTokenPublicKeys);
  // 截图复用登录态文件上传：有显式 API 基础地址才构造上传器，无地址时明确不上传。
  const uploader = config.apiBaseUrl === undefined
    ? new UnavailableScreenshotUploader()
    : new HttpScreenshotUploader(config.apiBaseUrl, accessToken === undefined ? {} : { accessToken });
  const browser = await chromium.launch({ headless: config.headless ?? true });
  try {
    const executor = new BrowserActionExecutor(browser, { proxy: config.proxy });
    let controller: SessionController | undefined;
    const client = new RunnerControlClient({
      url: config.serverUrl,
      mode: config.mode,
      runnerId: config.runnerId,
      ...(accessToken === undefined ? {} : { accessToken }),
      protocolVersion: BATCH_PROTOCOL_VERSION,
      onStatus: emitStatus,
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
