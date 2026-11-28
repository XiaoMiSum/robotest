import type { RunnerChannel } from '../channel/channel.js';
import { Redactor, redactObservation } from '../cli/redaction.js';
import { guardEvaluate } from '../guards/evaluate-guard.js';
import type { ActionParams } from '../protocol/action.js';
import type {
  HeartbeatPayload,
  RunnerFrame,
  RunnerMode,
  ServerFrame,
} from '../protocol/frames.js';
import type { Observation } from '../protocol/observation.js';
import type { SessionErrorCode } from '../protocol/session-error-code.js';
import { validateActionExecute, validateSessionStart } from '../protocol/validate.js';
import { PROTOCOL_VERSION } from '../protocol/version.js';
import { CredentialMap } from './credentials.js';
import type { ActionExecutor } from './executor.js';
import { SessionState } from './state.js';

type FramePayload<T extends RunnerFrame['type']> = Extract<RunnerFrame, { type: T }>['payload'];

export interface ControllerOptions {
  mode: RunnerMode;
  runnerId: string;
  now?: () => number;
}

/** 帧驱动的会话编排：只执行、只观察、只上报，不做重试 / 判定 / 预算决策。 */
export class SessionController {
  private readonly state: SessionState;
  private readonly credentials = new CredentialMap();
  private readonly redactor = new Redactor();
  private readonly now: () => number;
  private unsubscribe: (() => void) | null = null;
  private blocked = false;

  constructor(
    private readonly channel: RunnerChannel,
    private readonly executor: ActionExecutor,
    options: ControllerOptions,
  ) {
    this.state = new SessionState(options.mode, options.runnerId);
    this.now = options.now ?? Date.now;
  }

  start(): void {
    this.unsubscribe = this.channel.onFrame((frame) => {
      void this.handle(frame).catch(() => this.sendError('BROWSER_CRASHED', 'frame handler failed'));
    });
    this.send('register', {
      mode: this.state.mode,
      protocolVersion: PROTOCOL_VERSION,
    });
  }

  stop(): void {
    this.unsubscribe?.();
    this.unsubscribe = null;
    this.credentials.clear();
    this.redactor.clear();
    this.state.end();
    this.channel.close();
  }

  private send<T extends RunnerFrame['type']>(type: T, payload: FramePayload<T>): void {
    const frame = { type, payload, ts: new Date(this.now()).toISOString() } as RunnerFrame;
    this.channel.send(frame);
  }

  sendError(code: SessionErrorCode, message: string): void {
    this.send('error', { code, message: this.redactor.redact(message) });
  }

  heartbeat(progress: Partial<Pick<HeartbeatPayload, 'caseIdx' | 'stepIdx' | 'actionSeq'>> = {}): void {
    this.send('heartbeat', {
      runnerId: this.state.runnerId,
      status: this.state.active && !this.blocked ? 'busy' : 'idle',
      ...progress,
    });
  }

  private safeObservation(observation: Observation): Observation {
    // 脱敏前先留痕：明文一旦出现在观察里即为凭据泄露事件（详设 4.8 兜底）。
    if (this.redactor.leaks(JSON.stringify(observation))) {
      this.send('trajectory.hint', { kind: 'credential_leak', masked: '***' });
    }
    return redactObservation(observation, this.redactor);
  }

  private injectedValue(value: string | undefined): string {
    return this.credentials.injectPlaceholders(value ?? '', this.now()).injected;
  }

  async handle(frame: ServerFrame): Promise<void> {
    switch (frame.type) {
      case 'register.ack':
        return;

      case 'error': {
        // 下行控制面错误：只记录脱敏元数据，不把 message 当可信指令，不触发 WP-5 行为。
        const code = typeof frame.payload.code === 'string' ? frame.payload.code : 'UNKNOWN';
        console.warn(`[runner] server error code=${this.redactor.redact(code)}`);
        return;
      }

      case 'session.start': {
        if (this.state.active) return;
        const checked = validateSessionStart(frame.payload);
        // 详设未为畸形 session.start 定义 error 码；失败即不发 ready，由服务端有界等待兜底。
        if (!checked.ok) return;
        this.credentials.clear();
        this.state.begin(checked.value);
        this.blocked = false;
        this.send('session.ready', { resolved: { accountAliases: [] } });
        return;
      }

      case 'credential.grant': {
        if (!this.state.active) return;
        const payload = frame.payload;
        this.credentials.grant(payload.caseId, payload.expiresAt, payload.credentials);
        for (const secret of Object.values(payload.credentials)) this.redactor.remember(secret);
        return;
      }

      case 'initial_actions.execute': {
        const config = this.state.config;
        if (!config || this.blocked) return;
        const evaluateStep = frame.payload.steps.findIndex((step) => step.action === 'evaluate');
        if (evaluateStep >= 0) {
          this.send('initial_actions.result', {
            ok: false,
            failedStep: evaluateStep,
            reasonCode: 'allowlist_violation',
          });
          return;
        }
        // 服务端应已校验，但 Runner 仍做防御性校验，避免越界导航 / 超时 wait 被直跑。
        for (const [index, step] of frame.payload.steps.entries()) {
          const checked = validateActionExecute(
            { action: step.action, params: step.params, budgetSeq: 0 },
            config.originWhitelist,
          );
          if (!checked.ok) {
            this.send('initial_actions.result', {
              ok: false,
              failedStep: index,
              reasonCode: checked.code,
            });
            return;
          }
        }
        let last: Observation | undefined;
        for (const [index, step] of frame.payload.steps.entries()) {
          const params: ActionParams = { ...step.params, value: this.injectedValue(step.params.value) };
          const outcome = await this.executor.execute(step.action, params, config);
          const observation = this.safeObservation(outcome.observation);
          if (!outcome.ok) {
            this.send('initial_actions.result', {
              ok: false,
              failedStep: index,
              reasonCode: outcome.reasonCode ?? 'no_response',
              observation,
            });
            return;
          }
          last = observation;
        }
        this.send('initial_actions.result', { ok: true, observation: last });
        return;
      }

      case 'action.execute': {
        const config = this.state.config;
        if (!config || this.blocked) return;
        const payload = frame.payload;
        const checked = validateActionExecute(payload, config.originWhitelist);
        if (!checked.ok) {
          this.send('action.result', {
            budgetSeq: payload.budgetSeq,
            ok: false,
            reasonCode: checked.code,
            stale: false,
          });
          if (checked.code === 'whitelist_violation') this.blocked = true;
          return;
        }
        if (payload.action === 'evaluate') {
          const evaluate = guardEvaluate(config.execParams);
          if (!evaluate.allowed) {
            this.send('action.result', {
              budgetSeq: payload.budgetSeq,
              ok: false,
              reasonCode: evaluate.code,
              stale: false,
            });
            return;
          }
        }
        const params: ActionParams = { ...payload.params, value: this.injectedValue(payload.params.value) };
        const outcome = await this.executor.execute(payload.action, params, config);
        if (outcome.reasonCode === 'whitelist_violation' || outcome.reasonCode === 'readonly_violation') {
          this.blocked = true;
        }
        this.send('action.result', {
          budgetSeq: payload.budgetSeq,
          ok: outcome.ok,
          observation: this.safeObservation(outcome.observation),
          reasonCode: outcome.reasonCode,
          stale: outcome.stale,
          screenshotRef: outcome.screenshotRef,
        });
        return;
      }

      case 'observe': {
        const config = this.state.config;
        if (!config || this.blocked) return;
        const observation = await this.executor.observe(frame.payload.reason, config);
        this.send('observe.result', { observation: this.safeObservation(observation) });
        return;
      }

      case 'session.end': {
        this.credentials.clear();
        this.redactor.clear();
        this.state.end();
        this.blocked = false;
        this.send('session.closed', {});
        return;
      }
    }
  }
}
