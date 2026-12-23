// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import {
  resolvePublicUrl,
  resolveReturnedUrl,
  resolveServerUrl,
  resolveServerWebSocketUrl,
} from './runtimeConfig'

function seedContext(): void {
  localStorage.setItem('robotest_active_workspace', 'ws-1')
  localStorage.setItem('robotest_active_project', 'project-1')
}

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  localStorage.clear()
})

describe('Web 单一形态地址解析', () => {
  it('REST 保持相对路径，上下文仍只经请求头传递', () => {
    seedContext()

    expect(resolveServerUrl('/api/auth/refresh')).toBe('/api/auth/refresh')
    expect(resolveServerUrl('/api/ai/conversations/c1/messages?seq=1#tail')).toBe(
      '/api/ai/conversations/c1/messages?seq=1#tail',
    )
  })

  it('外发链接按当前源补全，绝对地址原文保留', () => {
    expect(resolvePublicUrl('/join?token=a%2Fb')).toBe(`${window.location.origin}/join?token=a%2Fb`)
    expect(resolvePublicUrl('https://old.example.com/share/x?token=y')).toBe(
      'https://old.example.com/share/x?token=y',
    )
  })

  it('WebSocket 沿用当前页面协议与主机', () => {
    expect(resolveServerWebSocketUrl('/ws/documents')).toBe(
      `${window.location.protocol === 'https:' ? 'wss:' : 'ws:'}//${window.location.host}/ws/documents`,
    )
  })

  it('后端返回地址：相对路径补全当前源，绝对签名 URL 原文保留', () => {
    const signed = 'https://objects.example.com/robotest/objects/x?X-Amz-Signature=abc'

    expect(resolveReturnedUrl(signed)).toBe(signed)
    expect(resolveReturnedUrl('/objects/x?sig=1')).toBe(`${window.location.origin}/objects/x?sig=1`)
  })
})
