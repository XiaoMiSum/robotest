import type { Readable } from 'node:stream';

export const OWNER_TOKEN_TIMEOUT_MS = 10_000;
const MAX_LINE_LENGTH = 8192;

/**
 * ownerToken 只经 stdin 这一条受控通道进入进程：不落配置文件、不进命令行参数、不写日志。
 * 只读取第一行即停止监听，进程其余生命周期不再消费 stdin。
 */
export function readOwnerTokenFromStdin(
  input: Readable,
  timeoutMs: number = OWNER_TOKEN_TIMEOUT_MS,
): Promise<string> {
  return new Promise((resolve, reject) => {
    let buffer = '';
    let settled = false;

    const cleanup = (): void => {
      input.removeListener('data', onData);
      input.removeListener('end', onEnd);
      input.removeListener('error', onError);
      clearTimeout(timer);
    };

    const settle = (finish: () => void): void => {
      if (settled) return;
      settled = true;
      cleanup();
      finish();
    };

    const onData = (chunk: Buffer | string): void => {
      buffer += chunk.toString();
      const newline = buffer.indexOf('\n');
      if (newline < 0) {
        if (buffer.length > MAX_LINE_LENGTH) settle(() => reject(new Error('ownerToken 输入过长')));
        return;
      }
      const token = buffer.slice(0, newline).replace(/\r$/, '').trim();
      settle(() => {
        if (token === '') reject(new Error('ownerToken 为空'));
        else resolve(token);
      });
    };
    const onEnd = (): void => settle(() => reject(new Error('stdin 在 ownerToken 到达前关闭')));
    const onError = (): void => settle(() => reject(new Error('stdin 读取失败')));
    const timer = setTimeout(() => settle(() => reject(new Error('等待 ownerToken 超时'))), timeoutMs);
    timer.unref?.();

    input.on('data', onData);
    input.once('end', onEnd);
    input.once('error', onError);
    input.resume();
  });
}
