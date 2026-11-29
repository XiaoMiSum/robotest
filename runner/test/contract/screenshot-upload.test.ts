import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import {
  deriveUploadUrl,
  HttpScreenshotUploader,
  ScreenshotUploadError,
  type ScreenshotResponse,
  type ScreenshotTransport,
} from '../../src/channel/screenshot-uploader.js';
import { createTestController, TEST_SCREENSHOT_REF } from '../helpers/controller.js';
import { REQUEST_ID, SESSION_ID, UPLOAD_GRANT, serverFrame, sessionStart } from '../helpers/frames.js';

const SERVER_URL = 'wss://server.example.com:58081/ws/runner';
const UPLOAD_URL = 'https://server.example.com:58081/api/ai/runner/screenshots';
const PNG = Uint8Array.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52]);

interface CapturedRequest {
  url?: URL;
  headers?: Record<string, string>;
  png?: Uint8Array;
}

function respondingTransport(response: ScreenshotResponse, capture?: CapturedRequest): ScreenshotTransport {
  return async (url, headers, png) => {
    if (capture !== undefined) {
      capture.url = url;
      capture.headers = headers;
      capture.png = png;
    }
    return response;
  };
}

function successResponse(body = JSON.stringify({ data: { screenshotRef: TEST_SCREENSHOT_REF } })): ScreenshotResponse {
  return { statusCode: 200, body };
}

describe('同 WSS 来源 HTTPS 截图上传客户端（详设 3.3.2）', () => {
  it('上传地址由 WSS 配置推导同源 HTTPS 固定路径，不从帧或页面取值', () => {
    assert.equal(deriveUploadUrl(SERVER_URL).toString(), UPLOAD_URL);
    assert.equal(deriveUploadUrl('wss://127.0.0.1:58081/ws/runner').port, '58081');
    assert.throws(() => deriveUploadUrl('ws://server.example.com:58081/ws/runner'), /wss/);
    assert.throws(() => deriveUploadUrl('https://server.example.com/api'), /wss/);
    assert.throws(() => deriveUploadUrl('wss://user:pass@server.example.com/ws/runner'), /credentials/);
  });

  it('观察截图携带唯一 requestId 关联头与 uploadGrant 鉴权', async () => {
    const capture: CapturedRequest = {};
    const uploader = new HttpScreenshotUploader(SERVER_URL, {
      transport: respondingTransport(successResponse(), capture),
    });
    const ref = await uploader.upload({
      grant: UPLOAD_GRANT,
      png: PNG,
      association: { kind: 'observe', requestId: REQUEST_ID },
    });
    assert.equal(ref, TEST_SCREENSHOT_REF);
    assert.equal(capture.url?.toString(), UPLOAD_URL);
    assert.equal(capture.headers?.['Authorization'], `Bearer ${UPLOAD_GRANT}`);
    assert.equal(capture.headers?.['Content-Type'], 'image/png');
    assert.equal(capture.headers?.['X-Runner-Request-Id'], REQUEST_ID);
    assert.equal(capture.headers?.['X-Runner-Budget-Seq'], undefined);
    assert.deepEqual([...(capture.png ?? [])], [...PNG]);
  });

  it('动作截图携带唯一 budgetSeq 关联头', async () => {
    const capture: CapturedRequest = {};
    const uploader = new HttpScreenshotUploader(SERVER_URL, {
      transport: respondingTransport(successResponse(), capture),
    });
    await uploader.upload({ grant: UPLOAD_GRANT, png: PNG, association: { kind: 'action', budgetSeq: 7 } });
    assert.equal(capture.headers?.['X-Runner-Budget-Seq'], '7');
    assert.equal(capture.headers?.['X-Runner-Request-Id'], undefined);
  });

  it('无效 PNG、超长授权与超限请求体在上传前即拒绝', async () => {
    const uploader = new HttpScreenshotUploader(SERVER_URL, { transport: respondingTransport(successResponse()) });
    const badPng = Uint8Array.from([1, 2, 3, 4]);
    await assert.rejects(
      uploader.upload({ grant: UPLOAD_GRANT, png: badPng, association: { kind: 'action', budgetSeq: 1 } }),
      ScreenshotUploadError,
    );
    await assert.rejects(
      uploader.upload({ grant: UPLOAD_GRANT, png: new Uint8Array(307_201), association: { kind: 'action', budgetSeq: 1 } }),
      ScreenshotUploadError,
    );
    await assert.rejects(
      uploader.upload({ grant: 'bad\r\nheader', png: PNG, association: { kind: 'action', budgetSeq: 1 } }),
      ScreenshotUploadError,
    );
  });

  it('重定向、失败状态与无效响应都不返回对象 key', async () => {
    for (const response of [
      { statusCode: 302, body: '' },
      { statusCode: 401, body: 'unauthorized' },
      { statusCode: 413, body: 'too large' },
      { statusCode: 400, body: 'bad png' },
      { statusCode: 409, body: 'conflict' },
      { statusCode: 429, body: 'rate limited' },
      successResponse('{ not json'),
      successResponse(JSON.stringify({ data: { screenshotRef: 'guessed/key.png' } })),
    ]) {
      const uploader = new HttpScreenshotUploader(SERVER_URL, { transport: respondingTransport(response) });
      await assert.rejects(
        uploader.upload({ grant: UPLOAD_GRANT, png: PNG, association: { kind: 'observe', requestId: REQUEST_ID } }),
        ScreenshotUploadError,
      );
    }
  });
});

describe('截图回执接线（详设 3.2.2 / 3.3.2）', () => {
  it('verify 观察只在上传成功后附带 screenshotRef，并绑定 requestId', async () => {
    const { channel, controller, executor, uploader } = createTestController();
    executor.screenshot = PNG;
    await controller.handle(serverFrame('session.start', sessionStart({ uploadGrant: UPLOAD_GRANT })));
    channel.clearSent();
    await controller.handle(serverFrame('observe', { sessionId: SESSION_ID, requestId: REQUEST_ID, reason: 'verify' }));

    const result = channel.sent().find((frame) => frame.type === 'observe.result');
    if (result?.type !== 'observe.result') assert.fail('missing observe.result');
    else assert.equal(result.payload.screenshotRef, TEST_SCREENSHOT_REF);
    assert.equal(uploader.requests.length, 1);
    assert.deepEqual(uploader.requests[0]?.association, { kind: 'observe', requestId: REQUEST_ID });
  });

  it('screenshot 动作按 budgetSeq 上传，失败不生成或复用引用', async () => {
    const { channel, controller, executor, uploader } = createTestController();
    executor.outcomes.set('screenshot', { screenshot: PNG });
    await controller.handle(serverFrame('session.start', sessionStart({ uploadGrant: UPLOAD_GRANT })));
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
    assert.deepEqual(uploader.requests[0]?.association, { kind: 'action', budgetSeq: 9 });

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

  it('无上传授权或非 verify 观察不上传、不生成引用', async () => {
    const { channel, controller, executor, uploader } = createTestController();
    executor.screenshot = PNG;
    await controller.handle(serverFrame('session.start', sessionStart()));
    channel.clearSent();
    await controller.handle(serverFrame('observe', { sessionId: SESSION_ID, requestId: REQUEST_ID, reason: 'verify' }));
    await controller.handle(serverFrame('observe', {
      sessionId: SESSION_ID, requestId: 'e5f6a7b8-90ab-4cde-8f01-23456789abcd', reason: 'stale',
    }));
    assert.equal(uploader.requests.length, 0);
    for (const frame of channel.sent()) {
      if (frame.type === 'observe.result') assert.equal(frame.payload.screenshotRef, undefined);
    }
  });
});
