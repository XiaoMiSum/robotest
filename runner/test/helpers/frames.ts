import type { SessionStartPayload, ServerFrame, RunnerFrame } from '../../src/protocol/frames.js';

const TS = '2026-11-28T00:00:00.000Z';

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
    batchToken: 'batch-token-1',
    leaseTtlSec: 120,
    caseCount: 1,
    originWhitelist: ['https://app.example.com'],
    execParams: { actionTimeout: 10_000, allowEvaluate: false, readOnly: false },
    budgetSeq: 1,
    ...overrides,
  };
}
