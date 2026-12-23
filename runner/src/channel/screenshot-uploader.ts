import { request as httpRequest } from 'node:http';
import { request as httpsRequest } from 'node:https';
import { isCredentialString } from '../protocol/validate.js';

const INTENT_PATH = '/api/files/upload-intents';
const PNG_MAGIC = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const MAX_PNG_BYTES = 307_200;
const MAX_RESPONSE_BYTES = 64 * 1024;
const REQUEST_TIMEOUT_MS = 10_000;
const FILE_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export interface ScreenshotUploadRequest {
  png: Uint8Array;
  /** 会话内下发的批次级短时上传凭据，仅以 Bearer 进图文件域接口头，不进日志/帧体。 */
  uploadCredential: string;
}

/** 返回值只能是确认完成且状态为 ready 的文件资源 UUID；失败一律不生成假引用。 */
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

/** 上传地址只由编排器显式注入的 API 基础地址推导，绝不取页面或帧载荷。 */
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

function jsonHeaders(credential: string): Record<string, string> {
  return {
    Authorization: `Bearer ${credential}`,
    'Content-Type': 'application/json',
  };
}

async function postJson(
  transport: ScreenshotTransport,
  url: URL,
  credential: string,
  payload: unknown,
): Promise<unknown> {
  const body = Buffer.from(JSON.stringify(payload), 'utf8');
  const response = await transport(url, 'POST', jsonHeaders(credential), body);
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

function responseData(value: unknown): Record<string, unknown> {
  if (!isRecord(value) || !isRecord(value['data'])) throw new ScreenshotUploadError('invalid upload response');
  return value['data'];
}

/** 截图上传：uploadCredential 三段式 presigned 直传（upload-intents -> PUT -> complete），失败尽力 abort。 */
export class HttpScreenshotUploader implements ScreenshotUploader {
  readonly apiBase: URL;
  private readonly transport: ScreenshotTransport;

  constructor(apiBaseUrl: string, options: { transport?: ScreenshotTransport } = {}) {
    this.apiBase = deriveApiBase(apiBaseUrl);
    this.transport = options.transport ?? defaultTransport;
  }

  async upload(request: ScreenshotUploadRequest): Promise<string> {
    const credential = request.uploadCredential;
    if (!isCredentialString(credential)) {
      throw new ScreenshotUploadError('missing or invalid upload credential');
    }
    const png = Buffer.from(request.png);
    if (png.length === 0 || png.length > MAX_PNG_BYTES || !png.subarray(0, PNG_MAGIC.length).equals(PNG_MAGIC)) {
      throw new ScreenshotUploadError('invalid png payload');
    }

    const intentUrl = new URL(INTENT_PATH, this.apiBase);
    const intentResp = await postJson(this.transport, intentUrl, credential, {
      fileName: 'ai-ui-screenshot.png',
      contentType: 'image/png',
      fileSize: png.length,
      purpose: 'runner-screenshot',
    });
    const intentData = responseData(intentResp);
    const fileId = intentData['fileId'];
    if (typeof fileId !== 'string' || !FILE_ID.test(fileId)) throw new ScreenshotUploadError('invalid file id');
    const uploadMode = intentData['uploadMode'];
    const uploadUrl = intentData['uploadUrl'];
    if (uploadMode !== 'single' || typeof uploadUrl !== 'string' || uploadUrl.length === 0) {
      await this.abortFile(fileId, credential);
      throw new ScreenshotUploadError('multipart screenshot not supported');
    }

    try {
      const putParsed = new URL(uploadUrl);
      if (putParsed.protocol !== 'http:' && putParsed.protocol !== 'https:') {
        throw new ScreenshotUploadError('invalid presigned put url');
      }
      // presigned URL 自带签名，不附加任何鉴权头。
      const putRes = await this.transport(putParsed, 'PUT', { 'Content-Type': 'image/png' }, png);
      if (putRes.statusCode < 200 || putRes.statusCode >= 300) {
        throw new ScreenshotUploadError(`upload put rejected (${putRes.statusCode})`, putRes.statusCode);
      }

      const completeUrl = new URL(`/api/files/${fileId}/complete`, this.apiBase);
      const completeResp = await postJson(this.transport, completeUrl, credential, {});
      const completeData = responseData(completeResp);
      if (completeData['status'] !== 'ready') {
        throw new ScreenshotUploadError('upload not ready');
      }
      const confirmedId = completeData['id'];
      if (confirmedId !== undefined && confirmedId !== fileId) {
        throw new ScreenshotUploadError('upload file id mismatch');
      }
      return fileId;
    } catch (err) {
      await this.abortFile(fileId, credential);
      throw err;
    }
  }

  private async abortFile(fileId: string, credential: string): Promise<void> {
    try {
      const abortUrl = new URL(`/api/files/${fileId}/abort`, this.apiBase);
      await postJson(this.transport, abortUrl, credential, {});
    } catch {
      // 回收是尽力而为；不能掩盖原始上传失败，也不能因此生成 screenshotRef。
    }
  }
}
