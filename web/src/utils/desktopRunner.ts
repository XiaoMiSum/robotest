import { readBridge } from './runtimeConfig'

/**
 * 桌面版随登录托管本机执行端（详设 4.1）：登录后自动拉起，登出 / 会话失效后立即下线。
 * Web 形态没有窄 IPC 桥，直接跳过；启动失败由设置面板呈现，不阻断登录链路。
 */
export async function startDesktopRunner(accessToken: string | null | undefined): Promise<void> {
  if (typeof accessToken !== 'string' || accessToken === '') return
  const invoke = readBridge()?.startRunner
  if (typeof invoke !== 'function') return
  try {
    await invoke({ accessToken })
  } catch {
    // 桌面壳会将失败态推送到设置面板，此处只需避免阻断登录。
  }
}

/** 尽力结束执行端子进程；失败不影响本地会话清理与服务端令牌撤销。 */
export async function stopDesktopRunner(): Promise<void> {
  const invoke = readBridge()?.stopRunner
  if (typeof invoke !== 'function') return
  try {
    await invoke()
  } catch {
    // 子进程可能已退出，停止失败无需向上抛出。
  }
}
