import { readBridge } from './runtimeConfig'

export type ClientForm = 'desktop' | 'web'

let cached: ClientForm | null = null

/** 形态只决定显隐，一次判定后缓存，避免运行期桥变化造成界面漂移（交互 07 §1.4 / §5）。 */
export function getClientForm(): ClientForm {
  if (cached !== null) return cached
  cached = readBridge() === null ? 'web' : 'desktop'
  return cached
}

export function isDesktopClient(): boolean {
  return getClientForm() === 'desktop'
}

export function isWebClient(): boolean {
  return getClientForm() === 'web'
}
