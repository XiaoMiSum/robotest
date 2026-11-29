import type { SessionStartPayload, ServerFrame, RunnerFrame } from '../../src/protocol/frames.js';

const TS = '2026-11-28T00:00:00.000Z';

export const SESSION_ID = '3f2504e0-4f89-41d3-9a0c-0305e82c3301';
export const OTHER_SESSION_ID = '9f8c7b6a-5d4e-4f30-8a2b-1c0d9e8f7a6b';
export const REQUEST_ID = 'c56a4180-65aa-42ec-a945-5fd21dec0538';
export const OTHER_REQUEST_ID = 'a1b2c3d4-e5f6-4789-8abc-0123456789de';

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
    sessionId: SESSION_ID,
    batchToken: 'batch-token-1',
    leaseTtlSec: 120,
    caseCount: 1,
    originWhitelist: ['https://app.example.com'],
    execParams: { actionTimeout: 10_000, allowEvaluate: false, readOnly: false },
    budgetSeq: 1,
    ...overrides,
  };
}
