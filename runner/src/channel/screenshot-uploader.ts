import { request as httpsRequest } from 'node:https';
import { isCorrelationId } from '../protocol/correlation.js';

const UPLOAD_PATH = '/api/ai/runner/screenshots';
const PNG_MAGIC = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const MAX_PNG_BYTES = 307_200;
const MAX_RESPONSE_BYTES = 64 * 1024;
const UPLOAD_TIMEOUT_MS = 10_000;
const SCREENSHOT_REF = /^ai-ui\/[0-9a-f-]{36}\/[0-9a-f-]{36}\/[0-9a-f-]{36}\.png$/i;

export type ScreenshotAssociation =
  | { kind: 'observe'; requestId: string }
  | { kind: 'action'; budgetSeq: number };

export interface ScreenshotUploadRequest {
  grant: string;
  png: Uint8Array;
  association: ScreenshotAssociation;
}

/** 返回值只能是服务端响应中的对象 key，回执之外的引用一律不生成。 */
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
  png: Uint8Array,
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

/** 上传地址只由配置的 WSS 服务同源推导，绝不取页面或帧载荷。 */
export function deriveUploadUrl(serverUrl: string): URL {
  let parsed: URL;
  try {
    parsed = new URL(serverUrl);
  } catch {
    throw new Error('invalid runner server url');
  }
  if (parsed.protocol !== 'wss:' || parsed.host.length === 0) {
    throw new Error('screenshot upload requires the configured wss service');
  }
  if (parsed.username || parsed.password) throw new Error('runner server url must not contain credentials');
  return new URL(UPLOAD_PATH, `https://${parsed.host}`);
}

function defaultTransport(
  url: URL,
  headers: Record<string, string>,
  png: Uint8Array,
): Promise<ScreenshotResponse> {
  return new Promise((resolve, reject) => {
    const req = httpsRequest(url, {
      method: 'POST',
      headers,
      rejectUnauthorized: true,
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
    req.end(png);
  });
}

/** HTTPS 截图上传：固定路径、固定鉴权头、每次上传仅一个等待项关联头、不跟随重定向。 */
export class HttpScreenshotUploader implements ScreenshotUploader {
  readonly url: URL;
  private readonly transport: ScreenshotTransport;

  constructor(serverUrl: string, options: { transport?: ScreenshotTransport } = {}) {
    this.url = deriveUploadUrl(serverUrl);
    this.transport = options.transport ?? defaultTransport;
  }

  async upload(request: ScreenshotUploadRequest): Promise<string> {
    if (!isCorrelationId(request.grant) || /[\r\n]/.test(request.grant)) {
      throw new ScreenshotUploadError('invalid upload grant');
    }
    const png = Buffer.from(request.png);
    if (png.length === 0 || png.length > MAX_PNG_BYTES || !png.subarray(0, PNG_MAGIC.length).equals(PNG_MAGIC)) {
      throw new ScreenshotUploadError('invalid png payload');
    }

    const headers: Record<string, string> = {
      Authorization: `Bearer ${request.grant}`,
      'Content-Type': 'image/png',
      'Content-Length': String(png.length),
    };
    const { association } = request;
    if (association.kind === 'observe') {
      if (!isCorrelationId(association.requestId)) throw new ScreenshotUploadError('invalid request id');
      headers['X-Runner-Request-Id'] = association.requestId;
    } else {
      if (!Number.isInteger(association.budgetSeq) || association.budgetSeq < 0) {
        throw new ScreenshotUploadError('invalid budget seq');
      }
      headers['X-Runner-Budget-Seq'] = String(association.budgetSeq);
    }

    const response = await this.transport(this.url, headers, png);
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
    const ref = parsed['data']['screenshotRef'];
    if (typeof ref !== 'string' || !SCREENSHOT_REF.test(ref)) throw new ScreenshotUploadError('invalid screenshot ref');
    return ref;
  }
}
