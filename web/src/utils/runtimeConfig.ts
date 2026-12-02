/** 桌面壳只读运行时配置；null 代表浏览器形态，网络层必须保持既有同源行为。 */
export interface RuntimeConfig {
  readonly serverOrigin: string
  readonly publicOrigin: string
}

export type BridgeResult<T> =
  | { readonly ok: true; readonly value: T }
  | { readonly ok: false; readonly error: string }

/** 桌面壳执行端生命周期状态；只用于界面呈现，不参与请求参数 */
export interface RunnerBridgeState {
  readonly status: 'offline' | 'registering' | 'online' | 'failed'
  readonly mode: string
  readonly runnerId: string | null
  readonly lastHeartbeatAt: string | null
  readonly failureSummary: string | null
}

export interface RunnerLogLine {
  readonly time: string
  readonly level: string
  readonly message: string
}

export interface ElectronBridgeLike {
  readonly getRuntimeConfig?: () => RuntimeConfig | null
  readonly getRunnerState?: () => Promise<BridgeResult<RunnerBridgeState>>
  readonly startRunner?: (payload: { readonly accessToken: string }) => Promise<BridgeResult<RunnerBridgeState>>
  readonly stopRunner?: () => Promise<BridgeResult<RunnerBridgeState>>
  readonly getRunnerLogTail?: (payload: { readonly lines: number }) => Promise<BridgeResult<RunnerLogLine[]>>
  readonly subscribeRunnerState?: (listener: (state: RunnerBridgeState) => void) => () => void
}

const configCache = new WeakMap<object, RuntimeConfig | null>()
const HTTP_PROTOCOLS = new Set(['http:', 'https:'])
const WS_PROTOCOLS = new Set(['ws:', 'wss:'])

export function readBridge(): ElectronBridgeLike | null {
  if (typeof window === 'undefined') return null
  const bridge: unknown = (window as Window & { electronBridge?: unknown }).electronBridge
  if (bridge === null || typeof bridge !== 'object') return null
  return bridge as ElectronBridgeLike
}

function normalizeOrigin(value: unknown): string | null {
  if (typeof value !== 'string' || value.length === 0) return null
  try {
    const parsed = new URL(value)
    if (parsed.protocol !== 'https:' || parsed.username || parsed.password) return null
    if (parsed.pathname !== '/' || parsed.search || parsed.hash) return null
    return parsed.origin
  } catch {
    return null
  }
}

/** 同步读取并冻结配置；桥缺失、旧壳无方法或配置非法时一律回落到浏览器语义。 */
export function getRuntimeConfig(): RuntimeConfig | null {
  const bridge = readBridge()
  if (bridge === null) return null

  const cached = configCache.get(bridge)
  if (cached !== undefined) return cached

  let config: RuntimeConfig | null = null
  try {
    const getter = bridge.getRuntimeConfig
    if (typeof getter === 'function') {
      const raw: unknown = getter.call(bridge)
      if (raw !== null && typeof raw === 'object' && !Array.isArray(raw)) {
        const candidate = raw as {
          readonly serverOrigin?: unknown
          readonly publicOrigin?: unknown
        }
        const serverOrigin = normalizeOrigin(candidate.serverOrigin)
        const publicOrigin = normalizeOrigin(candidate.publicOrigin)
        if (serverOrigin !== null && publicOrigin !== null) {
          config = Object.freeze({ serverOrigin, publicOrigin })
        }
      }
    }
  } catch {
    config = null
  }

  configCache.set(bridge, config)
  return config
}

function currentOrigin(): string | null {
  if (typeof window === 'undefined') return null
  const { origin, protocol, host } = window.location
  if (origin && origin !== 'null') return origin
  return protocol && host ? `${protocol}//${host}` : null
}

function tryParse(url: string): URL | null {
  try {
    return new URL(url)
  } catch {
    return null
  }
}

/** 只替换 origin，保留路径、查询串与片段；workspace/session 仍只走请求头。 */
function rewriteOrigin(url: string, origin: string): string {
  const target = new URL(origin)
  if (url.startsWith('//')) return rewriteOrigin(`${target.protocol}${url}`, origin)

  const parsed = tryParse(url)
  if (parsed === null) return new URL(url, origin).toString()
  if (!HTTP_PROTOCOLS.has(parsed.protocol) && !WS_PROTOCOLS.has(parsed.protocol)) return url

  parsed.protocol = target.protocol
  parsed.host = target.host
  parsed.username = ''
  parsed.password = ''
  return parsed.toString()
}

/** REST / SSE / 上传下载等指向后端的地址。 */
export function resolveServerUrl(url: string): string {
  const config = getRuntimeConfig()
  return config === null ? url : rewriteOrigin(url, config.serverOrigin)
}

/** 外发链接（邀请、报告分享等）指向用户可达的平台地址。 */
export function resolvePublicUrl(url: string): string {
  const config = getRuntimeConfig()
  if (config !== null) return rewriteOrigin(url, config.publicOrigin)

  if (url.startsWith('//')) {
    const protocol = typeof window === 'undefined' ? 'https:' : window.location.protocol
    return `${protocol}${url}`
  }
  const absolute = tryParse(url)
  if (absolute !== null) return absolute.toString()
  const origin = currentOrigin()
  return origin === null ? url : new URL(url, origin).toString()
}

/** Yjs 等 WebSocket 地址：配置存在时固定走 wss，浏览器形态沿用当前页面协议。 */
export function resolveServerWebSocketUrl(url: string): string {
  const config = getRuntimeConfig()
  if (config === null) {
    const origin = currentOrigin()
    if (origin === null) return url
    const parsed = new URL(url, origin)
    parsed.protocol =
      typeof window !== 'undefined' && window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    return parsed.toString()
  }

  const target = new URL(config.serverOrigin)
  const parsed = new URL(url, config.serverOrigin)
  parsed.protocol = 'wss:'
  parsed.host = target.host
  parsed.username = ''
  parsed.password = ''
  return parsed.toString()
}

/**
 * 后端返回的地址：绝对签名 URL 原文保留，相对路径按对外地址补全，
 * 避免改写签名主机导致对象存储校验失败。
 */
export function resolveReturnedUrl(url: string): string {
  const config = getRuntimeConfig()
  if (config === null || tryParse(url) !== null) return url
  return resolvePublicUrl(url)
}
