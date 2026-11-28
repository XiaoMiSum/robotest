import { RUNNER_STATES } from '../shared/ipc-contract.mjs';

export const RUNNER_EVENTS = Object.freeze({
  START_REQUESTED: 'startRequested',
  REGISTERED: 'registered',
  HEARTBEAT: 'heartbeat',
  STOPPED: 'stopped',
  FAILED: 'failed',
  SESSION_ENDED: 'sessionEnded',
});

function cleanText(value, maxLength) {
  if (typeof value !== 'string') return null;
  return value.replace(/[\u0000-\u001f\u007f]/g, '').slice(0, maxLength) || null;
}

export function initialRunnerState() {
  return Object.freeze({
    status: RUNNER_STATES.OFFLINE,
    mode: 'desktop-hosted',
    runnerId: null,
    lastHeartbeatAt: null,
    failureSummary: null,
  });
}

export function reduceRunnerState(state, event) {
  if (state === null || typeof state !== 'object' || event === null || typeof event !== 'object') {
    return initialRunnerState();
  }

  switch (event.type) {
    case RUNNER_EVENTS.START_REQUESTED:
      return Object.freeze({ ...initialRunnerState(), status: RUNNER_STATES.REGISTERING });
    case RUNNER_EVENTS.REGISTERED:
      return Object.freeze({
        ...initialRunnerState(),
        status: RUNNER_STATES.ONLINE,
        runnerId: cleanText(event.runnerId, 120),
        lastHeartbeatAt: cleanText(event.lastHeartbeatAt, 40),
      });
    case RUNNER_EVENTS.HEARTBEAT:
      if (state.status !== RUNNER_STATES.ONLINE) return Object.freeze({ ...state });
      return Object.freeze({ ...state, lastHeartbeatAt: cleanText(event.at, 40) });
    case RUNNER_EVENTS.STOPPED:
    case RUNNER_EVENTS.SESSION_ENDED:
      return initialRunnerState();
    case RUNNER_EVENTS.FAILED:
      return Object.freeze({
        ...initialRunnerState(),
        status: RUNNER_STATES.FAILED,
        failureSummary: cleanText(event.summary, 200),
      });
    default:
      return Object.freeze({ ...state });
  }
}
