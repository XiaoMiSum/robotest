import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { RunnerControlClient } from '../../src/channel/control-client.js';
import { BATCH_PROTOCOL_VERSION } from '../../src/protocol/version.js';
import { SessionController } from '../../src/session/controller.js';
import { AcceptingTokenVerifier } from '../helpers/batch-token.js';
import { RecordingUploader } from '../helpers/controller.js';
import { CONNECTION_NONCE, RUNNER_ID, SESSION_ID, sessionStart } from '../helpers/frames.js';
import { startMockRunnerServer, type MockRunnerServer } from '../helpers/mock-runner-server.js';
import { StubExecutor } from '../helpers/stub-executor.js';

async function sleep(ms: number): Promise<void> {
  await new Promise((resolve) => setTimeout(resolve, ms));
}

async function waitFor(read: () => boolean, limit = 100): Promise<void> {
  for (let i = 0; i < limit && !read(); i += 1) await sleep(10);
}

describe('CLI v2 批次接线（本地回环 WSS）', () => {
  it('v2 注册后同一连接消费会话帧并回执，心跳带批次归属', async () => {
    const key = 'shared-secret-12345678901234567890';
    let server: MockRunnerServer | undefined;
    let client: RunnerControlClient | undefined;
    let controller: SessionController | undefined;
    try {
      server = await startMockRunnerServer({
        expectedAuthorization: `Bearer ${key}`,
        onRegister: (_frame, ws) => {
          server?.send(ws, {
            type: 'register.ack', ts: new Date().toISOString(),
            payload: { runnerId: RUNNER_ID, owner: null, protocolVersion: 'v2', connectionNonce: CONNECTION_NONCE },
          });
        },
      });
      const executor = new StubExecutor();
      client = new RunnerControlClient({
        url: server.url, mode: 'cli', sharedKey: key, allowInsecureLocal: true,
        protocolVersion: BATCH_PROTOCOL_VERSION, heartbeatIntervalMs: 60_000,
      });
      controller = new SessionController(client, executor, {
        mode: 'cli',
        runnerId: () => client?.currentRunnerId,
        connection: () => client?.currentBinding ?? null,
        tokenVerifier: new AcceptingTokenVerifier(),
        uploader: new RecordingUploader(),
        // 控制面统一注册并协商 v2，控制器不再多发一帧 v1 register。
        register: false,
        now: () => Date.now(),
      });
      controller.start();
      void client.start();

      await waitFor(() => client?.currentState === 'ready');
      assert.equal(client.currentState, 'ready');
      const register = server.received.find((frame) => frame['type'] === 'register');
      const payload = register?.['payload'] as Record<string, unknown> | undefined;
      assert.equal(payload?.['protocolVersion'], 'v2');
      assert.deepEqual(client.currentBinding, {
        runnerId: RUNNER_ID, mode: 'cli', ownerId: null, connectionNonce: CONNECTION_NONCE,
      });

      const ws = server.connections[0];
      assert.ok(ws !== undefined);
      server.send(ws, { type: 'session.start', ts: new Date().toISOString(), payload: sessionStart() });
      await waitFor(() => server?.received.some((frame) => frame['type'] === 'session.ready') === true);
      assert.ok(server.received.some((frame) => frame['type'] === 'session.ready'));
      assert.equal(controller.heartbeatState().status, 'busy');
      assert.equal(controller.heartbeatState().sessionId, SESSION_ID);

      server.send(ws, {
        type: 'action.execute', ts: new Date().toISOString(),
        payload: { sessionId: SESSION_ID, action: 'click', params: { refHint: { text: '登录' } }, budgetSeq: 7 },
      });
      await waitFor(() => server?.received.some((frame) => frame['type'] === 'action.result') === true);
      const result = server.received.find((frame) => frame['type'] === 'action.result');
      assert.equal((result?.['payload'] as Record<string, unknown> | undefined)?.['budgetSeq'], 7);
      assert.equal(executor.calls[0]?.action, 'click');

      server.send(ws, {
        type: 'session.end', ts: new Date().toISOString(),
        payload: { sessionId: SESSION_ID, reason: 'done' },
      });
      await waitFor(() => server?.received.some((frame) => frame['type'] === 'session.closed') === true);
      assert.ok(server.received.some((frame) => frame['type'] === 'session.closed'));
      assert.equal(controller.heartbeatState().status, 'idle');
    } finally {
      client?.stop();
      await server?.close();
    }
  });
});
