import type { ExecutionAction, PresetStep } from './action.js';
import type { ActionParams } from './action.js';
import type { SessionScoped } from './correlation.js';
import type { Observation } from './observation.js';
import type { ReasonCode } from './reason-code.js';
import type { SessionErrorCode } from './session-error-code.js';

export interface Frame<T extends string, P> {
  type: T;
  payload: P;
  ts: string;
}

export type RunnerMode = 'desktop-hosted' | 'cli';

export interface ExecParams {
  viewport?: { width: number; height: number };
  actionTimeout?: number;
  allowEvaluate?: boolean;
  readOnly?: boolean;
}

/** 缺省口径见详设 6.2：readOnly 缺省 false，allowEvaluate 缺省 false。 */
export interface ResolvedExecParams {
  viewport?: { width: number; height: number };
  actionTimeout: number;
  allowEvaluate: boolean;
  readOnly: boolean;
}

export interface SessionStartPayload extends SessionScoped {
  taskId: string;
  batchToken: string;
  leaseTtlSec?: number;
  caseCount: number;
  originWhitelist: string[];
  execParams: ExecParams;
  /** 服务端下发的上传授权，Runner 视为不透明串，不解析不落盘。 */
  uploadGrant?: string;
  budgetSeq: number;
}

export interface ResolvedSessionStart extends SessionScoped {
  taskId: string;
  batchToken: string;
  leaseTtlSec: number;
  caseCount: number;
  originWhitelist: readonly string[];
  execParams: ResolvedExecParams;
  uploadGrant?: string;
  budgetSeq: number;
}

export interface CredentialGrantPayload extends SessionScoped {
  caseId: string;
  expiresAt: string;
  credentials: Record<string, string>;
}

export interface InitialActionsExecutePayload extends SessionScoped {
  steps: PresetStep[];
  presetSource: 'project' | 'environment';
  credentialGrant?: Pick<CredentialGrantPayload, 'expiresAt' | 'credentials'>;
}

export interface ActionExecutePayload extends SessionScoped {
  action: ExecutionAction;
  params: ActionParams;
  budgetSeq: number;
}

export interface ObservePayload extends SessionScoped {
  requestId: string;
  reason: 'stale' | 'verify' | 'manual';
}

export interface SessionEndPayload extends SessionScoped {
  reason: 'done' | 'cancelled' | 'timeout';
}

export interface RegisterAckPayload {
  runnerId: string;
  owner: string | null;
  protocolVersion: string;
  /** v2 每次注册生成的新 UUID；令牌绑定后重连不得复用（详设 3.2.1）。 */
  connectionNonce?: string;
}

export type ServerFrame =
  | Frame<'register.ack', RegisterAckPayload>
  | Frame<'error', ServerErrorPayload>
  | Frame<'session.start', SessionStartPayload>
  | Frame<'credential.grant', CredentialGrantPayload>
  | Frame<'initial_actions.execute', InitialActionsExecutePayload>
  | Frame<'action.execute', ActionExecutePayload>
  | Frame<'observe', ObservePayload>
  | Frame<'session.end', SessionEndPayload>;

export interface RegisterPayload {
  mode: RunnerMode;
  protocolVersion: string;
  runnerId?: string;
}

/** 就绪摘要只含别名，不含密码原文（详设 3.2.2）。 */
export interface ResolvedSummary {
  accountAliases: string[];
}

export interface SessionReadyPayload extends SessionScoped {
  resolved: ResolvedSummary;
}

export interface ActionResultPayload extends SessionScoped {
  budgetSeq: number;
  ok: boolean;
  observation?: Observation;
  reasonCode?: ReasonCode;
  stale: boolean;
  screenshotRef?: string;
}

export interface InitialActionsResultPayload extends SessionScoped {
  ok: boolean;
  stepResults: InitialActionStepResult[];
  failedStep?: number;
  reasonCode?: ReasonCode;
  observation?: Observation;
}

export interface InitialActionStepResult {
  stepIndex: number;
  ok: boolean;
  reasonCode?: ReasonCode;
  observationSummary?: Pick<Observation, 'frameId' | 'title' | 'truncated'>;
}

export interface ObserveResultPayload extends SessionScoped {
  requestId: string;
  observation: Observation;
  screenshotRef?: string;
}

export interface TrajectoryHintPayload extends SessionScoped {
  kind: 'credential_leak';
  masked: string;
}

export interface HeartbeatPayload {
  runnerId: string;
  status: 'idle' | 'busy';
  /** 仅 busy（批次归属）心跳携带，空闲心跳不带（详设 3.2）。 */
  sessionId?: string;
  caseIdx?: number;
  stepIdx?: number;
  actionSeq?: number;
}

export interface ErrorPayload {
  code: SessionErrorCode;
  message: string;
  /** 带批次归属的 error 才携带；进程级 error 不带（详设 3.2）。 */
  sessionId?: string;
}

/** 服务端→Runner 控制面错误（详设 3.2.1）；与 Runner→Server error 方向不同。 */
export interface ServerErrorPayload {
  code: string;
  message: string;
}

export type SessionClosedPayload = SessionScoped;

export type RunnerFrame =
  | Frame<'register', RegisterPayload>
  | Frame<'session.ready', SessionReadyPayload>
  | Frame<'initial_actions.result', InitialActionsResultPayload>
  | Frame<'action.result', ActionResultPayload>
  | Frame<'observe.result', ObserveResultPayload>
  | Frame<'trajectory.hint', TrajectoryHintPayload>
  | Frame<'heartbeat', HeartbeatPayload>
  | Frame<'error', ErrorPayload>
  | Frame<'session.closed', SessionClosedPayload>;

export const SERVER_FRAME_TYPES = [
  'register.ack',
  'error',
  'session.start',
  'credential.grant',
  'initial_actions.execute',
  'action.execute',
  'observe',
  'session.end',
] as const;

export const RUNNER_FRAME_TYPES = [
  'register',
  'session.ready',
  'initial_actions.result',
  'action.result',
  'observe.result',
  'trajectory.hint',
  'heartbeat',
  'error',
  'session.closed',
] as const;
