import type { AxiosResponse, InternalAxiosRequestConfig } from 'axios'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import api, { ACTIVE_PROJECT_STORAGE_KEY, ACTIVE_WORKSPACE_STORAGE_KEY } from '@/services'
import type { FtPresetActionDTO } from '@/types'
import { fetchFtPresetActions, saveFtPresetActions } from './presetActions'

type RequestConfig = InternalAxiosRequestConfig

function okResponse(config: RequestConfig, body: unknown): AxiosResponse {
  return { data: body, status: 200, statusText: 'OK', headers: {}, config }
}

function withAdapter(handler: (config: RequestConfig) => AxiosResponse): void {
  api.defaults.adapter = async (config) => handler(config as RequestConfig)
}

const steps: FtPresetActionDTO[] = [
  { action: 'navigate', params: { entryName: 'Web端' } },
  { action: 'press', params: { key: 'Enter' } },
]

beforeEach(() => {
  vi.stubGlobal('localStorage', {
    getItem: (key: string) =>
      key === ACTIVE_WORKSPACE_STORAGE_KEY
        ? 'ws-1'
        : key === ACTIVE_PROJECT_STORAGE_KEY
          ? 'project-1'
          : null,
    setItem: () => undefined,
    removeItem: () => undefined,
  })
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('ft preset actions service', () => {
  it('查询项目级预置动作并解包 { steps, updatedAt }', async () => {
    const data = { steps, updatedAt: '2026-11-28T00:00:00Z' }
    const received: { url?: string; method?: string; workspace?: string; project?: string } = {}
    withAdapter((config) => {
      received.url = config.url
      received.method = config.method
      received.workspace = config.headers['X-Active-Workspace'] as string | undefined
      received.project = config.headers['X-Active-Project'] as string | undefined
      return okResponse(config, { code: 200, data, msg: 'ok' })
    })

    await expect(fetchFtPresetActions()).resolves.toEqual(data)
    expect(received).toEqual({
      url: '/project/ft-preset-actions',
      method: 'get',
      workspace: 'ws-1',
      project: 'project-1',
    })
  })

  it('保存全量覆盖 steps，载荷只含 steps', async () => {
    let body: unknown
    withAdapter((config) => {
      body = typeof config.data === 'string' ? (JSON.parse(config.data) as unknown) : config.data
      return okResponse(config, { code: 200, data: true, msg: 'ok' })
    })

    await expect(saveFtPresetActions(steps)).resolves.toBe(true)
    expect(body).toEqual({ steps })
  })

  it('服务端拒绝时保留业务码供编辑器保持展开', async () => {
    withAdapter((config) => okResponse(config, { code: 1000011033, data: null, msg: '预置动作不合法' }))

    await expect(saveFtPresetActions(steps)).rejects.toMatchObject({
      code: 1000011033,
      message: '预置动作不合法',
    })
  })
})
