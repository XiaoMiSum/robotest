import type { AxiosResponse, InternalAxiosRequestConfig } from 'axios'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import api, { ACTIVE_PROJECT_STORAGE_KEY, ACTIVE_WORKSPACE_STORAGE_KEY } from '@/services'
import type { FtEnvironmentSavePayload } from '@/types'
import {
  createFtEnvironment,
  deleteFtEnvironment,
  fetchFtEnvironment,
  fetchFtEnvironments,
  setFtEnvironmentDefault,
  updateFtEnvironment,
} from './environment'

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

function bodyOf(config: RequestConfig): unknown {
  return typeof config.data === 'string' ? (JSON.parse(config.data) as unknown) : config.data
}

const payload: FtEnvironmentSavePayload = {
  name: 'staging',
  isDefault: true,
  entryUrls: [{ name: 'Web端', url: 'https://app.example.com' }],
  accounts: [{ username: 'admin', alias: '管理员', role: 'admin', note: '' }],
  presetMode: 'inherit',
}

beforeEach(() => {
  vi.stubGlobal('localStorage', storage)
  storage.setItem(ACTIVE_WORKSPACE_STORAGE_KEY, 'ws-1')
  storage.setItem(ACTIVE_PROJECT_STORAGE_KEY, 'project-1')
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('functional-testing environment service', () => {
  it('按 OpenAPI 请求 /project/ft-environments，解包 Result 并注入项目双头', async () => {
    const items = [{ id: 'env-1', name: 'staging', isDefault: true }]
    const received: {
      url?: string
      params?: unknown
      workspace?: string
      project?: string
    } = {}

    withAdapter((config) => {
      received.url = config.url
      received.params = config.params
      received.workspace = config.headers['X-Active-Workspace'] as string | undefined
      received.project = config.headers['X-Active-Project'] as string | undefined
      return okResponse(config, { code: 200, data: items, msg: 'ok' })
    })

    await expect(fetchFtEnvironments()).resolves.toEqual(items)
    expect(received).toEqual({
      url: '/project/ft-environments',
      params: undefined,
      workspace: 'ws-1',
      project: 'project-1',
    })
  })

  it('详情走 /{id} 且 id 编码后入路径', async () => {
    const detail = { id: 'env/1', name: 'staging', presetMode: 'inherit' }
    const received: { url?: string; method?: string } = {}
    withAdapter((config) => {
      received.url = config.url
      received.method = config.method
      return okResponse(config, { code: 200, data: detail, msg: 'ok' })
    })

    await expect(fetchFtEnvironment('env/1')).resolves.toEqual(detail)
    expect(received).toEqual({ url: '/project/ft-environments/env%2F1', method: 'get' })
  })

  it('创建走 POST 并原样提交载荷（不替调用方补 password）', async () => {
    const created = { id: 'env-2', name: 'staging' }
    const received: { url?: string; method?: string; body?: unknown } = {}
    withAdapter((config) => {
      received.url = config.url
      received.method = config.method
      received.body = bodyOf(config)
      return okResponse(config, { code: 200, data: created, msg: 'ok' })
    })

    await expect(createFtEnvironment(payload)).resolves.toEqual(created)
    expect(received).toEqual({ url: '/project/ft-environments', method: 'post', body: payload })
  })

  it('更新走 PUT /{id}，载荷与 id 各自独立', async () => {
    const updated = { id: 'env-1', name: 'staging' }
    const received: { url?: string; method?: string; body?: unknown } = {}
    withAdapter((config) => {
      received.url = config.url
      received.method = config.method
      received.body = bodyOf(config)
      return okResponse(config, { code: 200, data: updated, msg: 'ok' })
    })

    await expect(updateFtEnvironment('env-1', payload)).resolves.toEqual(updated)
    expect(received).toEqual({ url: '/project/ft-environments/env-1', method: 'put', body: payload })
  })

  it('删除走 DELETE /{id}，返回解包后的布尔值', async () => {
    const received: { url?: string; method?: string } = {}
    withAdapter((config) => {
      received.url = config.url
      received.method = config.method
      return okResponse(config, { code: 200, data: true, msg: 'ok' })
    })

    await expect(deleteFtEnvironment('env-1')).resolves.toBe(true)
    expect(received).toEqual({ url: '/project/ft-environments/env-1', method: 'delete' })
  })

  it('设默认走 PUT /{id}/default', async () => {
    const received: { url?: string; method?: string } = {}
    withAdapter((config) => {
      received.url = config.url
      received.method = config.method
      return okResponse(config, { code: 200, data: true, msg: 'ok' })
    })

    await expect(setFtEnvironmentDefault('env-1')).resolves.toBe(true)
    expect(received).toEqual({ url: '/project/ft-environments/env-1/default', method: 'put' })
  })

  it('业务错误保留 code 与 msg 供页面按错误码定位分组', async () => {
    withAdapter((config) => okResponse(config, { code: 1000011031, data: null, msg: '名称已存在' }))

    await expect(createFtEnvironment(payload)).rejects.toMatchObject({
      code: 1000011031,
      message: '名称已存在',
    })
  })
})
