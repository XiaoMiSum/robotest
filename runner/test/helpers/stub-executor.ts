import type { ActionParams, ExecutionAction } from '../../src/protocol/action.js';
import type { ActionExecutor, ExecutionOutcome, ObservationCapture } from '../../src/session/executor.js';
import type { Observation } from '../../src/protocol/observation.js';

export function makeObservation(overrides: Partial<Observation> = {}): Observation {
  return {
    frameId: 'main',
    url: 'https://app.example.com/orders',
    title: '订单管理',
    semantic: { pageType: 'list', toasts: [], dialogs: [] },
    tabs: [{ handle: 't1', url: 'https://app.example.com/orders', title: '订单管理', active: true }],
    elements: [{ ref: 'e1', depth: 0, text: '订单管理', role: 'heading', interactable: false }],
    truncated: false,
    ...overrides,
  };
}

export class StubExecutor implements ActionExecutor {
  readonly calls: Array<{ action: ExecutionAction; params: ActionParams }> = [];
  readonly outcomes = new Map<ExecutionAction, Partial<ExecutionOutcome>>();
  observation: Observation = makeObservation();
  screenshot: Uint8Array | undefined;

  async execute(action: ExecutionAction, params: ActionParams): Promise<ExecutionOutcome> {
    this.calls.push({ action, params });
    const override = this.outcomes.get(action);
    return {
      ok: override?.ok ?? true,
      observation: override?.observation ?? this.observation,
      reasonCode: override?.reasonCode,
      stale: override?.stale ?? false,
      screenshot: override?.screenshot,
    };
  }

  async observe(): Promise<ObservationCapture> {
    return {
      observation: this.observation,
      ...(this.screenshot === undefined ? {} : { screenshot: this.screenshot }),
    };
  }
}
