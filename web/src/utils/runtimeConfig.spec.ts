// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  getRuntimeConfig,
  resolvePublicUrl,
  resolveReturnedUrl,
  resolveServerUrl,
  resolveServerWebSocketUrl,
} from './runtimeConfig'

const CONFIG = Object.freeze({
  serverOrigin: 'https://api.example.com',
  publicOrigin: 'https://www.example.com',
})

function setBridge(value: unknown): void {
  Object.defineProperty(window, 'electronBridge', { configurable: true, value })
}

function clearBridge(): void {
  Reflect.deleteProperty(window, 'electronBridge')
}

function seedContext(): void {
  localStorage.setItem('robotest_active_workspace', 'ws-1')
  localStorage.setItem('robotest_active_project', 'project-1')
}

beforeEach(() => {
  localStorage.clear()
  clearBridge()
})

afterEach(() => {
  clearBridge()
  localStorage.clear()
})

describe('Electron 只读运行时配置', () => {
  it('桥或方法不存在时回落 null，完全保留浏览器形态', () => {
    expect(getRuntimeConfig()).toBeNull()

    setBridge({})
    expect(getRuntimeConfig()).toBeNull()
  })

  it('非 HTTPS、带路径或抛错的配置按 null 处理', () => {
    setBridge({
      getRuntimeConfig: () => ({
        serverOrigin: 'http://api.example.com',
        publicOrigin: 'https://www.example.com',
      }),
    })
    expect(getRuntimeConfig()).toBeNull()

    clearBridge()
    setBridge({
      getRuntimeConfig: () => ({
        serverOrigin: 'https://api.example.com/base',
        publicOrigin: 'https://www.example.com',
      }),
    })
    expect(getRuntimeConfig()).toBeNull()

    clearBridge()
    setBridge({
      getRuntimeConfig: () => {
        throw new Error('bridge broken')
      },
    })
    expect(getRuntimeConfig()).toBeNull()
  })

  it('合法配置返回冻结副本并缓存同一桥的首次结果', () => {
    const getter = vi.fn(() => CONFIG)
    setBridge({ getRuntimeConfig: getter })

    const first = getRuntimeConfig()
    const second = getRuntimeConfig()

    expect(first).toEqual(CONFIG)
    expect(first).not.toBe(CONFIG)
    expect(Object.isFrozen(first)).toBe(true)
    expect(second).toBe(first)
    expect(getter).toHaveBeenCalledTimes(1)
  })
})

describe('桌面形态 URL 归一化', () => {
  it('无配置时 REST 保持相对路径、外发链接与 WebSocket 保持当前页面同源', () => {
    seedContext()

    expect(resolveServerUrl('/api/auth/refresh')).toBe('/api/auth/refresh')
    expect(resolvePublicUrl('/join?token=a%2Fb')).toBe(`${window.location.origin}/join?token=a%2Fb`)
    expect(resolveServerWebSocketUrl('/ws/documents')).toBe(
      `${window.location.protocol === 'https:' ? 'wss:' : 'ws:'}//${window.location.host}/ws/documents`,
    )
    expect(resolveReturnedUrl('/objects/x?sig=1')).toBe('/objects/x?sig=1')
  })

  it('配置存在时 REST/SSE 与 WebSocket 使用 serverOrigin 的 HTTPS/WSS', () => {
    setBridge({ getRuntimeConfig: () => CONFIG })
    seedContext()

    const sseUrl = resolveServerUrl('/api/ai/conversations/c1/messages?seq=1#tail')
    expect(sseUrl).toBe('https://api.example.com/api/ai/conversations/c1/messages?seq=1#tail')
    expect(sseUrl).not.toContain('ws-1')
    expect(sseUrl).not.toContain('project-1')
    expect(resolveServerUrl('http://internal.example.com/api/files/1/download?q=1')).toBe(
      'https://api.example.com/api/files/1/download?q=1',
    )
    expect(resolveServerWebSocketUrl('/ws/documents')).toBe('wss://api.example.com/ws/documents')
  })

  it('外发链接使用 publicOrigin，只改 origin 且保留路径/查询/片段', () => {
    setBridge({ getRuntimeConfig: () => CONFIG })

    expect(resolvePublicUrl('/join?token=a%2Fb')).toBe('https://www.example.com/join?token=a%2Fb')
    expect(resolvePublicUrl('/share/api-report/1?token=x#top')).toBe(
      'https://www.example.com/share/api-report/1?token=x#top',
    )
    expect(resolvePublicUrl('https://old.example.com/share/x?token=y')).toBe(
      'https://www.example.com/share/x?token=y',
    )
  })

  it('后端返回的地址只有相对路径才补全，绝对签名 URL 原文保留', () => {
    setBridge({ getRuntimeConfig: () => CONFIG })
    const signed = 'https://objects.example.com/robotest/objects/x?X-Amz-Signature=abc'

    expect(resolveReturnedUrl(signed)).toBe(signed)
    expect(resolveReturnedUrl('/objects/x?sig=1')).toBe('https://www.example.com/objects/x?sig=1')
  })
})
