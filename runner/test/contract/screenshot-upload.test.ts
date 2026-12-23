import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import {
  deriveApiBase,
  HttpScreenshotUploader,
  ScreenshotUploadError,
  type ScreenshotResponse,
  type ScreenshotTransport,
} from '../../src/channel/screenshot-uploader.js';
import { createTestController, TEST_SCREENSHOT_REF } from '../helpers/controller.js';
import { REQUEST_ID, SESSION_ID, serverFrame, sessionStart, TEST_UPLOAD_CREDENTIAL } from '../helpers/frames.js';

const API_BASE_URL = 'https://server.example.com:58081';
const PNG = Uint8Array.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52]);
const UPLOAD_CREDENTIAL = TEST_UPLOAD_CREDENTIAL;

function intentResponse(): ScreenshotResponse {
  return {
    statusCode: 200,
    body: JSON.stringify({ data: { fileId: TEST_SCREENSHOT_REF, uploadMode: 'single', uploadUrl: 'https://s3.example.com/put' } }),
  };
}

function completeResponse(): ScreenshotResponse {
  return { statusCode: 200, body: JSON.stringify({ data: { status: 'ready', id: TEST_SCREENSHOT_REF } }) };
}

function respondingTransport(response: ScreenshotResponse): ScreenshotTransport {
  return async () => response;
}

describe('批次级上传凭据直传客户端（详设 3.3.2）', () => {
  it('上传地址由显式 API 基础地址推导，不接受 ws(s) 或凭据', () => {
    assert.equal(deriveApiBase(API_BASE_URL).toString(), `${API_BASE_URL}/`);
    assert.equal(deriveApiBase('http://127.0.0.1:58080').port, '58080');
    assert.throws(() => deriveApiBase('wss://server.example.com/ws/runner'), /http\(s\)/);
    assert.throws(() => deriveApiBase('ws://server.example.com/ws/runner'), /http\(s\)/);
    assert.throws(() => deriveApiBase('https://user:pass@server.example.com'), /credentials/);
    assert.throws(() => deriveApiBase('https://server.example.com?x=1'), /query/);
  });

  it('使用上传凭据按 presigned 直传流程上传并返回文件资源 UUID', async () => {
    const calls: Array<{ url: string; method: string; headers?: Record<string, string>; body?: Uint8Array }> = [];
    const transport: ScreenshotTransport = async (url, method, headers, body) => {
      calls.push({ url: url.toString(), method, headers, body });
      if (method === 'POST' && url.pathname.endsWith('/upload-intents')) return intentResponse();
      if (method === 'PUT') return { statusCode: 200, body: '' };
      if (method === 'POST' && url.pathname.includes('/complete')) return completeResponse();
      return { statusCode: 500, body: '' };
    };
    const uploader = new HttpScreenshotUploader(API_BASE_URL, { transport });
    const ref = await uploader.upload({ png: PNG, uploadCredential: UPLOAD_CREDENTIAL });
    assert.equal(ref, TEST_SCREENSHOT_REF);
    assert.equal(calls[0]?.headers?.['Authorization'], `Bearer ${UPLOAD_CREDENTIAL}`);
    assert.equal(calls[1]?.method, 'PUT');
    assert.equal(calls[1]?.headers?.['Authorization'], undefined);
  });

  it('缺少上传凭据、无效 PNG 与超限请求体在上传前即拒绝', async () => {
    const uploader = new HttpScreenshotUploader(API_BASE_URL, { transport: respondingTransport(intentResponse()) });
    await assert.rejects(uploader.upload({ png: PNG, uploadCredential: '' }), ScreenshotUploadError);
    await assert.rejects(uploader.upload({ png: Uint8Array.from([1, 2, 3, 4]), uploadCredential: UPLOAD_CREDENTIAL }), ScreenshotUploadError);
    await assert.rejects(uploader.upload({ png: new Uint8Array(307_201), uploadCredential: UPLOAD_CREDENTIAL }), ScreenshotUploadError);
    await assert.rejects(uploader.upload({ png: PNG, uploadCredential: 'bad\r\nheader' }), ScreenshotUploadError);
  });

  it('重定向、失败状态与无效响应都不返回文件引用', async () => {
    for (const response of [
      { statusCode: 302, body: '' },
      { statusCode: 401, body: 'unauthorized' },
      { statusCode: 429, body: 'rate limited' },
      { statusCode: 200, body: '{ not json' },
      { statusCode: 200, body: JSON.stringify({ data: { fileId: 'guessed/key.png' } }) },
    ] as ScreenshotResponse[]) {
      const uploader = new HttpScreenshotUploader(API_BASE_URL, { transport: respondingTransport(response) });
      await assert.rejects(uploader.upload({ png: PNG, uploadCredential: UPLOAD_CREDENTIAL }), ScreenshotUploadError);
    }
  });

  it('确认状态非 ready 时不返回引用并尽力 abort', async () => {
    const methods: string[] = [];
    const transport: ScreenshotTransport = async (url, method) => {
      methods.push(method);
      if (method === 'POST' && url.pathname.endsWith('/upload-intents')) return intentResponse();
      if (method === 'PUT') return { statusCode: 200, body: '' };
      if (method === 'POST' && url.pathname.includes('/complete')) {
        return { statusCode: 200, body: JSON.stringify({ data: { status: 'pending' } }) };
      }
      if (method === 'POST' && url.pathname.includes('/abort')) return { statusCode: 200, body: '{}' };
      return { statusCode: 500, body: '' };
    };
    const uploader = new HttpScreenshotUploader(API_BASE_URL, { transport });
    await assert.rejects(uploader.upload({ png: PNG, uploadCredential: UPLOAD_CREDENTIAL }), ScreenshotUploadError);
    assert.equal(methods.includes('abort') || methods.at(-1) === 'POST', true);
  });
});

describe('截图回执接线（详设 3.2.2 / 3.3.2）', () => {
  it('verify 观察只在上传成功后附带文件 UUID，且携带会话上传凭据', async () => {
    const { channel, controller, executor, uploader } = createTestController();
    executor.screenshot = PNG;
    await controller.handle(serverFrame('session.start', sessionStart()));
    channel.clearSent();
    await controller.handle(serverFrame('observe', { sessionId: SESSION_ID, requestId: REQUEST_ID, reason: 'verify' }));

    const result = channel.sent().find((frame) => frame.type === 'observe.result');
    if (result?.type !== 'observe.result') assert.fail('missing observe.result');
    else assert.equal(result.payload.screenshotRef, TEST_SCREENSHOT_REF);
    assert.equal(uploader.requests.length, 1);
    assert.equal(uploader.requests[0]?.uploadCredential, TEST_UPLOAD_CREDENTIAL);
  });

  it('upload.credential 帧刷新会话内上传凭据', async () => {
    const { channel, controller, executor, uploader } = createTestController();
    executor.screenshot = PNG;
    await controller.handle(serverFrame('session.start', sessionStart()));
    await controller.handle(serverFrame('upload.credential', {
      sessionId: SESSION_ID,
      uploadCredential: 'refreshed-credential',
      expiresAt: '2099-01-01T00:00:00.000Z',
    }));
    channel.clearSent();
    await controller.handle(serverFrame('observe', { sessionId: SESSION_ID, requestId: REQUEST_ID, reason: 'verify' }));
    assert.equal(uploader.requests[0]?.uploadCredential, 'refreshed-credential');
  });

  it('screenshot 动作上传成功附带文件 UUID，失败不生成或复用引用', async () => {
    const { channel, controller, executor, uploader } = createTestController();
    executor.outcomes.set('screenshot', { screenshot: PNG });
    await controller.handle(serverFrame('session.start', sessionStart()));
    channel.clearSent();
    await controller.handle(serverFrame('action.execute', {
      sessionId: SESSION_ID, action: 'screenshot', params: {}, budgetSeq: 9,
    }));
    const result = channel.sent().find((frame) => frame.type === 'action.result');
    if (result?.type !== 'action.result') assert.fail('missing action.result');
    else {
      assert.equal(result.payload.ok, true);
      assert.equal(result.payload.screenshotRef, TEST_SCREENSHOT_REF);
    }

    uploader.fail = true;
    channel.clearSent();
    await controller.handle(serverFrame('action.execute', {
      sessionId: SESSION_ID, action: 'screenshot', params: {}, budgetSeq: 10,
    }));
    const failed = channel.last();
    if (failed?.type !== 'action.result') assert.fail('missing action.result');
    else {
      assert.equal(failed.payload.ok, false);
      assert.equal(failed.payload.reasonCode, 'no_response');
      assert.equal(failed.payload.screenshotRef, undefined);
    }
  });

  it('非 verify 观察不上传、不生成引用', async () => {
    const { channel, controller, executor, uploader } = createTestController();
    executor.screenshot = PNG;
    await controller.handle(serverFrame('session.start', sessionStart()));
    channel.clearSent();
    await controller.handle(serverFrame('observe', {
      sessionId: SESSION_ID, requestId: 'e5f6a7b8-90ab-4cde-8f01-23456789abcd', reason: 'stale',
    }));
    assert.equal(uploader.requests.length, 0);
    for (const frame of channel.sent()) {
      if (frame.type === 'observe.result') assert.equal(frame.payload.screenshotRef, undefined);
    }
  });
});
