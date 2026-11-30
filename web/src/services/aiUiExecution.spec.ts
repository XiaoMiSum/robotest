import type { AxiosResponse, InternalAxiosRequestConfig } from 'axios'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import api, { ACTIVE_PROJECT_STORAGE_KEY, ACTIVE_WORKSPACE_STORAGE_KEY } from '@/services'
import { fetchAiActionLogs, fetchRunnerInstanceMine, issueRunnerOwnerToken } from '@/services/ai'
import { fetchAiExecPrecheck } from '@/services/project/functional-testing/plan'
import type { RunnerInstanceMine, RunnerOwnerToken, UiActionLogsResult, UiExecPrecheck } from '@/types'

class MemoryStorage {
  private readonly store = new Map<string, string>()

  getItem(key: string): string | null {
    return this.store.get(key) ?? null
  }

  setItem(key: string, value: string): void {
    this.store.set(key, String(value))
  }

  removeItem(key: string): void {
    this.store.delete(key)
  }
}

const storage = new MemoryStorage()
type RequestConfig = InternalAxiosRequestConfig

function okResponse(config: RequestConfig, body: unknown): AxiosResponse {
  return { data: body, status: 200, statusText: 'OK', headers: {}, config }
}

function withAdapter(handler: (config: RequestConfig) => AxiosResponse): void {
  api.defaults.adapter = async (config) => handler(config as RequestConfig)
}

beforeEach(() => {
  vi.stubGlobal('localStorage', storage)
  storage.setItem(ACTIVE_WORKSPACE_STORAGE_KEY, 'ws-1')
  storage.setItem(ACTIVE_PROJECT_STORAGE_KEY, 'project-1')
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('UI 执行服务契约', () => {
  it('precheck 走计划子路径并注入项目双头', async () => {
    const precheck = { runnable: true, snapshotRevision: 'r1' } as UiExecPrecheck
    const received: { url?: string; workspace?: string; project?: string } = {}
    withAdapter((config) => {
      received.url = config.url
      received.workspace = config.headers['X-Active-Workspace'] as string | undefined
      received.project = config.headers['X-Active-Project'] as string | undefined
      return okResponse(config, { code: 200, data: precheck, msg: 'ok' })
    })

    await expect(fetchAiExecPrecheck('plan/1')).resolves.toEqual(precheck)
    expect(received).toEqual({
      url: '/project/plans/plan%2F1/ai-exec/precheck',
      workspace: 'ws-1',
      project: 'project-1',
    })
  })

  it('动作明细走任务子路径并透传分页与过滤参数', async () => {
    const logs = { list: [], total: 0 } as UiActionLogsResult
    const received: { url?: string; params?: unknown; project?: string } = {}
    withAdapter((config) => {
      received.url = config.url
      received.params = config.params
      received.project = config.headers['X-Active-Project'] as string | undefined
      return okResponse(config, { code: 200, data: logs, msg: 'ok' })
    })

    await expect(fetchAiActionLogs('task-1', {
      executionId: 'exec-1',
      snapshotNodeId: 'node-1',
      pageNo: 2,
      pageSize: 100,
    })).resolves.toEqual(logs)
    expect(received).toEqual({
      url: '/ai/tasks/task-1/action-logs',
      params: {
        executionId: 'exec-1',
        snapshotNodeId: 'node-1',
        pageNo: 2,
        pageSize: 100,
      },
      project: 'project-1',
    })
  })

  it('执行端状态查询为 none 作用域，不泄漏上下文头', async () => {
    const mine = { runnerId: 'rnt-1', status: 'online' } as RunnerInstanceMine
    const received: { url?: string; method?: string; workspace?: string; project?: string; auth?: string } = {}
    withAdapter((config) => {
      received.url = config.url
      received.method = config.method
      received.workspace = config.headers['X-Active-Workspace'] as string | undefined
      received.project = config.headers['X-Active-Project'] as string | undefined
      received.auth = config.headers.Authorization as string | undefined
      return okResponse(config, { code: 200, data: mine, msg: 'ok' })
    })

    storage.setItem('robotest_access_token', 'access-1')
    await expect(fetchRunnerInstanceMine()).resolves.toEqual(mine)
    expect(received).toEqual({
      url: '/ai/runner-instances/mine',
      method: 'get',
      workspace: undefined,
      project: undefined,
      auth: 'Bearer access-1',
    })
  })

  it('ownerToken 走签发端点且不携带上下文头', async () => {
    const credential = { token: 'short-lived', expiresIn: 600 } as RunnerOwnerToken
    const received: { url?: string; method?: string; workspace?: string; project?: string } = {}
    withAdapter((config) => {
      received.url = config.url
      received.method = config.method
      received.workspace = config.headers['X-Active-Workspace'] as string | undefined
      received.project = config.headers['X-Active-Project'] as string | undefined
      return okResponse(config, { code: 200, data: credential, msg: 'ok' })
    })

    await expect(issueRunnerOwnerToken()).resolves.toEqual(credential)
    expect(received).toEqual({
      url: '/ai/runner-instances/owner-token',
      method: 'post',
      workspace: undefined,
      project: undefined,
    })
  })
})
