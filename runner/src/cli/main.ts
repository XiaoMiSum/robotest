import { loadConfig } from './config.js';
import { redactForLog } from './redaction.js';
import { PROTOCOL_VERSION } from '../protocol/version.js';
import { RunnerControlClient } from '../channel/control-client.js';

export async function main(argv: readonly string[]): Promise<number> {
  const [command, flag, value] = argv;
  if (command === '--version') {
    console.log(PROTOCOL_VERSION);
    return 0;
  }
  if (command !== 'start' || flag !== '--config' || value === undefined) {
    console.error('用法: runner start --config <path> | runner --version');
    return 1;
  }

  const config = loadConfig(value);
  console.log(`runner: mode=${config.mode} channel=${redactForLog(config.serverUrl)} protocol=${PROTOCOL_VERSION}`);
  if (config.mode !== 'cli') {
    console.error('runner: 当前 CLI 仅支持注册控制面 cli 模式；desktop-hosted 属 WP-7.1');
    return 1;
  }

  const client = new RunnerControlClient({
    url: config.serverUrl,
    mode: config.mode,
    runnerId: config.runnerId,
    sharedKey: config.sharedKey,
  });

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
}
