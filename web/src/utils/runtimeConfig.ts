/**
 * Web 单一形态下的地址解析工具：所有后端地址按当前页面同源处理。
 *
 * 平台已废弃 Electron 桌面壳，不再读取任何桥接配置；保留这些函数的签名是为了让
 * 调用方（网络层 / 文件 / 邀请 / WebSocket）无需改动，语义收敛为「相对地址按当前源补全」。
 */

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

/** REST / SSE / 上传下载等指向后端的地址：相对路径直接交给浏览器按当前源解析。 */
export function resolveServerUrl(url: string): string {
  return url
}

/** 外发链接（邀请、报告分享等）指向平台可达地址：相对路径按当前源补全，绝对地址原文保留。 */
export function resolvePublicUrl(url: string): string {
  if (url.startsWith('//')) {
    const protocol = typeof window === 'undefined' ? 'https:' : window.location.protocol
    return `${protocol}${url}`
  }
  const absolute = tryParse(url)
  if (absolute !== null) return absolute.toString()
  const origin = currentOrigin()
  return origin === null ? url : new URL(url, origin).toString()
}

/** Yjs 等 WebSocket 地址：沿用当前页面协议（HTTPS → wss，其余 → ws）。 */
export function resolveServerWebSocketUrl(url: string): string {
  const origin = currentOrigin()
  if (origin === null) return url
  const parsed = new URL(url, origin)
  parsed.protocol =
    typeof window !== 'undefined' && window.location.protocol === 'https:' ? 'wss:' : 'ws:'
  return parsed.toString()
}

/**
 * 后端返回的地址：绝对签名 URL 原文保留，相对路径按当前源补全，
 * 避免改写签名主机导致对象存储校验失败。
 */
export function resolveReturnedUrl(url: string): string {
  if (tryParse(url) !== null) return url
  return resolvePublicUrl(url)
}
