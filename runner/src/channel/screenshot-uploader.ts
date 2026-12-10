import { randomUUID } from 'node:crypto';
import { request as httpRequest } from 'node:http';
import { request as httpsRequest } from 'node:https';

const INTENT_PATH = '/api/files/upload-intents';
const PNG_MAGIC = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const MAX_PNG_BYTES = 307_200;
const MAX_RESPONSE_BYTES = 64 * 1024;
const MAX_TOKEN_LENGTH = 8192;
const REQUEST_TIMEOUT_MS = 10_000;
const FILE_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export interface ScreenshotUploadRequest {
  png: Uint8Array;
}

/** 返回值只能是文件上传响应中的文件资源 UUID，回执之外的引用一律不生成。 */
export interface ScreenshotUploader {
  upload(request: ScreenshotUploadRequest): Promise<string>;
}

export interface ScreenshotResponse {
  statusCode: number;
  body: string;
}

export type ScreenshotTransport = (
  url: URL,
  method: string,
  headers: Record<string, string>,
  body: Uint8Array | undefined,
) => Promise<ScreenshotResponse>;

export class ScreenshotUploadError extends Error {
  readonly statusCode: number | undefined;

  constructor(message: string, statusCode?: number) {
    super(message);
    this.name = 'ScreenshotUploadError';
    this.statusCode = statusCode;
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/** 上传地址只由桌面壳显式注入的 API 基础地址推导，绝不取页面或帧载荷。 */
export function deriveApiBase(apiBaseUrl: string): URL {
  let parsed: URL;
  try {
    parsed = new URL(apiBaseUrl);
  } catch {
    throw new Error('invalid runner api base url');
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    throw new Error('screenshot upload requires an http(s) api base url');
  }
  if (parsed.username || parsed.password) throw new Error('runner api base url must not contain credentials');
  if (parsed.search || parsed.hash) throw new Error('runner api base url must not contain query or fragment');
  return parsed;
}

function defaultTransport(
  url: URL,
  method: string,
  headers: Record<string, string>,
  body: Uint8Array | undefined,
): Promise<ScreenshotResponse> {
  const send = url.protocol === 'http:' ? httpRequest : httpsRequest;
  return new Promise((resolve, reject) => {
    const req = send(url, {
      method,
      headers,
      timeout: REQUEST_TIMEOUT_MS,
    }, (res) => {
      const chunks: Buffer[] = [];
      let size = 0;
      res.on('data', (chunk: Buffer) => {
        size += chunk.length;
        if (size > MAX_RESPONSE_BYTES) {
          res.destroy(new ScreenshotUploadError('response too large'));
          return;
        }
        chunks.push(chunk);
      });
      res.on('end', () => resolve({ statusCode: res.statusCode ?? 0, body: Buffer.concat(chunks).toString('utf8') }));
      res.on('error', reject);
    });
    req.on('error', reject);
    req.on('timeout', () => req.destroy(new ScreenshotUploadError('upload timeout')));
    if (body && body.length > 0) req.write(Buffer.from(body));
    req.end();
  });
}

function jsonHeaders(token: string): Record<string, string> {
  return {
    Authorization: `Bearer ${token}`,
    'Content-Type': 'application/json',
  };
}

async function postJson(
  transport: ScreenshotTransport,
  url: URL,
  token: string,
  payload: unknown,
): Promise<unknown> {
  const body = Buffer.from(JSON.stringify(payload), 'utf8');
  const response = await transport(url, 'POST', jsonHeaders(token), body);
  const status = response.statusCode;
  if (status >= 300 && status < 400) throw new ScreenshotUploadError('upload redirect refused', status);
  if (status < 200 || status >= 300) {
    throw new ScreenshotUploadError(`upload rejected (${status})`, status);
  }
  try {
    return JSON.parse(response.body) as unknown;
  } catch {
    throw new ScreenshotUploadError('invalid upload response');
  }
}

/** 登录态文件上传（presigned 直传）：upload-intents -> PUT -> complete */
export class HttpScreenshotUploader implements ScreenshotUploader {
  readonly apiBase: URL;
  private readonly accessToken: string | undefined;
  private readonly transport: ScreenshotTransport;

  constructor(apiBaseUrl: string, options: { accessToken?: string; transport?: ScreenshotTransport } = {}) {
    this.apiBase = deriveApiBase(apiBaseUrl);
    this.accessToken = options.accessToken;
    this.transport = options.transport ?? defaultTransport;
  }

  async upload(request: ScreenshotUploadRequest): Promise<string> {
    const token = this.accessToken;
    if (typeof token !== 'string' || token.length === 0 || token.length > MAX_TOKEN_LENGTH || /[\r\n]/.test(token)) {
      throw new ScreenshotUploadError('missing or invalid access token');
    }
    const png = Buffer.from(request.png);
    if (png.length === 0 || png.length > MAX_PNG_BYTES || !png.subarray(0, PNG_MAGIC.length).equals(PNG_MAGIC)) {
      throw new ScreenshotUploadError('invalid png payload');
    }

    const intentUrl = new URL(INTENT_PATH, this.apiBase);
    const intentResp = await postJson(this.transport, intentUrl, token, {
      fileName: 'ai-ui-screenshot.png',
      contentType: 'image/png',
      fileSize: png.length,
      purpose: 'runner-screenshot',
    });
    if (!isRecord(intentResp) || !isRecord(intentResp['data'])) throw new ScreenshotUploadError('invalid upload intent response');
    const data = intentResp['data'] as Record<string, unknown>;
    const fileId = data['fileId'];
    if (typeof fileId !== 'string' || !FILE_ID.test(fileId)) throw new ScreenshotUploadError('invalid file id');
    const uploadMode = data['uploadMode'];
    const uploadUrl = data['uploadUrl'];
    if (uploadMode !== 'single' || typeof uploadUrl !== 'string' || uploadUrl.length === 0) {
      throw new ScreenshotUploadError('multipart screenshot not supported');
    }

    const putParsed = new URL(uploadUrl);
    if (putParsed.protocol !== 'http:' && putParsed.protocol !== 'https:') {
      throw new ScreenshotUploadError('invalid presigned put url');
    }
    const putRes = await this.transport(putParsed, 'PUT', { 'Content-Type': 'image/png' }, png);
    if (putRes.statusCode < 200 || putRes.statusCode >= 300) {
      throw new ScreenshotUploadError(`upload put rejected (${putRes.statusCode})`, putRes.statusCode);
    }

    const completeUrl = new URL(`/api/files/${fileId}/complete`, this.apiBase);
    await postJson(this.transport, completeUrl, token, {});
    return fileId;
  }
}

/** 无登录态 token 的 CLI 联调模式：明确失败，不生成假引用。 */
export class UnavailableScreenshotUploader implements ScreenshotUploader {
  async upload(_request?: ScreenshotUploadRequest): Promise<string> {
    throw new ScreenshotUploadError('screenshot upload unavailable without access token');
  }
}
