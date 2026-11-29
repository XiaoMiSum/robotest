import assert from 'node:assert/strict';
import { generateKeyPairSync } from 'node:crypto';
import { describe, it } from 'node:test';
import {
  BatchTokenReplayGuard,
  createBatchTokenVerifier,
  type BatchTokenContext,
} from '../../src/session/batch-token.js';
import { createTokenFixture, FIXED_NOW_MS } from '../helpers/batch-token.js';
import { createTestController } from '../helpers/controller.js';
import {
  CONNECTION_NONCE,
  OWNER_ID,
  RUNNER_ID,
  SESSION_ID,
  serverFrame,
  sessionStart,
  TASK_ID,
} from '../helpers/frames.js';

function context(overrides: Partial<BatchTokenContext> = {}): BatchTokenContext {
  return {
    nowMs: FIXED_NOW_MS,
    binding: { runnerId: RUNNER_ID, mode: 'cli', ownerId: null, connectionNonce: CONNECTION_NONCE },
    sessionId: SESSION_ID,
    taskId: TASK_ID,
    mode: 'cli',
    readOnly: true,
    ...overrides,
  };
}

describe('启动令牌验签与绑定（详设 3.3.1）', () => {
  it('Ed25519 签名与声明有效时接受，且只从受信任 kid 选键', () => {
    const fixture = createTokenFixture();
    const verified = fixture.verifier.verify(fixture.sign(), context());
    assert.equal(verified.ok, true);
    if (verified.ok) {
      assert.equal(verified.claims.sessionId, SESSION_ID);
      assert.equal(verified.claims.ownerId, null);
    }
    assert.equal(fixture.verifier.verify(fixture.sign({}, { kid: 'unknown' }), context()).ok, false);
    assert.equal(fixture.verifier.verify(fixture.sign({}, { key: createTokenFixture().privateKey }), context()).ok, false);
  });

  it('拒绝其他算法、类型、内嵌公钥与取钥指示', () => {
    const fixture = createTokenFixture();
    assert.equal(fixture.verifier.verify(fixture.sign({}, { alg: 'HS256' }), context()).ok, false);
    assert.equal(fixture.verifier.verify(fixture.sign({}, { typ: 'JWT' }), context()).ok, false);
    assert.equal(fixture.verifier.verify(fixture.sign({}, { extraHeader: { jwk: { kty: 'OKP' } } }), context()).ok, false);
    assert.equal(fixture.verifier.verify(fixture.sign({}, { extraHeader: { jku: 'https://evil.example.com' } }), context()).ok, false);
    assert.equal(fixture.verifier.verify('not-a-jws', context()).ok, false);
  });

  it('拒绝错签发方、错受众、超窗有效期与到期令牌', () => {
    const fixture = createTokenFixture();
    const iat = Math.floor(FIXED_NOW_MS / 1000);
    assert.equal(fixture.verifier.verify(fixture.sign({ iss: 'https://evil.example.com' }), context()).ok, false);
    assert.equal(fixture.verifier.verify(fixture.sign({ aud: 'other' }), context()).ok, false);
    assert.equal(fixture.verifier.verify(fixture.sign({ exp: iat }), context()).ok, false);
    assert.equal(fixture.verifier.verify(fixture.sign({ exp: iat + 31 }), context()).ok, false);
    assert.equal(fixture.verifier.verify(fixture.sign({ iat: iat + 6, exp: iat + 26 }), context()).ok, false);
    assert.equal(fixture.verifier.verify(fixture.sign(), context({ nowMs: (iat + 20) * 1000 })).ok, false);
  });

  it('绑定 runnerId / nonce / sessionId / taskId / mode，任一不符即拒绝', () => {
    const fixture = createTokenFixture();
    const token = fixture.sign();
    assert.equal(fixture.verifier.verify(token, context({
      binding: { runnerId: RUNNER_ID, mode: 'cli', ownerId: null, connectionNonce: 'other' },
    })).ok, false);
    assert.equal(fixture.verifier.verify(token, context({ sessionId: 'other-session' })).ok, false);
    assert.equal(fixture.verifier.verify(token, context({ taskId: 'other-task' })).ok, false);
    assert.equal(fixture.verifier.verify(token, context({ mode: 'desktop-hosted' })).ok, false);
    assert.equal(fixture.verifier.verify(token, context({
      binding: { runnerId: 'other-runner', mode: 'cli', ownerId: null, connectionNonce: CONNECTION_NONCE },
    })).ok, false);
  });

  it('专属实例按 ownerId 判定归属；共享实例要求 ownerId=null 且只读', () => {
    const fixture = createTokenFixture();
    const desktop = context({
      binding: { runnerId: RUNNER_ID, mode: 'desktop-hosted', ownerId: OWNER_ID, connectionNonce: CONNECTION_NONCE },
      mode: 'desktop-hosted',
    });
    assert.equal(fixture.verifier.verify(fixture.sign({ mode: 'desktop-hosted', ownerId: OWNER_ID }), desktop).ok, true);
    assert.deepEqual(
      fixture.verifier.verify(fixture.sign({ mode: 'desktop-hosted', ownerId: 'other-owner' }), desktop),
      { ok: false, code: 'OWNER_MISMATCH' },
    );
    assert.deepEqual(
      fixture.verifier.verify(fixture.sign({ mode: 'desktop-hosted', ownerId: null }), desktop),
      { ok: false, code: 'OWNER_MISMATCH' },
    );
    assert.deepEqual(
      fixture.verifier.verify(fixture.sign({ ownerId: 'some-owner' }), context()),
      { ok: false, code: 'OWNER_MISMATCH' },
    );
    assert.deepEqual(
      fixture.verifier.verify(fixture.sign(), context({ readOnly: false })),
      { ok: false, code: 'READONLY_NOT_PROVEN' },
    );
  });

  it('只接受 Ed25519 信任公钥', () => {
    const { publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
    assert.throws(() => createBatchTokenVerifier('issuer', {
      'rsa-key': publicKey.export({ type: 'spki', format: 'pem' }).toString(),
    }), /Ed25519/);
  });
});

describe('会话启动防重放（详设 3.3.1）', () => {
  it('同连接同 sessionId 仅受理一次；过期与 reset 后可再受理', () => {
    const guard = new BatchTokenReplayGuard();
    assert.equal(guard.consume(SESSION_ID, 100, 90_000), true);
    assert.equal(guard.consume(SESSION_ID, 100, 91_000), false);
    assert.equal(guard.consume(SESSION_ID, 200, 100_000), true);
    guard.reset();
    assert.equal(guard.consume(SESSION_ID, 100, 90_000), true);
  });

  it('无有效验签不建会话；归属错误回 error 但不回 ready', async () => {
    const fixture = createTokenFixture();
    const { channel, controller } = createTestController({ verifier: fixture.verifier });
    await controller.handle(serverFrame('session.start', sessionStart({ batchToken: 'garbage' })));
    assert.equal(channel.sent().length, 0);

    await controller.handle(serverFrame('session.start', sessionStart({
      batchToken: fixture.sign(), execParams: { readOnly: false },
    })));
    const rejection = channel.last();
    assert.equal(rejection?.type, 'error');
    if (rejection?.type === 'error') assert.equal(rejection.payload.code, 'READONLY_NOT_PROVEN');
    assert.equal(channel.sent().some((frame) => frame.type === 'session.ready'), false);
  });

  it('同连接重放令牌不产生第二次 ready；换 nonce 后旧令牌失效、新令牌可启动', async () => {
    const fixture = createTokenFixture();
    const { channel, controller, binding } = createTestController({ verifier: fixture.verifier });
    const start = { execParams: { readOnly: true } };
    await controller.handle(serverFrame('session.start', sessionStart({ ...start, batchToken: fixture.sign() })));
    assert.equal(channel.last()?.type, 'session.ready');

    await controller.handle(serverFrame('session.end', { sessionId: SESSION_ID, reason: 'done' }));
    channel.clearSent();
    await controller.handle(serverFrame('session.start', sessionStart({ ...start, batchToken: fixture.sign() })));
    assert.equal(channel.sent().length, 0);

    binding.current = {
      runnerId: RUNNER_ID, mode: 'cli', ownerId: null, connectionNonce: 'new-connection-nonce',
    };
    await controller.handle(serverFrame('session.start', sessionStart({ ...start, batchToken: fixture.sign() })));
    assert.equal(channel.sent().length, 0);

    await controller.handle(serverFrame('session.start', sessionStart({
      ...start,
      batchToken: fixture.sign({ connectionNonce: 'new-connection-nonce' }),
    })));
    assert.equal(channel.last()?.type, 'session.ready');
  });

  it('断连后（无绑定身份）启动帧一律不创建会话', async () => {
    const fixture = createTokenFixture();
    const { channel, controller, binding } = createTestController({ verifier: fixture.verifier });
    binding.current = null;
    await controller.handle(serverFrame('session.start', sessionStart({
      batchToken: fixture.sign(), execParams: { readOnly: true },
    })));
    assert.equal(channel.sent().length, 0);
  });

  it('断连或换 nonce 后旧会话状态立即作废，后续动作不执行', async () => {
    const { channel, controller, executor, binding } = createTestController();
    await controller.handle(serverFrame('session.start', sessionStart()));
    assert.equal(channel.last()?.type, 'session.ready');
    channel.clearSent();

    binding.current = null;
    await controller.handle(serverFrame('action.execute', {
      sessionId: SESSION_ID, action: 'screenshot', params: {}, budgetSeq: 1,
    }));
    assert.equal(executor.calls.length, 0);
    assert.equal(channel.sent().length, 0);

    binding.current = {
      runnerId: RUNNER_ID, mode: 'cli', ownerId: null, connectionNonce: 'new-connection-nonce',
    };
    await controller.handle(serverFrame('action.execute', {
      sessionId: SESSION_ID, action: 'screenshot', params: {}, budgetSeq: 2,
    }));
    assert.equal(executor.calls.length, 0);
    assert.equal(channel.sent().length, 0);

    await controller.handle(serverFrame('session.start', sessionStart()));
    assert.equal(channel.last()?.type, 'session.ready');
  });
});
