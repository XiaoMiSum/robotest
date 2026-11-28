import { Redactor } from './redaction.js';
import { loadConfig } from './config.js';
import { PROTOCOL_VERSION } from '../protocol/version.js';

export function main(argv: readonly string[]): number {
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
  const redactor = new Redactor();
  if (config.sharedKey !== undefined) redactor.remember(config.sharedKey);
  console.log(`runner: mode=${config.mode} channel=${redactor.redact(config.serverUrl)} protocol=${PROTOCOL_VERSION}`);
  // 真实 WSS 适配器依赖 Server P3 的握手与分派契约，未确认前不臆造实现（详设 3.1）。
  console.log('runner: 通道适配器待 Server P3 契约确认；当前仅协议与观察契约测试可用');
  return 0;
}
