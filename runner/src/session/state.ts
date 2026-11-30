import { isCorrelationId } from '../protocol/correlation.js';
import type { ResolvedSessionStart, RunnerMode } from '../protocol/frames.js';

export class SessionState {
  private value: ResolvedSessionStart | null = null;
  private readonly seenRequestIds = new Set<string>();
  private readonly seenBudgetSeqs = new Set<number>();
  private initialActionsClaimed = false;
  private generation = 0;

  constructor(
    readonly mode: RunnerMode,
    private readonly runnerIdProvider: () => string | undefined,
  ) {}

  get runnerId(): string {
    return this.runnerIdProvider() ?? '';
  }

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
    this.resetCorrelation();
  }

  end(): void {
    this.value = null;
    this.resetCorrelation();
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
