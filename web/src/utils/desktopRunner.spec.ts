import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  readBridge: vi.fn(),
}))

vi.mock('./runtimeConfig', () => ({
  readBridge: mocks.readBridge,
}))

import { startDesktopRunner, stopDesktopRunner } from './desktopRunner'

beforeEach(() => {
  vi.clearAllMocks()
})

describe('desktopRunner 登录态托管', () => {
  it('桌面版登录后以业务 access token 启动本机执行端', async () => {
    const startRunner = vi.fn().mockResolvedValue({ ok: true, value: {} })
    mocks.readBridge.mockReturnValue({ startRunner })

    await startDesktopRunner('business-access-token')

    expect(startRunner).toHaveBeenCalledWith({ accessToken: 'business-access-token' })
  })

  it('Web 形态或空令牌时不触碰桥', async () => {
    const startRunner = vi.fn()
    mocks.readBridge.mockReturnValue({ startRunner })

    await startDesktopRunner('')
    await startDesktopRunner(null)

    expect(startRunner).not.toHaveBeenCalled()
  })

  it('启动失败不向登录链路抛出', async () => {
    mocks.readBridge.mockReturnValue({ startRunner: vi.fn().mockRejectedValue(new Error('boom')) })

    await expect(startDesktopRunner('token')).resolves.toBeUndefined()
  })

  it('登出时结束本机执行端，桥异常同样静默', async () => {
    const stopRunner = vi.fn().mockResolvedValue({ ok: true, value: {} })
    mocks.readBridge.mockReturnValue({ stopRunner })

    await stopDesktopRunner()

    expect(stopRunner).toHaveBeenCalledTimes(1)

    mocks.readBridge.mockReturnValue({ stopRunner: vi.fn().mockRejectedValue(new Error('gone')) })
    await expect(stopDesktopRunner()).resolves.toBeUndefined()
  })
})
