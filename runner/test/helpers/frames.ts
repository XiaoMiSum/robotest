import type { SessionStartPayload, ServerFrame, RunnerFrame } from '../../src/protocol/frames.js';
import { SESSION_ID as SESSION_ID_SENTINEL, TASK_ID as TASK_ID_SENTINEL } from './ids.js';

export {
  FIXED_NOW_MS,
  OTHER_REQUEST_ID,
  OTHER_SESSION_ID,
  REQUEST_ID,
  SESSION_ID,
  TASK_ID,
} from './ids.js';

const TS = '2026-11-28T00:00:00.000Z';

export const TEST_UPLOAD_CREDENTIAL = 'upload-credential-fixture';
export const TEST_UPLOAD_CREDENTIAL_EXPIRES_AT = '2099-01-01T00:00:00.000Z';

export function serverFrame<T extends ServerFrame['type']>(
  type: T,
  payload: Extract<ServerFrame, { type: T }>['payload'],
): ServerFrame {
  return { type, payload, ts: TS } as ServerFrame;
}

export function runnerFrame<T extends RunnerFrame['type']>(
  type: T,
  payload: Extract<RunnerFrame, { type: T }>['payload'],
): RunnerFrame {
  return { type, payload, ts: TS } as RunnerFrame;
}

export function sessionStart(overrides: Partial<SessionStartPayload> = {}): SessionStartPayload {
  return {
    sessionId: SESSION_ID_SENTINEL,
    protocolVersion: 'v3',
    taskId: TASK_ID_SENTINEL,
    leaseTtlSec: 120,
    caseCount: 1,
    execParams: { actionTimeout: 10_000, allowEvaluate: false, readOnly: false },
    budgetSeq: 1,
    uploadCredential: TEST_UPLOAD_CREDENTIAL,
    uploadCredentialExpiresAt: TEST_UPLOAD_CREDENTIAL_EXPIRES_AT,
    ...overrides,
  };
}
