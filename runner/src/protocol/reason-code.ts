/** 详设 3.2.4：原因码单一事实源，Runner 只分类上报，不做重试 / 换路决策。 */
export const REASON_CODES = [
  'not_visible',
  'covered',
  'no_response',
  'not_found',
  'timeout',
  'evaluate_error',
  'whitelist_violation',
  'allowlist_violation',
  'allow_evaluate_disabled',
  'readonly_violation',
  'budget_seq_mismatch',
] as const;

export type ReasonCode = (typeof REASON_CODES)[number];

export function isReasonCode(value: unknown): value is ReasonCode {
  return typeof value === 'string' && (REASON_CODES as readonly string[]).includes(value);
}
