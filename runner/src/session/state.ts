import { isCorrelationId } from '../protocol/correlation.js';
import type { ResolvedSessionStart } from '../protocol/frames.js';

export class SessionState {
  private value: ResolvedSessionStart | null = null;
  private uploadCredentialValue: string | null = null;
  private uploadCredentialExpiresAtMs = 0;
  private readonly seenRequestIds = new Set<string>();
  private readonly seenBudgetSeqs = new Set<number>();
  private initialActionsClaimed = false;
  private generation = 0;

  get active(): boolean {
    return this.value !== null;
  }

  get config(): ResolvedSessionStart | null {
    return this.value;
  }

  get sessionId(): string | null {
    return this.value?.sessionId ?? null;
  }

  /** 会话切换即递增，异步完成时可据此判定回执是否仍属于原会话。 */
  get epoch(): number {
    return this.generation;
  }

  begin(config: ResolvedSessionStart): void {
    this.value = config;
    this.updateUploadCredential(config.uploadCredential, config.uploadCredentialExpiresAt);
    this.resetCorrelation();
  }

  end(): void {
    this.value = null;
    this.uploadCredentialValue = null;
    this.uploadCredentialExpiresAtMs = 0;
    this.resetCorrelation();
  }

  /** 上传凭据可经 `upload.credential` 帧刷新；新凭据覆盖旧值，旧凭据立即失效。 */
  updateUploadCredential(credential: string, expiresAt: string): void {
    this.uploadCredentialValue = credential;
    const parsed = Date.parse(expiresAt);
    this.uploadCredentialExpiresAtMs = Number.isFinite(parsed) ? parsed : 0;
  }

  /** 仅在会话进行中且未过期时返回可用上传凭据，否则清空并返回 undefined。 */
  uploadCredential(now: number): string | undefined {
    if (this.value === null) return undefined;
    if (this.uploadCredentialValue === null || now >= this.uploadCredentialExpiresAtMs) {
      this.uploadCredentialValue = null;
      this.uploadCredentialExpiresAtMs = 0;
      return undefined;
    }
    return this.uploadCredentialValue;
  }

  matches(sessionId: unknown): boolean {
    return this.value !== null && isCorrelationId(sessionId) && sessionId === this.value.sessionId;
  }

  isCurrent(epoch: number, sessionId: string): boolean {
    return this.generation === epoch && this.matches(sessionId);
  }

  claimRequestId(requestId: unknown): boolean {
    if (!isCorrelationId(requestId) || this.seenRequestIds.has(requestId)) return false;
    this.seenRequestIds.add(requestId);
    return true;
  }

  claimBudgetSeq(budgetSeq: unknown): boolean {
    if (typeof budgetSeq !== 'number' || !Number.isInteger(budgetSeq) || budgetSeq < 0 || this.seenBudgetSeqs.has(budgetSeq)) {
      return false;
    }
    this.seenBudgetSeqs.add(budgetSeq);
    return true;
  }

  claimInitialActions(): boolean {
    if (this.initialActionsClaimed) return false;
    this.initialActionsClaimed = true;
    return true;
  }

  private resetCorrelation(): void {
    this.seenRequestIds.clear();
    this.seenBudgetSeqs.clear();
    this.initialActionsClaimed = false;
    this.generation += 1;
  }
}
