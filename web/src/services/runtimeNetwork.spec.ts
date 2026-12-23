// @vitest-environment jsdom
import type { AxiosResponse, InternalAxiosRequestConfig } from 'axios'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

type RequestConfig = InternalAxiosRequestConfig & { _retry?: boolean }

function okResponse(config: InternalAxiosRequestConfig, data: unknown): AxiosResponse {
  return { data: { code: 200, data }, status: 200, statusText: 'OK', headers: {}, config }
}

beforeEach(() => {
  vi.resetModules()
  localStorage.clear()
  localStorage.setItem('robotest_active_workspace', 'ws-1')
  localStorage.setItem('robotest_active_project', 'project-1')
})

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  localStorage.clear()
})

describe('Web 单一形态网络层', () => {
  it('REST 基址为同源相对路径，上下文仍只经请求头传递', async () => {
    const { default: api } = await import('./index')
    expect(api.defaults.baseURL).toBe('/api')

    const observed: { config: RequestConfig | null } = { config: null }
    api.defaults.adapter = async (config) => {
      observed.config = config as RequestConfig
      return okResponse(config, null)
    }

    await api.get('/project/foo?workspaceId=leak')

    expect(observed.config?.url).toBe('/project/foo?workspaceId=leak')
    expect(observed.config?.headers).toMatchObject({
      'X-Active-Workspace': 'ws-1',
      'X-Active-Project': 'project-1',
    })
  })

  it('刷新与登出走同源相对路径，令牌头语义不变', async () => {
    const { default: axios } = await import('axios')
    const { default: api, setTokens } = await import('./index')
    const { revokeSession } = await import('./auth')

    setTokens('old-access', 'old-refresh')
    const post = vi.spyOn(axios, 'post')
    post.mockResolvedValueOnce({
      data: { code: 200, data: { accessToken: 'new-access', refreshToken: 'new-refresh' } },
    } as AxiosResponse)
    post.mockResolvedValueOnce({ data: { code: 200, data: null } } as AxiosResponse)

    api.defaults.adapter = async (config) => {
      const request = config as RequestConfig
      if (!request._retry) {
        return {
          data: { code: 401, data: null, msg: '鉴权失败' },
          status: 200,
          statusText: 'OK',
          headers: {},
          config,
        }
      }
      return okResponse(config, { value: 42 })
    }

    await api.get('/foo')
    await revokeSession('logout-access', 'logout-refresh')

    expect(post).toHaveBeenNthCalledWith(
      1,
      '/api/auth/refresh',
      null,
      expect.objectContaining({
        headers: expect.objectContaining({ 'X-Refresh-Token': 'old-refresh' }),
      }),
    )
    expect(post).toHaveBeenNthCalledWith(
      2,
      '/api/auth/logout',
      null,
      expect.objectContaining({
        headers: expect.objectContaining({
          Authorization: 'Bearer logout-access',
          'X-Refresh-Token': 'logout-refresh',
        }),
        timeout: 3000,
      }),
    )
  })

  it('SSE 请求地址为同源相对路径，上下文头与认证头保持既有语义', async () => {
    const { streamAssistantMessage } = await import('./assistantSse')
    const fetchMock = vi.fn().mockRejectedValue(new Error('offline'))
    vi.stubGlobal('fetch', fetchMock)
    localStorage.setItem('robotest_access_token', 'access-token')

    await expect(streamAssistantMessage('c1', { content: 'x' }, () => {})).rejects.toMatchObject({
      name: 'AssistantStreamInterruptedError',
    })

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/ai/conversations/c1/messages',
      expect.objectContaining({
        method: 'POST',
        headers: expect.objectContaining({
          Accept: 'text/event-stream',
          Authorization: 'Bearer access-token',
          'X-Active-Workspace': 'ws-1',
          'X-Active-Project': 'project-1',
        }),
      }),
    )
  })
})
