import type { RunnerMode } from './frames.js';

/** 当前已认证注册连接的绑定身份：断连即丢弃，重连换发 connectionNonce（详设 3.2.1 / 3.3.1）。 */
export interface ConnectionIdentity {
  runnerId: string;
  mode: RunnerMode;
  ownerId: string | null;
  connectionNonce: string;
}
