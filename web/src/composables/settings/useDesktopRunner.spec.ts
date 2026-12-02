// @vitest-environment jsdom
import { effectScope } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useDesktopRunner } from './useDesktopRunner'

const h = vi.hoisted(() => ({
  mine: vi.fn<() => Promise<unknown>>(),
  token: vi.fn<() => string | null>(),
  bridge: null as Record<string, unknown> | null,
}))

vi.mock('@/services', () => ({
  getAccessToken: () => h.token(),
}))

vi.mock('@/services/ai', () => ({
  fetchRunnerInstanceMine: () => h.mine(),
}))

vi.mock('@/utils/runtimeConfig', () => ({
  readBridge: () => h.bridge,
}))

function mountComposable() {
  const scope = effectScope()
  let api!: ReturnType<typeof useDesktopRunner>
  scope.run(() => { api = useDesktopRunner() })
  return { api, scope }
}

beforeEach(() => {
  h.mine.mockReset().mockResolvedValue(null)
  h.token.mockReset().mockReturnValue('business-access-token')
  h.bridge = null
  vi.useFakeTimers()
})

afterEach(() => {
  vi.useRealTimers()
})

describe('本机执行端 composable', () => {
  it('无实例时呈离线，启动桥缺失时给出本地错误', async () => {
    const { api, scope } = mountComposable()

    await api.load()
    expect(api.state.value).toBe('offline')
    expect(await api.start()).toBe(false)
    expect(api.actionError.value).toContain('不支持启动')
    scope.stop()
  })

  it('按服务端状态呈现在线与忙，并每 5 秒续拉', async () => {
    h.mine.mockResolvedValue({
      runnerId: 'rnt-1',
      mode: 'desktop-hosted',
      status: 'online',
      protocolVersion: 'v1',
      lastHeartbeatAt: '2026-11-30T12:00:00Z',
      currentTaskId: 'task-1',
    })
    const { api, scope } = mountComposable()
    api.startPolling()
    await vi.advanceTimersByTimeAsync(0)

    expect(api.state.value).toBe('online')
    expect(api.busy.value).toBe(true)
    expect(api.currentTaskId.value).toBe('task-1')

    await vi.advanceTimersByTimeAsync(5000)
    expect(h.mine).toHaveBeenCalledTimes(2)
    scope.stop()
  })

  it('启动复用登录态 access token，不进入任何暴露状态', async () => {
    const startRunner = vi.fn().mockResolvedValue({
      ok: true,
      value: {
        status: 'registering',
        mode: 'desktop-hosted',
        runnerId: null,
        lastHeartbeatAt: null,
        failureSummary: null,
      },
    })
    h.bridge = { startRunner }
    const { api, scope } = mountComposable()

    expect(await api.start()).toBe(true)
    expect(h.token).toHaveBeenCalledTimes(1)
    expect(startRunner).toHaveBeenCalledWith({ accessToken: 'business-access-token' })
    expect(api.state.value).toBe('registering')
    expect(JSON.stringify({
      state: api.state.value,
      instance: api.instance.value,
      runnerId: api.runnerId.value,
      actionError: api.actionError.value,
    })).not.toContain('business-access-token')
    scope.stop()
  })

  it('桥推送失败态时脱敏摘要并展示重试入口状态', () => {
    const holder: { listener: ((state: unknown) => void) | null } = { listener: null }
    h.bridge = {
      subscribeRunnerState: (fn: (state: unknown) => void) => {
        holder.listener = fn
        return () => { holder.listener = null }
      },
    }
    const { api, scope } = mountComposable()

    holder.listener?.({
      status: 'failed',
      mode: 'desktop-hosted',
      runnerId: null,
      lastHeartbeatAt: null,
      failureSummary: 'handshake Bearer abc123 password=pwd123 rejected',
    })

    expect(api.state.value).toBe('failed')
    expect(api.failureSummary.value).toBe('handshake Bearer *** password=*** rejected')
    scope.stop()
    expect(holder.listener).toBeNull()
  })

  it('查询失败只影响本区块，可重试恢复', async () => {
    h.mine.mockRejectedValueOnce(new Error('network down')).mockResolvedValue(null)
    const { api, scope } = mountComposable()

    await api.load()
    expect(api.state.value).toBe('queryError')
    expect(api.queryError.value).toBe('network down')

    await api.load()
    expect(api.state.value).toBe('offline')
    expect(api.queryError.value).toBe('')
    scope.stop()
  })

  it('日志尾部按 200 行读取并通过脱敏桥返回', async () => {
    const lines = [{ time: '12:00:00.000', level: 'INFO', message: 'header Authorization=***' }]
    const getRunnerLogTail = vi.fn().mockResolvedValue({ ok: true, value: lines })
    h.bridge = { getRunnerLogTail }
    const { api, scope } = mountComposable()

    await api.loadLogs()

    expect(getRunnerLogTail).toHaveBeenCalledWith({ lines: 200 })
    expect(api.logLines.value).toEqual(lines)
    scope.stop()
  })

  it('停止先清桥状态再重查服务端注册表', async () => {
    const stopRunner = vi.fn().mockResolvedValue({
      ok: true,
      value: {
        status: 'offline',
        mode: 'desktop-hosted',
        runnerId: null,
        lastHeartbeatAt: null,
        failureSummary: null,
      },
    })
    h.bridge = { stopRunner }
    const { api, scope } = mountComposable()

    expect(await api.stop()).toBe(true)
    expect(stopRunner).toHaveBeenCalledTimes(1)
    expect(h.mine).toHaveBeenCalledTimes(1)
    expect(api.state.value).toBe('offline')
    scope.stop()
  })
})
