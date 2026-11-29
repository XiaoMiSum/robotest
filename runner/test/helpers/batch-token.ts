import { generateKeyPairSync, sign as signBytes, type KeyObject } from 'node:crypto';
import {
  createBatchTokenVerifier,
  type BatchTokenClaims,
  type BatchTokenContext,
  type BatchTokenVerification,
  type BatchTokenVerifier,
} from '../../src/session/batch-token.js';
import {
  CONNECTION_NONCE,
  FIXED_NOW_MS,
  OWNER_ID,
  RUNNER_ID,
  SESSION_ID,
  TASK_ID,
} from './ids.js';

interface SignOptions {
  kid?: string;
  alg?: string;
  typ?: string;
  extraHeader?: Record<string, unknown>;
  key?: KeyObject;
}

export interface TokenFixture {
  issuer: string;
  publicKeys: Record<string, string>;
  verifier: BatchTokenVerifier;
  privateKey: KeyObject;
  sign: (claims?: Partial<BatchTokenClaims>, options?: SignOptions) => string;
}

/** 只在测试内生成临时 Ed25519 密钥对，不落盘、不进入正式配置。 */
export function createTokenFixture(): TokenFixture {
  const { publicKey, privateKey } = generateKeyPairSync('ed25519');
  const issuer = 'https://issuer.example.com';
  const publicKeys = { 'key-1': publicKey.export({ type: 'spki', format: 'pem' }).toString() };
  const verifier = createBatchTokenVerifier(issuer, publicKeys);
  const iat = Math.floor(FIXED_NOW_MS / 1000);
  const defaults: BatchTokenClaims = {
    iss: issuer,
    aud: 'robotest-runner-batch',
    iat,
    exp: iat + 20,
    runnerId: RUNNER_ID,
    connectionNonce: CONNECTION_NONCE,
    sessionId: SESSION_ID,
    taskId: TASK_ID,
    mode: 'cli',
    ownerId: null,
  };

  return {
    issuer,
    publicKeys,
    verifier,
    privateKey,
    sign: (claims: Partial<BatchTokenClaims> = {}, options: SignOptions = {}): string => {
      const header = {
        alg: options.alg ?? 'EdDSA',
        typ: options.typ ?? 'robotest-runner-batch+jwt',
        kid: options.kid ?? 'key-1',
        ...options.extraHeader,
      };
      const encodedHeader = Buffer.from(JSON.stringify(header)).toString('base64url');
      const encodedPayload = Buffer.from(JSON.stringify({ ...defaults, ...claims })).toString('base64url');
      const signature = signBytes(null, Buffer.from(`${encodedHeader}.${encodedPayload}`), options.key ?? privateKey)
        .toString('base64url');
      return `${encodedHeader}.${encodedPayload}.${signature}`;
    },
  };
}

export const DEFAULT_TOKEN_FIXTURE = createTokenFixture();

/** 既有帧/护栏用例只关心会话编排，验签路径由 batch-token 契约用例单独覆盖。 */
export class AcceptingTokenVerifier implements BatchTokenVerifier {
  verify(_token: string, context: BatchTokenContext): BatchTokenVerification {
    return {
      ok: true,
      claims: {
        iss: 'test',
        aud: 'robotest-runner-batch',
        iat: Math.floor(context.nowMs / 1000),
        exp: Math.floor(context.nowMs / 1000) + 20,
        runnerId: context.binding.runnerId,
        connectionNonce: context.binding.connectionNonce,
        sessionId: context.sessionId,
        taskId: context.taskId,
        mode: context.mode,
        ownerId: context.binding.ownerId,
      },
    };
  }
}

export { FIXED_NOW_MS, OWNER_ID };
