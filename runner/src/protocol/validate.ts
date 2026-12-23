import { isExecutionAction } from './action.js';
import { isCorrelationId } from './correlation.js';
import type {
  ActionExecutePayload,
  ExecParams,
  ObservePayload,
  ResolvedExecParams,
  ResolvedSessionStart,
  RunnerFrame,
  ServerFrame,
  SessionStartPayload,
} from './frames.js';
import { RUNNER_FRAME_TYPES, SERVER_FRAME_TYPES } from './frames.js';
import type { ReasonCode } from './reason-code.js';
import { PROTOCOL_VERSION } from './version.js';

const ISO_UTC = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?Z$/;
const DEFAULT_ACTION_TIMEOUT_MS = 10_000;
const DEFAULT_LEASE_TTL_SEC = 120;
const MAX_WAIT_SEC = 10;
const MAX_SECRET_LENGTH = 8192;
const MAX_ACTION_TIMEOUT_MS = 10 * 60 * 1000;

interface FrameShape {
  type: string;
  payload: Record<string, unknown>;
  ts: string;
}

function isFrameShape(value: unknown): value is FrameShape {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) return false;
  const candidate = value as Record<string, unknown>;
  if (typeof candidate['type'] !== 'string' || typeof candidate['ts'] !== 'string') return false;
  if (!ISO_UTC.test(candidate['ts'])) return false;
  const payload = candidate['payload'];
  return typeof payload === 'object' && payload !== null && !Array.isArray(payload);
}

function isStringRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

export function isServerFrame(value: unknown): value is ServerFrame {
  if (!isFrameShape(value) || !(SERVER_FRAME_TYPES as readonly string[]).includes(value.type)) return false;
  if (value.type === 'error') {
    // 下行 error 与上行 error 方向不同；code/message 只接受字符串，未知 code 由上层决定策略。
    return isStringRecord(value.payload)
      && typeof value.payload['code'] === 'string'
      && typeof value.payload['message'] === 'string';
  }
  return true;
}

export function isRunnerFrame(value: unknown): value is RunnerFrame {
  return isFrameShape(value) && (RUNNER_FRAME_TYPES as readonly string[]).includes(value.type);
}

export function isCredentialString(value: unknown): value is string {
  return typeof value === 'string'
    && value.length > 0
    && value.length <= MAX_SECRET_LENGTH
    && !/[\r\n]/.test(value);
}

export function isUploadCredentialExpiry(value: unknown): value is string {
  return typeof value === 'string' && value.length > 0 && Number.isFinite(Date.parse(value));
}

export function resolveExecParams(params: ExecParams): ResolvedExecParams {
  // readOnly 必须先于 allowEvaluate 判定：只读模式下 evaluate 恒定关闭（详设 4.1 / 4.7）。
  const readOnly = params.readOnly ?? false;
  const requested = params.allowEvaluate ?? false;
  return {
    viewport: params.viewport,
    actionTimeout: params.actionTimeout ?? DEFAULT_ACTION_TIMEOUT_MS,
    allowEvaluate: readOnly ? false : requested,
    readOnly,
  };
}

function isPositiveInteger(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value > 0;
}

function validateExecParams(raw: unknown): ResolvedExecParams | null {
  if (!isStringRecord(raw)) return null;
  const viewportRaw = raw['viewport'];
  let viewport: ExecParams['viewport'];
  if (viewportRaw !== undefined) {
    if (!isStringRecord(viewportRaw)
      || !isPositiveInteger(viewportRaw['width'])
      || !isPositiveInteger(viewportRaw['height'])) return null;
    viewport = { width: viewportRaw['width'], height: viewportRaw['height'] };
  }
  const actionTimeoutRaw = raw['actionTimeout'];
  let actionTimeout: number | undefined;
  if (actionTimeoutRaw !== undefined) {
    if (!isPositiveInteger(actionTimeoutRaw) || actionTimeoutRaw > MAX_ACTION_TIMEOUT_MS) return null;
    actionTimeout = actionTimeoutRaw;
  }
  const allowEvaluateRaw = raw['allowEvaluate'];
  if (allowEvaluateRaw !== undefined && typeof allowEvaluateRaw !== 'boolean') return null;
  const readOnlyRaw = raw['readOnly'];
  if (readOnlyRaw !== undefined && typeof readOnlyRaw !== 'boolean') return null;
  return resolveExecParams({
    ...(viewport === undefined ? {} : { viewport }),
    ...(actionTimeout === undefined ? {} : { actionTimeout }),
    ...(allowEvaluateRaw === undefined ? {} : { allowEvaluate: allowEvaluateRaw }),
    ...(readOnlyRaw === undefined ? {} : { readOnly: readOnlyRaw }),
  });
}

type Validation<T> = { ok: true; value: T } | { ok: false; code: ReasonCode };

export function validateSessionStart(payload: SessionStartPayload): Validation<ResolvedSessionStart> {
  if (payload.protocolVersion !== PROTOCOL_VERSION) return { ok: false, code: 'allowlist_violation' };
  if (!isCorrelationId(payload.sessionId) || !isCorrelationId(payload.taskId)) {
    return { ok: false, code: 'budget_seq_mismatch' };
  }
  if (!Number.isInteger(payload.caseCount) || payload.caseCount < 0) {
    return { ok: false, code: 'budget_seq_mismatch' };
  }
  if (!Number.isInteger(payload.budgetSeq) || payload.budgetSeq < 0) {
    return { ok: false, code: 'budget_seq_mismatch' };
  }
  const leaseTtlSec = payload.leaseTtlSec ?? DEFAULT_LEASE_TTL_SEC;
  if (!Number.isInteger(leaseTtlSec) || leaseTtlSec <= 0) {
    return { ok: false, code: 'budget_seq_mismatch' };
  }
  if (!isCredentialString(payload.uploadCredential) || !isUploadCredentialExpiry(payload.uploadCredentialExpiresAt)) {
    return { ok: false, code: 'budget_seq_mismatch' };
  }
  const execParams = validateExecParams(payload.execParams);
  if (execParams === null) return { ok: false, code: 'allowlist_violation' };
  return {
    ok: true,
    value: {
      sessionId: payload.sessionId,
      taskId: payload.taskId,
      leaseTtlSec,
      caseCount: payload.caseCount,
      execParams,
      budgetSeq: payload.budgetSeq,
      uploadCredential: payload.uploadCredential,
      uploadCredentialExpiresAt: payload.uploadCredentialExpiresAt,
    },
  };
}

export function validateActionExecute(payload: ActionExecutePayload): Validation<ActionExecutePayload> {
  if (!isCorrelationId(payload.sessionId) || !Number.isInteger(payload.budgetSeq) || payload.budgetSeq < 0) {
    return { ok: false, code: 'budget_seq_mismatch' };
  }
  if (!isExecutionAction(payload.action)) {
    return { ok: false, code: 'allowlist_violation' };
  }
  if (payload.action === 'wait' && (payload.params.seconds ?? 0) > MAX_WAIT_SEC) {
    return { ok: false, code: 'allowlist_violation' };
  }
  return { ok: true, value: payload };
}

export function validateObserve(payload: ObservePayload): Validation<ObservePayload> {
  if (!isCorrelationId(payload.sessionId) || !isCorrelationId(payload.requestId)) {
    return { ok: false, code: 'budget_seq_mismatch' };
  }
  return { ok: true, value: payload };
}
