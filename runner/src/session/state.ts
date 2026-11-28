import type { ResolvedSessionStart, RunnerMode } from '../protocol/frames.js';

export class SessionState {
  private value: ResolvedSessionStart | null = null;

  constructor(
    readonly mode: RunnerMode,
    readonly runnerId: string,
  ) {}

  get active(): boolean {
    return this.value !== null;
  }

  get config(): ResolvedSessionStart | null {
    return this.value;
  }

  begin(config: ResolvedSessionStart): void {
    this.value = config;
  }

  end(): void {
    this.value = null;
  }
}
