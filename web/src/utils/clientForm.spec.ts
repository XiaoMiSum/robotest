// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

function setBridge(value: unknown): void {
  Object.defineProperty(window, 'electronBridge', { configurable: true, value })
}

function clearBridge(): void {
  Reflect.deleteProperty(window, 'electronBridge')
}

async function freshModule(): Promise<typeof import('./clientForm')> {
  vi.resetModules()
  return import('./clientForm')
}

beforeEach(() => {
  clearBridge()
})

afterEach(() => {
  clearBridge()
})

describe('客户端形态单例', () => {
  it('无桥判定为 Web 版', async () => {
    const clientForm = await freshModule()

    expect(clientForm.getClientForm()).toBe('web')
    expect(clientForm.isWebClient()).toBe(true)
    expect(clientForm.isDesktopClient()).toBe(false)
  })

  it('存在 Electron 桥判定为桌面版', async () => {
    setBridge({})
    const clientForm = await freshModule()

    expect(clientForm.getClientForm()).toBe('desktop')
    expect(clientForm.isDesktopClient()).toBe(true)
  })

  it('一次判定后缓存，桥后续变化不漂移', async () => {
    const clientForm = await freshModule()
    expect(clientForm.getClientForm()).toBe('web')

    setBridge({})
    expect(clientForm.getClientForm()).toBe('web')
    expect(clientForm.isDesktopClient()).toBe(false)
  })

  it('桥不是对象时回落 Web 版', async () => {
    setBridge('electronBridge')
    const clientForm = await freshModule()

    expect(clientForm.getClientForm()).toBe('web')
  })
})
