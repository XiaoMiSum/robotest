import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import {
  deriveApiBase,
  HttpScreenshotUploader,
  ScreenshotUploadError,
  UnavailableScreenshotUploader,
  type ScreenshotResponse,
  type ScreenshotTransport,
} from '../../src/channel/screenshot-uploader.js';
import { createTestController, TEST_SCREENSHOT_REF } from '../helpers/controller.js';
import { REQUEST_ID, SESSION_ID, serverFrame, sessionStart } from '../helpers/frames.js';

const API_BASE_URL = 'https://server.example.com:58081';
const ACCESS_TOKEN = 'desktop-login-token-0123456789';
const UPLOAD_URL = `${API_BASE_URL}/api/files`;
const PNG = Uint8Array.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52]);

interface CapturedRequest {
  url?: URL;
  method?: string;
  headers?: Record<string, string>;
  body?: Uint8Array | undefined;
}

function respondingTransport(response: ScreenshotResponse, capture?: CapturedRequest): ScreenshotTransport {
  return async (url, method, headers, body) => {
    if (capture !== undefined) {
      capture.url = url;
      capture.method = method;
      capture.headers = headers;
      capture.body = body;
    }
    return response;
  };
}

function successResponse(body = JSON.stringify({ data: { id: TEST_SCREENSHOT_REF } })): ScreenshotResponse {
  return { statusCode: 200, body };
}

describe('登录态文件上传客户端（详设 3.3.2）', () => {
  it('上传地址由显式 API 基础地址推导，不接受 ws(s) 或凭据', () => {
    assert.equal(deriveApiBase(API_BASE_URL).toString(), `${API_BASE_URL}/`);
    assert.equal(deriveApiBase('http://127.0.0.1:58080').port, '58080');
    assert.throws(() => deriveApiBase('wss://server.example.com/ws/runner'), /http\(s\)/);
    assert.throws(() => deriveApiBase('ws://server.example.com/ws/runner'), /http\(s\)/);
    assert.throws(() => deriveApiBase('https://user:pass@server.example.com'), /credentials/);
    assert.throws(() => deriveApiBase('https://server.example.com?x=1'), /query/);
  });

  it('使用登录态 Bearer JWT 按 presigned 直传流程上传并返回文件资源 UUID', async () => {
    const calls: Array<{ url: string; method: string; headers?: Record<string, string>; body?: Uint8Array }> = [];
    const transport: ScreenshotTransport = async (url, method, headers, body) => {
      calls.push({ url: url.toString(), method, headers, body });
      if (method === 'POST' && url.pathname.endsWith('/upload-intents')) {
        return { statusCode: 200, body: JSON.stringify({ data: { fileId: TEST_SCREENSHOT_REF, uploadMode: 'single', uploadUrl: 'https://s3.example.com/put' } }) };
      }
      if (method === 'PUT' && url.origin === 'https://s3.example.com') {
        return { statusCode: 200, body: '' };
      }
      if (method === 'POST' && url.pathname.includes('/complete')) {
        return { statusCode: 200, body: JSON.stringify({}) };
      }
      return { statusCode: 500, body: '' };
    };
    const uploader = new HttpScreenshotUploader(API_BASE_URL, { accessToken: ACCESS_TOKEN, transport });
    const ref = await uploader.upload({ png: PNG });
    assert.equal(ref, TEST_SCREENSHOT_REF);
    assert.equal(calls[0]?.headers?.['Authorization'], `Bearer ${ACCESS_TOKEN}`);
    assert.equal(calls[1]?.method, 'PUT');
  });

  it('缺少登录态、无效 PNG 与超限请求体在上传前即拒绝', async () => {
    const noToken = new HttpScreenshotUploader(API_BASE_URL, { transport: respondingTransport(successResponse()) });
    await assert.rejects(noToken.upload({ png: PNG }), ScreenshotUploadError);

    const uploader = new HttpScreenshotUploader(API_BASE_URL, {
      accessToken: ACCESS_TOKEN,
      transport: respondingTransport(successResponse()),
    });
    await assert.rejects(uploader.upload({ png: Uint8Array.from([1, 2, 3, 4]) }), ScreenshotUploadError);
    await assert.rejects(uploader.upload({ png: new Uint8Array(307_201) }), ScreenshotUploadError);

    const badToken = new HttpScreenshotUploader(API_BASE_URL, {
      accessToken: 'bad\r\nheader',
      transport: respondingTransport(successResponse()),
    });
    await assert.rejects(badToken.upload({ png: PNG }), ScreenshotUploadError);
  });

  it('重定向、失败状态与无效响应都不返回文件引用', async () => {
    for (const response of [
      { statusCode: 302, body: '' },
      { statusCode: 401, body: 'unauthorized' },
      { statusCode: 413, body: 'too large' },
      { statusCode: 400, body: 'bad png' },
      { statusCode: 429, body: 'rate limited' },
      successResponse('{ not json'),
      successResponse(JSON.stringify({ data: { id: 'guessed/key.png' } })),
      successResponse(JSON.stringify({ data: { screenshotRef: TEST_SCREENSHOT_REF } })),
    ]) {
      const uploader = new HttpScreenshotUploader(API_BASE_URL, {
        accessToken: ACCESS_TOKEN,
        transport: respondingTransport(response),
      });
      await assert.rejects(uploader.upload({ png: PNG }), ScreenshotUploadError);
    }
  });

  it('无 API 基础地址的本地联调模式明确失败，不生成假引用', async () => {
    await assert.rejects(new UnavailableScreenshotUploader().upload({ png: PNG }), ScreenshotUploadError);
  });
});

describe('截图回执接线（详设 3.2.2 / 3.3.2）', () => {
  it('verify 观察只在上传成功后附带文件 UUID', async () => {
    const { channel, controller, executor, uploader } = createTestController();
    executor.screenshot = PNG;
    await controller.handle(serverFrame('session.start', sessionStart()));
    channel.clearSent();
    await controller.handle(serverFrame('observe', { sessionId: SESSION_ID, requestId: REQUEST_ID, reason: 'verify' }));

    const result = channel.sent().find((frame) => frame.type === 'observe.result');
    if (result?.type !== 'observe.result') assert.fail('missing observe.result');
    else assert.equal(result.payload.screenshotRef, TEST_SCREENSHOT_REF);
    assert.equal(uploader.requests.length, 1);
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
