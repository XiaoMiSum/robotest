/** 详设 4.4：全帧导航、新标签、表单提交都与 navigate 共用同一 origin 判定。 */
export function isAllowedOrigin(url: string, whitelist: readonly string[]): boolean {
  let origin: string;
  try {
    origin = new URL(url).origin;
  } catch {
    return false;
  }
  return whitelist.includes(origin);
}
