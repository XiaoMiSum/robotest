/**
 * 脑图 Yjs 实时协作
 * WebsocketProvider 会自动把房间名（docId）拼到 URL 尾部，serverUrl 不能重复携带；
 * 浏览器 WebSocket 无法携带 Authorization 头，token 走查询参数供后端握手拦截器校验
 */
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getAccessToken } from '@/services'
import { resolveServerWebSocketUrl } from '@/utils/runtimeConfig'
import * as Y from 'yjs'
import { WebsocketProvider } from 'y-websocket'
import {
  publishCanvasToYjs,
  buildJsonFromYjs,
  applyRemoteDiff,
  type KmExportJson,
  type MinderLike,
} from '@/minder/yjsSync'
import type { Minder } from '@/minder/types'

export interface CollabUser {
  id?: string
  name: string
  avatarUrl?: string
}

export interface OnlineUser {
  id: string
  name: string
  avatarUrl: string
}

export function useMindmapYjs(
  getMinder: () => Minder | null,
  setWsProvider: (provider: unknown) => void,
  setApplyingRemote: (v: boolean) => void,
  syncSnapshotFromRemote: () => void,
  schedulePersist: () => void,
  getLocalUser?: () => CollabUser,
) {
  let ydoc: Y.Doc | null = null
  let wsProvider: WebsocketProvider | null = null
  const onlineUsers = ref<OnlineUser[]>([])
  const isConnected = ref(true)

  function handleServerTextFrame(raw: string) {
    try {
      const msg = JSON.parse(raw) as { type?: string; message?: string }
      if (msg.type === 'error') {
        ElMessage.error(msg.message ?? '文档保存失败')
      }
    } catch {
      /* 非 JSON 文本帧，忽略 */
    }
  }

  function patchProviderSocket() {
    const ws = (wsProvider as unknown as { ws?: (WebSocket & { __textPatched?: boolean }) | null } | null)?.ws
    if (!ws || ws.__textPatched) return
    ws.__textPatched = true
    const origin = ws.onmessage?.bind(ws)
    ws.onmessage = (event: MessageEvent) => {
      if (typeof event.data === 'string') {
        const p = wsProvider as unknown as { wsLastMessageReceived?: number } | null
        if (p) p.wsLastMessageReceived = Date.now()
        handleServerTextFrame(event.data)
        return
      }
      origin?.(event)
    }
  }

  function syncToYjs() {
    if (!ydoc) return
    const m = getMinder()
    if (!m) return
    publishCanvasToYjs(ydoc, m.exportJson() as unknown as KmExportJson)
  }

  function destroyYjs() {
    wsProvider?.destroy()
    ydoc?.destroy()
    wsProvider = null
    ydoc = null
    setWsProvider(null)
    onlineUsers.value = []
  }

  function setupYjs(docId: string) {
    destroyYjs()
    ydoc = new Y.Doc()
    const wsUrl = resolveServerWebSocketUrl('/ws/documents')
    wsProvider = new WebsocketProvider(wsUrl, docId, ydoc, {
      params: { token: getAccessToken() ?? '' },
    })
    setWsProvider(wsProvider)

    wsProvider.on('status', (event: { status: string }) => {
      isConnected.value = event.status === 'connected'
      if (event.status === 'connected') {
        patchProviderSocket()
        schedulePersist()
      }
    })

    const awareness = wsProvider.awareness
    // 在线头像与顶部导航栏用户头像同源：广播当前登录用户的真实身份与头像地址
    const localUser = getLocalUser?.()
    const localUserId = localUser?.id?.trim() || ''
    awareness.setLocalStateField('user', {
      id: localUserId,
      name: localUser?.name?.trim() || '匿名用户',
      avatarUrl: localUser?.avatarUrl?.trim() || '',
      // 刷新后旧连接的 awareness 状态会滞留到超时清理，用加入时间区分同一用户的新旧连接
      joinedAt: Date.now(),
    })
    awareness.on('change', () => {
      // 同一用户刷新浏览器会短暂并存新旧两个 clientId，按用户去重且只保留最新加入的一条；
      // 自身按用户 id 排除，避免刷新后把上一连接残留状态当成其他协作者
      const selfKey = localUserId || String(ydoc!.clientID)
      const byUser = new Map<string, OnlineUser & { joinedAt: number }>()
      awareness.getStates().forEach((state, clientId) => {
        const user = state.user as
          | { id?: unknown; name?: unknown; avatarUrl?: unknown; joinedAt?: unknown }
          | undefined
        if (!user) return
        const key = typeof user.id === 'string' && user.id ? user.id : String(clientId)
        if (key === selfKey) return
        const candidate = {
          id: key,
          name: typeof user.name === 'string' ? user.name : '',
          avatarUrl: typeof user.avatarUrl === 'string' ? user.avatarUrl : '',
          joinedAt: typeof user.joinedAt === 'number' ? user.joinedAt : 0,
        }
        const prev = byUser.get(key)
        if (!prev || candidate.joinedAt >= prev.joinedAt) byUser.set(key, candidate)
      })
      onlineUsers.value = Array.from(byUser.values(), (entry) => ({
        id: entry.id,
        name: entry.name,
        avatarUrl: entry.avatarUrl,
      }))
    })

    const ymap = ydoc.getMap('mindmap')
    ymap.observeDeep((_events, transaction) => {
      if (transaction.local) return
      const m = getMinder()
      if (!m) return
      const remoteJson = buildJsonFromYjs(ymap)
      if (!remoteJson) return
      setApplyingRemote(true)
      try {
        const localJson = m.exportJson() as unknown as KmExportJson
        const applied = applyRemoteDiff(m as unknown as MinderLike, localJson, remoteJson)
        if (!applied) m.importJson(remoteJson as unknown as Record<string, unknown>)
      } catch {
        m.importJson(remoteJson as unknown as Record<string, unknown>)
      } finally {
        setApplyingRemote(false)
      }
      syncSnapshotFromRemote()
    })
  }

  return {
    onlineUsers,
    isConnected,
    setupYjs,
    syncToYjs,
    destroyYjs,
  }
}
