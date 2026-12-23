import type { RunnerFrame } from '../protocol/frames.js';
import type { Observation } from '../protocol/observation.js';

const LOG_SECRET_PATTERNS: Array<{ pattern: RegExp; replacement: string }> = [
  { pattern: /("?(?:Authorization|authorization)"?\s*[:=]\s*"?Bearer\s+)[^\s",}]+/g, replacement: '$1***' },
  { pattern: /("(?:password|passwd|pwd|credentials|accessToken|taskToken|uploadCredential|token)"\s*:\s*)("[^"]*"|\{[^}]*\}|[^\s,}]+)/gi, replacement: '$1"***"' },
  { pattern: /\b(password|passwd|pwd|credentials|accessToken|taskToken|uploadCredential|token)\s*=\s*[^\s,}"']+/gi, replacement: '$1=***' },
];

export function redactForLog(input: string): string {
  let out = input;
  for (const { pattern, replacement } of LOG_SECRET_PATTERNS) out = out.replace(pattern, replacement);
  // URL userinfo 永不进日志。
  out = out.replace(/\/\/([^/@\s]+)@/g, '//***@');
  return out;
}

/** 统一脱敏过滤器：凭据值、Authorization、凭据帧内容在日志与回传中一律显示 ***。 */
export class Redactor {
  private readonly secrets = new Set<string>();

  remember(secret: string, includeShort = false): void {
    if (secret.length >= 4 || (includeShort && secret.length > 0)) this.secrets.add(secret);
  }

  clear(): void {
    this.secrets.clear();
  }

  redact(input: string): string {
    let out = input;
    for (const secret of [...this.secrets].sort((a, b) => b.length - a.length)) out = out.split(secret).join('***');
    return redactForLog(out);
  }

  redactFrame(frame: RunnerFrame): string {
    return this.redact(JSON.stringify(frame));
  }

  leaks(input: string): boolean {
    for (const secret of this.secrets) {
      if (input.includes(secret)) return true;
    }
    return false;
  }
}

/** 回传前兜底：任何观察字段携带明文凭据都先脱敏，再走 trajectory.hint 留痕。 */
export function redactObservation(observation: Observation, redactor: Redactor): Observation {
  return {
    ...observation,
    frameId: redactor.redact(observation.frameId),
    url: redactor.redact(observation.url),
    title: redactor.redact(observation.title),
    semantic: {
      pageType: redactor.redact(observation.semantic.pageType),
      toasts: observation.semantic.toasts.map((toast) => redactor.redact(toast)),
      dialogs: observation.semantic.dialogs.map((dialog) => redactor.redact(dialog)),
    },
    tabs: observation.tabs.map((tab) => ({
      ...tab,
      handle: redactor.redact(tab.handle),
      url: redactor.redact(tab.url),
      title: redactor.redact(tab.title),
    })),
    elements: observation.elements.map((element) => {
      const copy = { ...element };
      copy.ref = redactor.redact(copy.ref);
      copy.role = redactor.redact(copy.role);
      copy.text = redactor.redact(copy.text);
      if (copy.name !== undefined) copy.name = redactor.redact(copy.name);
      if (copy.placeholder !== undefined) copy.placeholder = redactor.redact(copy.placeholder);
      return copy;
    }),
  };
}
