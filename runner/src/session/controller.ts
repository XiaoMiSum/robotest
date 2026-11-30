import type { RunnerChannel } from '../channel/channel.js';
import type { ScreenshotAssociation, ScreenshotUploader } from '../channel/screenshot-uploader.js';
import { Redactor, redactObservation } from '../cli/redaction.js';
import { guardEvaluate } from '../guards/evaluate-guard.js';
import type { ActionParams } from '../protocol/action.js';
import type { ConnectionIdentity } from '../protocol/connection.js';
import type {
  HeartbeatPayload,
  InitialActionStepResult,
  ResolvedSessionStart,
  RunnerFrame,
  RunnerMode,
  ServerFrame,
} from '../protocol/frames.js';
import type { Observation } from '../protocol/observation.js';
import type { SessionErrorCode } from '../protocol/session-error-code.js';
import { validateActionExecute, validateObserve, validateSessionStart } from '../protocol/validate.js';
import { PROTOCOL_VERSION } from '../protocol/version.js';
import type { BatchTokenVerifier } from './batch-token.js';
import { BatchTokenReplayGuard } from './batch-token.js';
import { CredentialMap } from './credentials.js';
import type { ActionExecutor } from './executor.js';
import { SessionState } from './state.js';

type FramePayload<T extends RunnerFrame['type']> = Extract<RunnerFrame, { type: T }>['payload'];

export interface ControllerOptions {
  mode: RunnerMode;
  /** runnerId 由注册确认分配，重连复用；故按需读取而非构造时固化。 */
  runnerId: () => string | undefined;
  /** 当前已认证连接；重连换 nonce 后旧令牌与旧会话状态即作废。 */
  connection: () => ConnectionIdentity | null;
  tokenVerifier: BatchTokenVerifier;
  uploader: ScreenshotUploader;
  /** 独立控制器自行注册；托管在控制面上的 CLI 由控制面统一注册。缺省自行注册。 */
  register?: boolean;
  now?: () => number;
}

/** 帧驱动的会话编排：只执行、只观察、只上报，不做重试 / 判定 / 预算决策。 */
export class SessionController {
  private readonly state: SessionState;
  private readonly credentials = new CredentialMap();
  private readonly presetCredentials = new CredentialMap();
  private presetExpiry?: ReturnType<typeof setTimeout>;
  private readonly redactor = new Redactor();
  private readonly replay = new BatchTokenReplayGuard();
  private readonly now: () => number;
  private unsubscribe: (() => void) | null = null;
  private unsubscribeClose?: () => void;
  private blocked = false;
  private boundNonce: string | null = null;

  constructor(
    private readonly channel: RunnerChannel,
    private readonly executor: ActionExecutor,
    private readonly options: ControllerOptions,
  ) {
    this.state = new SessionState(options.mode, options.runnerId);
    this.now = options.now ?? Date.now;
  }

  start(): void {
    this.unsubscribeClose = this.channel.onClose?.(() => this.discardConnectionState());
    this.unsubscribe = this.channel.onFrame((frame) => {
      void this.handle(frame).catch(() => this.sendError('BROWSER_CRASHED', 'frame handler failed'));
    });
    if (this.options.register !== false) {
      this.send('register', {
        mode: this.state.mode,
        protocolVersion: PROTOCOL_VERSION,
      });
    }
  }

  stop(): void {
    this.unsubscribe?.();
    this.unsubscribe = null;
    this.unsubscribeClose?.();
    this.unsubscribeClose = undefined;
    this.discardConnectionState();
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

  /** 控制面托管的心跳定时器读取此状态；忙时带 sessionId 供租约续期与进度归属。 */
  heartbeatState(): { status: 'idle' | 'busy'; sessionId?: string } {
    const busy = this.state.active && !this.blocked;
    const sessionId = busy ? this.state.sessionId : null;
    return { status: busy ? 'busy' : 'idle', ...(sessionId === null ? {} : { sessionId }) };
  }

  heartbeat(progress: Partial<Pick<HeartbeatPayload, 'caseIdx' | 'stepIdx' | 'actionSeq'>> = {}): void {
    this.send('heartbeat', {
      runnerId: this.state.runnerId,
      ...this.heartbeatState(),
      ...progress,
    });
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

  private discardConnectionState(): void {
    void Promise.resolve(this.executor.end?.()).catch(() => undefined);
    this.replay.reset();
    this.boundNonce = null;
    this.credentials.clear();
    this.clearPresetCredentials();
    this.redactor.clear();
    this.state.end();
    this.blocked = false;
  }

  private clearPresetCredentials(): void {
    clearTimeout(this.presetExpiry);
    this.presetExpiry = undefined;
    this.presetCredentials.clear();
  }

  /** 断连或换 nonce 后，旧会话状态不得再被任何批次帧推进。 */
  private syncConnection(): ConnectionIdentity | null {
    const binding = this.options.connection();
    if (binding === null || binding.runnerId !== this.state.runnerId || binding.mode !== this.state.mode) {
      this.discardConnectionState();
      return null;
    }
    if (binding.connectionNonce !== this.boundNonce) {
      this.discardConnectionState();
      this.boundNonce = binding.connectionNonce;
    }
    return binding;
  }

  private async uploadScreenshot(
    config: ResolvedSessionStart,
    png: Uint8Array | undefined,
    association: ScreenshotAssociation,
  ): Promise<string | undefined> {
    if (config.uploadGrant === undefined || png === undefined) return undefined;
    try {
      // 只有上传响应中的对象 key 可作为引用；失败时留空由服务端按证据不足处理。
      return await this.options.uploader.upload({ grant: config.uploadGrant, png, association });
    } catch {
      return undefined;
    }
  }

  async handle(frame: ServerFrame): Promise<void> {
    const binding = this.syncConnection();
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
        if (this.state.active || binding === null) return;
        const checked = validateSessionStart(frame.payload);
        // 详设未为畸形 session.start 定义 error 码；失败即不发 ready，由服务端有界等待兜底。
        if (!checked.ok) return;
        const nowMs = this.now();
        const verified = this.options.tokenVerifier.verify(frame.payload.batchToken, {
          nowMs,
          binding,
          sessionId: checked.value.sessionId,
          taskId: checked.value.taskId,
          mode: this.state.mode,
          readOnly: checked.value.execParams.readOnly,
        });
        if (!verified.ok) {
          if (verified.code !== 'invalid') {
            this.sendError(verified.code, `session start rejected (${verified.code})`, checked.value.sessionId);
          }
          return;
        }
        if (!this.replay.consume(checked.value.sessionId, verified.claims.exp, nowMs)) return;
        this.credentials.clear();
        this.clearPresetCredentials();
        try {
          await this.executor.begin?.(checked.value);
        } catch {
          this.sendError('BROWSER_CRASHED', 'browser context unavailable', checked.value.sessionId);
          return;
        }
        this.state.begin(checked.value);
        this.blocked = false;
        this.send('session.ready', {
          sessionId: checked.value.sessionId,
          resolved: { accountAliases: [] },
        });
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
        if (!config || this.blocked) return;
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
            config.originWhitelist,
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
        if (!config || this.blocked) return;
        const { sessionId, budgetSeq } = payload;
        if (!this.state.matches(sessionId) || !this.state.claimBudgetSeq(budgetSeq)) return;
        const epoch = this.state.epoch;
        const checked = validateActionExecute(payload, config.originWhitelist);
        if (!checked.ok) {
          this.send('action.result', {
            sessionId,
            budgetSeq,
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
        if (outcome.reasonCode === 'whitelist_violation' || outcome.reasonCode === 'readonly_violation') {
          this.blocked = true;
        }
        const screenshotRef = await this.uploadScreenshot(config, outcome.screenshot, { kind: 'action', budgetSeq });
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
        if (!config || this.blocked) return;
        const payload = frame.payload;
        const checked = validateObserve(payload);
        if (!checked.ok || !this.state.matches(payload.sessionId) || !this.state.claimRequestId(payload.requestId)) return;
        const { sessionId, requestId } = payload;
        const epoch = this.state.epoch;
        const capture = await this.executor.observe(payload.reason, config);
        if (!this.state.isCurrent(epoch, sessionId)) return;
        const screenshotRef = payload.reason === 'verify'
          ? await this.uploadScreenshot(config, capture.screenshot, { kind: 'observe', requestId })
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
        this.state.end();
        this.blocked = false;
        void Promise.resolve(this.executor.end?.()).catch(() => undefined);
        this.send('session.closed', { sessionId });
        return;
      }
    }
  }
}
