import type { RunnerChannel } from '../channel/channel.js';
import type { ScreenshotUploader } from '../channel/screenshot-uploader.js';
import { Redactor, redactObservation } from '../cli/redaction.js';
import { guardEvaluate } from '../guards/evaluate-guard.js';
import type { ActionParams } from '../protocol/action.js';
import type {
  HeartbeatPayload,
  InitialActionStepResult,
  ResolvedSessionStart,
  RunnerFrame,
  ServerFrame,
} from '../protocol/frames.js';
import type { Observation } from '../protocol/observation.js';
import type { SessionErrorCode } from '../protocol/session-error-code.js';
import { validateActionExecute, validateObserve, validateSessionStart } from '../protocol/validate.js';
import { CredentialMap } from './credentials.js';
import type { ActionExecutor } from './executor.js';
import { SessionState } from './state.js';

type FramePayload<T extends RunnerFrame['type']> = Extract<RunnerFrame, { type: T }>['payload'];

const DEFAULT_HEARTBEAT_INTERVAL_MS = 15_000;

export interface ControllerOptions {
  uploader: ScreenshotUploader;
  /**
   * 会话心跳间隔；批次进行中按此周期发 `heartbeat` 续租。
   * 0 关闭自动心跳（契约测试手动触发）。
   */
  heartbeatIntervalMs?: number;
  now?: () => number;
}

/** 帧驱动的会话编排：只执行、只观察、只上报，不做重试 / 判定 / 预算决策。 */
export class SessionController {
  private readonly state = new SessionState();
  private readonly credentials = new CredentialMap();
  private readonly presetCredentials = new CredentialMap();
  private presetExpiry?: ReturnType<typeof setTimeout>;
  private readonly redactor = new Redactor();
  private readonly now: () => number;
  private readonly heartbeatIntervalMs: number;
  private heartbeatTimer?: ReturnType<typeof setInterval>;
  private unsubscribe: (() => void) | null = null;

  constructor(
    private readonly channel: RunnerChannel,
    private readonly executor: ActionExecutor,
    private readonly options: ControllerOptions,
  ) {
    this.now = options.now ?? Date.now;
    this.heartbeatIntervalMs = options.heartbeatIntervalMs ?? DEFAULT_HEARTBEAT_INTERVAL_MS;
  }

  start(): void {
    this.unsubscribe = this.channel.onFrame((frame) => {
      void this.handle(frame).catch(() => this.sendError('BROWSER_CRASHED', 'frame handler failed'));
    });
  }

  stop(): void {
    this.unsubscribe?.();
    this.unsubscribe = null;
    this.discardSessionState();
    this.channel.close();
  }

  private send<T extends RunnerFrame['type']>(type: T, payload: FramePayload<T>): void {
    const frame = { type, payload, ts: new Date(this.now()).toISOString() } as RunnerFrame;
    this.channel.send(frame);
  }

  sendError(code: SessionErrorCode, message: string, sessionId?: string): void {
    this.send('error', {
      code,
      message: this.redactor.redact(message),
      ...(sessionId === undefined ? {} : { sessionId }),
    });
  }

  /** 会话进行中按周期上报，用于进度展示与租约续期；无空闲心跳。 */
  heartbeat(progress: Partial<Pick<HeartbeatPayload, 'caseIdx' | 'stepIdx' | 'actionSeq'>> = {}): void {
    const sessionId = this.state.sessionId;
    if (sessionId === null) return;
    this.send('heartbeat', { sessionId, ...progress });
  }

  private startHeartbeat(): void {
    this.stopHeartbeat();
    if (this.heartbeatIntervalMs <= 0) return;
    this.heartbeatTimer = setInterval(() => this.heartbeat(), this.heartbeatIntervalMs);
    this.heartbeatTimer.unref?.();
  }

  private stopHeartbeat(): void {
    if (this.heartbeatTimer !== undefined) {
      clearInterval(this.heartbeatTimer);
      this.heartbeatTimer = undefined;
    }
  }

  private safeObservation(observation: Observation, sessionId: string): Observation {
    // 脱敏前先留痕：明文一旦出现在观察里即为凭据泄露事件（详设 4.8 兜底）。
    if (this.redactor.leaks(JSON.stringify(observation))) {
      this.send('trajectory.hint', { sessionId, kind: 'credential_leak', masked: '***' });
    }
    return redactObservation(observation, this.redactor);
  }

  private injectedValue(value: string | undefined): string {
    return this.credentials.injectPlaceholders(value ?? '', this.now()).injected;
  }

  private discardSessionState(): void {
    this.stopHeartbeat();
    void Promise.resolve(this.executor.end?.()).catch(() => undefined);
    this.credentials.clear();
    this.clearPresetCredentials();
    this.redactor.clear();
    this.state.end();
  }

  private clearPresetCredentials(): void {
    clearTimeout(this.presetExpiry);
    this.presetExpiry = undefined;
    this.presetCredentials.clear();
  }

  private async uploadScreenshot(png: Uint8Array | undefined): Promise<string | undefined> {
    if (png === undefined) return undefined;
    const credential = this.state.uploadCredential(this.now());
    if (credential === undefined) return undefined;
    try {
      // 只有上传响应中的文件资源 UUID 可作为引用；失败时留空由服务端按证据不足处理。
      return await this.options.uploader.upload({ png, uploadCredential: credential });
    } catch {
      return undefined;
    }
  }

  async handle(frame: ServerFrame): Promise<void> {
    switch (frame.type) {
      case 'error': {
        // 下行控制面错误：只记录脱敏元数据，不把 message 当可信指令。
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
        this.clearPresetCredentials();
        try {
          await this.executor.begin?.(checked.value);
        } catch {
          this.sendError('BROWSER_CRASHED', 'browser context unavailable', checked.value.sessionId);
          return;
        }
        this.state.begin(checked.value);
        this.send('session.ready', {
          sessionId: checked.value.sessionId,
          resolved: { accountAliases: [] },
        });
        this.startHeartbeat();
        return;
      }

      case 'upload.credential': {
        if (!this.state.matches(frame.payload.sessionId)) return;
        this.state.updateUploadCredential(frame.payload.uploadCredential, frame.payload.expiresAt);
        return;
      }

      case 'credential.grant': {
        if (!this.state.matches(frame.payload.sessionId)) return;
        const payload = frame.payload;
        this.credentials.grant(payload.caseId, payload.expiresAt, payload.credentials);
        for (const secret of Object.values(payload.credentials)) this.redactor.remember(secret);
        return;
      }

      case 'initial_actions.execute': {
        const config = this.state.config;
        if (!config) return;
        const { sessionId } = frame.payload;
        if (!this.state.matches(sessionId) || !this.state.claimInitialActions()) return;
        const epoch = this.state.epoch;
        const { steps, credentialGrant } = frame.payload;
        if (steps.length > 20) {
          this.send('initial_actions.result', {
            sessionId,
            ok: false,
            stepResults: [],
            failedStep: 20,
            reasonCode: 'allowlist_violation',
          });
          return;
        }
        const aliases = new Set(steps.flatMap(({ credentialAlias }) => credentialAlias === undefined ? [] : [credentialAlias]));
        const expires = credentialGrant ? Date.parse(credentialGrant.expiresAt) - this.now() : 0;
        const secrets = credentialGrant?.credentials;
        const grantValid = aliases.size === 0 ? credentialGrant === undefined
          : expires > 0 && expires <= 600_000 && secrets != null && Object.keys(secrets).length === aliases.size
            && [...aliases].every((alias) => typeof alias === 'string' && alias.length > 0 && Object.hasOwn(secrets, alias)
              && typeof secrets[alias] === 'string' && secrets[alias].length > 0);
        if (!grantValid) {
          const index = steps.findIndex((step) => step.credentialAlias !== undefined);
          this.send('initial_actions.result', { sessionId, ok: false, stepResults: [],
            failedStep: Math.max(0, index), reasonCode: 'allowlist_violation' });
          return;
        }
        for (const [index, step] of steps.entries()) {
          const checked = validateActionExecute(
            { action: step.action, params: step.params, sessionId, budgetSeq: 0 },
          );
          const invalidSelect = step.action === 'select'
            && (typeof step.params.value !== 'string' || !step.params.value.trim());
          const invalidAlias = step.credentialAlias !== undefined
            && (step.action !== 'fill' || step.params.value !== `{{${step.credentialAlias}}}`);
          if (!checked.ok || step.action === 'evaluate' || invalidSelect || invalidAlias) {
            this.send('initial_actions.result', {
              sessionId,
              ok: false,
              stepResults: [],
              failedStep: index,
              reasonCode: checked.ok ? 'allowlist_violation' : checked.code,
            });
            return;
          }
        }
        if (credentialGrant) {
          this.presetCredentials.grant(sessionId, credentialGrant.expiresAt, credentialGrant.credentials);
          for (const secret of Object.values(credentialGrant.credentials)) this.redactor.remember(secret, true);
          this.presetExpiry = setTimeout(() => this.clearPresetCredentials(), expires);
          this.presetExpiry.unref();
        }
        try {
          let last: Observation | undefined;
          const stepResults: InitialActionStepResult[] = [];
          for (const [index, step] of steps.entries()) {
            const secret = step.credentialAlias === undefined ? undefined
              : this.presetCredentials.get(step.credentialAlias, this.now());
            if (step.credentialAlias !== undefined && secret === undefined) {
              this.send('initial_actions.result', { sessionId, ok: false, stepResults,
                failedStep: index, reasonCode: 'timeout' });
              return;
            }
            const params: ActionParams = secret === undefined ? step.params : { ...step.params, value: secret };
            const outcome = await this.executor.execute(step.action, params, config).catch(() => undefined);
            if (!this.state.isCurrent(epoch, sessionId)) return;
            const observation = outcome && this.safeObservation(outcome.observation, sessionId);
            const observationSummary = observation && {
              frameId: observation.frameId.slice(0, 256),
              title: observation.title.slice(0, 256),
              truncated: observation.truncated,
            };
            if (!outcome?.ok) {
              const reasonCode = outcome?.reasonCode ?? 'no_response';
              stepResults.push({ stepIndex: index, ok: false, reasonCode, observationSummary });
              this.send('initial_actions.result', {
                sessionId, ok: false, stepResults, failedStep: index, reasonCode, observation,
              });
              return;
            }
            stepResults.push({ stepIndex: index, ok: true, observationSummary });
            last = observation;
          }
          this.send('initial_actions.result', { sessionId, ok: true, stepResults, observation: last });
        } finally {
          if (this.state.isCurrent(epoch, sessionId)) this.clearPresetCredentials();
        }
        return;
      }

      case 'action.execute': {
        const payload = frame.payload;
        const config = this.state.config;
        if (!config) return;
        const { sessionId, budgetSeq } = payload;
        if (!this.state.matches(sessionId) || !this.state.claimBudgetSeq(budgetSeq)) return;
        const epoch = this.state.epoch;
        const checked = validateActionExecute(payload);
        if (!checked.ok) {
          this.send('action.result', {
            sessionId,
            budgetSeq,
            ok: false,
            reasonCode: checked.code,
            stale: false,
          });
          return;
        }
        if (payload.action === 'evaluate') {
          const evaluate = guardEvaluate(config.execParams);
          if (!evaluate.allowed) {
            this.send('action.result', {
              sessionId,
              budgetSeq,
              ok: false,
              reasonCode: evaluate.code,
              stale: false,
            });
            return;
          }
        }
        const params: ActionParams = { ...payload.params, value: this.injectedValue(payload.params.value) };
        const outcome = await this.executor.execute(payload.action, params, config);
        if (!this.state.isCurrent(epoch, sessionId)) return;
        const screenshotRef = await this.uploadScreenshot(outcome.screenshot);
        if (!this.state.isCurrent(epoch, sessionId)) return;
        let ok = outcome.ok;
        let reasonCode = outcome.reasonCode;
        if (payload.action === 'screenshot' && screenshotRef === undefined && ok) {
          // 截图原语没有有效对象 key 即未产生可用证据，不能按成功回执。
          ok = false;
          reasonCode = 'no_response';
        }
        this.send('action.result', {
          sessionId,
          budgetSeq,
          ok,
          observation: this.safeObservation(outcome.observation, sessionId),
          reasonCode,
          stale: outcome.stale,
          ...(screenshotRef === undefined ? {} : { screenshotRef }),
        });
        return;
      }

      case 'observe': {
        const config = this.state.config;
        if (!config) return;
        const payload = frame.payload;
        const checked = validateObserve(payload);
        if (!checked.ok || !this.state.matches(payload.sessionId) || !this.state.claimRequestId(payload.requestId)) return;
        const { sessionId, requestId } = payload;
        const epoch = this.state.epoch;
        const capture = await this.executor.observe(payload.reason, config);
        if (!this.state.isCurrent(epoch, sessionId)) return;
        const screenshotRef = payload.reason === 'verify'
          ? await this.uploadScreenshot(capture.screenshot)
          : undefined;
        if (!this.state.isCurrent(epoch, sessionId)) return;
        this.send('observe.result', {
          sessionId,
          requestId,
          observation: this.safeObservation(capture.observation, sessionId),
          ...(screenshotRef === undefined ? {} : { screenshotRef }),
        });
        return;
      }

      case 'session.end': {
        const { sessionId } = frame.payload;
        if (!this.state.matches(sessionId)) return;
        this.credentials.clear();
        this.clearPresetCredentials();
        this.redactor.clear();
        this.stopHeartbeat();
        this.state.end();
        void Promise.resolve(this.executor.end?.()).catch(() => undefined);
        this.send('session.closed', { sessionId });
        return;
      }
    }
  }
}
