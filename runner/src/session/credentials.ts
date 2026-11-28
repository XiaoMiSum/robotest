/** 批次内内存凭据映射：按用例授予、切换 / 到期 / 批次结束即清零，不落盘不写日志。 */
export class CredentialMap {
  private readonly values = new Map<string, string>();
  private expiresAtMs = 0;
  private currentCaseId: string | null = null;

  get caseId(): string | null {
    return this.currentCaseId;
  }

  get aliases(): string[] {
    return [...this.values.keys()];
  }

  grant(caseId: string, expiresAt: string, credentials: Record<string, string>): void {
    const parsed = Date.parse(expiresAt);
    // 新用例到达即清空旧映射，避免跨用例残留明文。
    this.values.clear();
    this.currentCaseId = caseId;
    this.expiresAtMs = Number.isFinite(parsed) ? parsed : 0;
    for (const [alias, secret] of Object.entries(credentials)) {
      if (typeof secret === 'string' && secret.length > 0) this.values.set(alias, secret);
    }
  }

  expired(now: number): boolean {
    return this.expiresAtMs === 0 || now >= this.expiresAtMs;
  }

  get(alias: string, now: number): string | undefined {
    if (this.expired(now)) {
      this.clear();
      return undefined;
    }
    return this.values.get(alias);
  }

  clear(): void {
    this.values.clear();
    this.currentCaseId = null;
    this.expiresAtMs = 0;
  }

  /**
   * 占位符仅在内存替换为明文，调用方不得把结果写入帧或日志。
   * 回传仍使用占位符原文，由服务端轨迹留痕。
   */
  injectPlaceholders(value: string, now: number): { injected: string; replacements: number } {
    if (this.expired(now)) this.clear();
    let injected = value;
    let replacements = 0;
    for (const alias of this.aliases) {
      const secret = this.get(alias, now);
      if (secret === undefined) continue;
      const token = `{{${alias}}}`;
      if (injected.includes(token)) {
        injected = injected.split(token).join(secret);
        replacements += 1;
      }
    }
    return { injected, replacements };
  }
}
