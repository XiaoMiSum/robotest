import { createPublicKey, verify as verifySignature, type KeyObject } from 'node:crypto';
import type { ConnectionIdentity } from '../protocol/connection.js';
import type { RunnerMode } from '../protocol/frames.js';

const TOKEN_TYPE = 'robotest-runner-batch+jwt';
const TOKEN_AUDIENCE = 'robotest-runner-batch';
const MAX_IAT_SKEW_SEC = 5;
const MAX_LIFETIME_SEC = 30;
const FORBIDDEN_HEADER_KEYS = ['jwk', 'jku', 'x5c', 'x5u', 'jwu', 'crit'] as const;

export interface BatchTokenClaims {
  iss: string;
  aud: string;
  iat: number;
  exp: number;
  runnerId: string;
  connectionNonce: string;
  sessionId: string;
  taskId: string;
  mode: RunnerMode;
  ownerId: string | null;
}

export interface BatchTokenContext {
  nowMs: number;
  binding: ConnectionIdentity;
  sessionId: string;
  taskId: string;
  mode: RunnerMode;
  readOnly: boolean;
}

/** invalid 不建会话也不回帧；归属类拒绝按详设 3.3.1 回 error。 */
export type BatchTokenRejection = 'invalid' | 'OWNER_MISMATCH' | 'READONLY_NOT_PROVEN';

export type BatchTokenVerification =
  | { ok: true; claims: BatchTokenClaims }
  | { ok: false; code: BatchTokenRejection };

export interface BatchTokenVerifier {
  verify(token: string, context: BatchTokenContext): BatchTokenVerification;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function decodeSegment(segment: string): Buffer | null {
  if (!/^[A-Za-z0-9_-]+$/.test(segment)) return null;
  const decoded = Buffer.from(segment, 'base64url');
  // 非规范编码可能让同一令牌有不同字节表示，只接受唯一编码。
  return decoded.toString('base64url') === segment ? decoded : null;
}

function isStringClaim(value: unknown): value is string {
  return typeof value === 'string' && value.length > 0 && value.length <= 128;
}

function isUnixSeconds(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value > 0;
}

function invalid(): BatchTokenVerification {
  return { ok: false, code: 'invalid' };
}

/** 启动令牌验签：只从启动时配置的信任公钥表选键，私钥与远程取钥一律不参与。 */
export class Ed25519BatchTokenVerifier implements BatchTokenVerifier {
  private readonly keys = new Map<string, KeyObject>();

  constructor(
    private readonly issuer: string,
    publicKeys: Record<string, string>,
  ) {
    if (issuer.length === 0) throw new Error('batch token issuer is required');
    for (const [kid, pem] of Object.entries(publicKeys)) {
      if (!isStringClaim(kid) || typeof pem !== 'string') throw new Error('invalid batch token public key config');
      const key = createPublicKey(pem);
      if (key.asymmetricKeyType !== 'ed25519') throw new Error('batch token public key must be Ed25519');
      this.keys.set(kid, key);
    }
    if (this.keys.size === 0) throw new Error('batch token public key table is empty');
  }

  verify(token: string, context: BatchTokenContext): BatchTokenVerification {
    if (typeof token !== 'string' || token.length === 0) return invalid();
    const parts = token.split('.');
    if (parts.length !== 3) return invalid();
    const [encodedHeader, encodedPayload, encodedSignature] = parts as [string, string, string];
    const headerBytes = decodeSegment(encodedHeader);
    const payloadBytes = decodeSegment(encodedPayload);
    const signature = decodeSegment(encodedSignature);
    if (headerBytes === null || payloadBytes === null || signature === null) return invalid();

    let header: unknown;
    let payload: unknown;
    try {
      header = JSON.parse(headerBytes.toString('utf8')) as unknown;
      payload = JSON.parse(payloadBytes.toString('utf8')) as unknown;
    } catch {
      return invalid();
    }
    if (!isRecord(header)) return invalid();
    if (header['alg'] !== 'EdDSA' || header['typ'] !== TOKEN_TYPE || !isStringClaim(header['kid'])) return invalid();
    if (FORBIDDEN_HEADER_KEYS.some((key) => Object.hasOwn(header, key))) return invalid();
    const key = this.keys.get(header['kid']);
    if (key === undefined) return invalid();

    const signingInput = Buffer.from(`${encodedHeader}.${encodedPayload}`, 'ascii');
    let signatureValid = false;
    try {
      signatureValid = verifySignature(null, signingInput, key, signature);
    } catch {
      signatureValid = false;
    }
    if (!signatureValid || !isRecord(payload)) return invalid();

    if (!isStringClaim(payload['iss']) || payload['iss'] !== this.issuer || payload['aud'] !== TOKEN_AUDIENCE) return invalid();
    if (!isUnixSeconds(payload['iat']) || !isUnixSeconds(payload['exp'])) return invalid();
    const iat = payload['iat'];
    const exp = payload['exp'];
    const lifetime = exp - iat;
    if (lifetime <= 0 || lifetime > MAX_LIFETIME_SEC) return invalid();
    const nowSec = Math.floor(context.nowMs / 1000);
    if (iat > nowSec + MAX_IAT_SKEW_SEC || nowSec >= exp) return invalid();

    if (!isStringClaim(payload['runnerId']) || !isStringClaim(payload['connectionNonce'])
      || !isStringClaim(payload['sessionId']) || !isStringClaim(payload['taskId'])) return invalid();
    if (payload['mode'] !== 'cli' && payload['mode'] !== 'desktop-hosted') return invalid();
    if (payload['ownerId'] !== null && !isStringClaim(payload['ownerId'])) return invalid();
    const claims: BatchTokenClaims = {
      iss: payload['iss'],
      aud: payload['aud'],
      iat,
      exp,
      runnerId: payload['runnerId'],
      connectionNonce: payload['connectionNonce'],
      sessionId: payload['sessionId'],
      taskId: payload['taskId'],
      mode: payload['mode'],
      ownerId: payload['ownerId'],
    };

    const { binding } = context;
    if (binding.mode !== context.mode) return invalid();
    if (claims.runnerId !== binding.runnerId || claims.mode !== binding.mode) return invalid();
    if (claims.connectionNonce !== binding.connectionNonce) return invalid();
    if (claims.sessionId !== context.sessionId || claims.taskId !== context.taskId) return invalid();

    if (claims.mode === 'cli') {
      if (claims.ownerId !== null) return { ok: false, code: 'OWNER_MISMATCH' };
      if (!context.readOnly) return { ok: false, code: 'READONLY_NOT_PROVEN' };
      return { ok: true, claims };
    }
    if (claims.ownerId === null || claims.ownerId !== binding.ownerId) {
      return { ok: false, code: 'OWNER_MISMATCH' };
    }
    return { ok: true, claims };
  }
}

/** 同一连接内已受理的 sessionId 在令牌有效期内不得再次受理；换连接由调用方 reset。 */
export class BatchTokenReplayGuard {
  private readonly consumed = new Map<string, number>();

  consume(sessionId: string, expiresAtSec: number, nowMs: number): boolean {
    const nowSec = Math.floor(nowMs / 1000);
    for (const [id, exp] of this.consumed) {
      if (exp <= nowSec) this.consumed.delete(id);
    }
    if (this.consumed.has(sessionId)) return false;
    this.consumed.set(sessionId, expiresAtSec);
    return true;
  }

  reset(): void {
    this.consumed.clear();
  }
}

export function createBatchTokenVerifier(issuer: string, publicKeys: Record<string, string>): BatchTokenVerifier {
  return new Ed25519BatchTokenVerifier(issuer, publicKeys);
}
