import { randomUUID } from 'node:crypto';
import { request as httpRequest } from 'node:http';
import { request as httpsRequest } from 'node:https';

const UPLOAD_PATH = '/api/files';
const PNG_MAGIC = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const MAX_PNG_BYTES = 307_200;
const MAX_RESPONSE_BYTES = 64 * 1024;
const MAX_TOKEN_LENGTH = 8192;
const UPLOAD_TIMEOUT_MS = 10_000;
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
  headers: Record<string, string>,
  body: Uint8Array,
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
export function deriveUploadUrl(apiBaseUrl: string): URL {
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
  return new URL(`${parsed.toString().replace(/\/$/, '')}${UPLOAD_PATH}`);
}

function defaultTransport(
  url: URL,
  headers: Record<string, string>,
  body: Uint8Array,
): Promise<ScreenshotResponse> {
  const send = url.protocol === 'http:' ? httpRequest : httpsRequest;
  return new Promise((resolve, reject) => {
    const req = send(url, {
      method: 'POST',
      headers,
      timeout: UPLOAD_TIMEOUT_MS,
    }, (res) => {
      const chunks: Buffer[] = [];
      let size = 0;
      res.on('data', (chunk: Buffer) => {
        size += chunk.length;
        if (size > MAX_RESPONSE_BYTES) {
          res.destroy(new ScreenshotUploadError('upload response too large'));
          return;
        }
        chunks.push(chunk);
      });
      res.on('end', () => resolve({ statusCode: res.statusCode ?? 0, body: Buffer.concat(chunks).toString('utf8') }));
      res.on('error', reject);
    });
    req.on('error', reject);
    req.on('timeout', () => req.destroy(new ScreenshotUploadError('upload timeout')));
    req.end(Buffer.from(body));
  });
}

function multipartBody(png: Buffer): { body: Buffer; boundary: string } {
  const boundary = `----robotest${randomUUID()}`;
  const head = Buffer.from(
    `--${boundary}\r\nContent-Disposition: form-data; name="file"; filename="ai-ui-screenshot.png"\r\n`
      + 'Content-Type: image/png\r\n\r\n',
    'utf8',
  );
  const tail = Buffer.from(`\r\n--${boundary}--\r\n`, 'utf8');
  return { body: Buffer.concat([head, png, tail]), boundary };
}

/** 登录态文件上传：固定路径、Bearer JWT、multipart 字段 file、不跟随重定向。 */
export class HttpScreenshotUploader implements ScreenshotUploader {
  readonly url: URL;
  private readonly accessToken: string | undefined;
  private readonly transport: ScreenshotTransport;

  constructor(apiBaseUrl: string, options: { accessToken?: string; transport?: ScreenshotTransport } = {}) {
    this.url = deriveUploadUrl(apiBaseUrl);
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

    const { body, boundary } = multipartBody(png);
    const response = await this.transport(this.url, {
      Authorization: `Bearer ${token}`,
      'Content-Type': `multipart/form-data; boundary=${boundary}`,
      'Content-Length': String(body.length),
    }, body);
    const status = response.statusCode;
    if (status >= 300 && status < 400) throw new ScreenshotUploadError('upload redirect refused', status);
    if (status < 200 || status >= 300) throw new ScreenshotUploadError(`upload rejected (${status})`, status);

    let parsed: unknown;
    try {
      parsed = JSON.parse(response.body) as unknown;
    } catch {
      throw new ScreenshotUploadError('invalid upload response');
    }
    if (!isRecord(parsed) || !isRecord(parsed['data'])) throw new ScreenshotUploadError('invalid upload response');
    const ref = parsed['data']['id'];
    if (typeof ref !== 'string' || !FILE_ID.test(ref)) throw new ScreenshotUploadError('invalid file id');
    return ref;
  }
}

/** 无登录态 token 的 CLI 联调模式：明确失败，不生成假引用。 */
export class UnavailableScreenshotUploader implements ScreenshotUploader {
  async upload(_request?: ScreenshotUploadRequest): Promise<string> {
    throw new ScreenshotUploadError('screenshot upload unavailable without access token');
  }
}
