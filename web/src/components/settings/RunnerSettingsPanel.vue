<script setup lang="ts">
import { computed, onScopeDispose, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useDesktopRunner } from '@/composables/settings/useDesktopRunner'
import { formatHeartbeatAge } from '@/utils/format'

const {
  state: runnerState,
  runnerId,
  heartbeatAt,
  busy,
  currentTaskId,
  failureSummary,
  queryError,
  actionBusy,
  actionError,
  logLines,
  load,
  start,
  stop,
  loadLogs,
  startPolling,
} = useDesktopRunner()

const logDrawer = ref(false)
let logTimer: ReturnType<typeof setInterval> | null = null

const statusTag = computed(() => {
  switch (runnerState.value) {
    case 'online':
      return { type: 'success' as const, text: '在线（本机执行端）' }
    case 'registering':
      return { type: 'warning' as const, text: '正在注册…' }
    case 'failed':
      return { type: 'danger' as const, text: '启动失败' }
    case 'offline':
      return { type: 'info' as const, text: '本机执行端未启动' }
    default:
      return { type: 'info' as const, text: '' }
  }
})

const heartbeatText = computed(() => formatHeartbeatAge(heartbeatAt.value))

async function handleStart(): Promise<void> {
  const ok = await start()
  if (ok) ElMessage.success('执行端已在线')
  else if (actionError.value) ElMessage.error(actionError.value)
}

async function handleStop(): Promise<void> {
  try {
    await ElMessageBox.confirm('停止后本人批次将分派至共享执行端（若可用）', '停止本机执行端', {
      type: 'warning',
      confirmButtonText: '确认停止',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  const ok = await stop()
  if (ok) ElMessage.success('已停止本机执行端，状态转为离线')
  else if (actionError.value) ElMessage.error(actionError.value)
}

function stopLogPolling(): void {
  if (logTimer !== null) clearInterval(logTimer)
  logTimer = null
}

watch(logDrawer, async (open) => {
  stopLogPolling()
  if (!open) return
  await loadLogs()
  logTimer = setInterval(() => { void loadLogs() }, 2000)
})

onScopeDispose(stopLogPolling)
startPolling()
</script>

<template>
  <section class="runner-panel">
    <header class="runner-panel__head">
      <div>
        <h2 class="runner-panel__title">本机执行端</h2>
        <p class="runner-panel__hint">仅桌面版可见；状态来自服务端注册表，面板不与 Runner 直连。</p>
      </div>
      <el-tag type="info" effect="plain" size="small">桌面版专用</el-tag>
    </header>

    <el-card class="runner-panel__card" shadow="never">
      <template #header>
        <div class="runner-panel__card-head">
          <span>执行端状态</span>
          <span class="runner-panel__muted">每 5 秒刷新</span>
        </div>
      </template>

      <el-skeleton v-if="runnerState === 'loading'" :rows="4" animated />

      <template v-else-if="runnerState === 'queryError'">
        <el-alert type="error" :closable="false" title="状态获取失败">
          <template #default>
            <span>{{ queryError }}</span>
            <el-button link type="primary" @click="load">重试</el-button>
          </template>
        </el-alert>
      </template>

      <template v-else>
        <div class="runner-panel__status">
          <el-tag :type="statusTag.type" effect="light">
            <span class="runner-panel__dot" />{{ statusTag.text }}
          </el-tag>
          <span class="runner-panel__muted">状态源：GET /api/ai/runner-instances/mine</span>
        </div>

        <el-alert
          v-if="runnerState === 'failed'"
          type="error"
          :closable="false"
          :title="`启动失败：${failureSummary || '详情见本地日志'}`"
          class="runner-panel__inline-alert"
        />

        <el-descriptions class="runner-panel__desc" :column="2" size="small" border>
          <el-descriptions-item label="模式">
            <el-tag size="small" effect="plain">desktop-hosted</el-tag>
            <span class="runner-panel__muted">绑定：当前用户</span>
          </el-descriptions-item>
          <el-descriptions-item label="最近心跳">{{ heartbeatText }}</el-descriptions-item>
          <el-descriptions-item label="当前批次">
            <el-tag v-if="busy" type="warning" size="small">忙 · {{ currentTaskId }}</el-tag>
            <el-tag v-else type="info" size="small" effect="plain">空闲</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="实例 ID">{{ runnerId ?? '—' }}</el-descriptions-item>
        </el-descriptions>

        <div class="runner-panel__actions">
          <el-button
            v-if="runnerState === 'offline'"
            type="primary"
            :loading="actionBusy"
            @click="handleStart"
          >
            启动
          </el-button>
          <el-button
            v-else-if="runnerState === 'failed'"
            type="primary"
            :loading="actionBusy"
            @click="handleStart"
          >
            重试
          </el-button>
          <el-button v-else-if="runnerState === 'registering'" type="primary" disabled>
            启动中…
          </el-button>
          <el-button v-else :loading="actionBusy" @click="handleStop">停止</el-button>

          <el-button v-if="runnerState !== 'offline'" @click="logDrawer = true">查看日志</el-button>
          <span class="runner-panel__note">
            共享实例优先分派；无在线共享时本人实例兜底。
          </span>
        </div>

        <p v-if="actionError" class="runner-panel__error">{{ actionError }}</p>
      </template>
    </el-card>

    <el-alert
      class="runner-panel__tip"
      type="info"
      :closable="false"
      title="日志经统一脱敏过滤器处理；本面板不提供通道配置与日志导出。"
    />

    <el-drawer v-model="logDrawer" title="本机执行端日志" size="640px">
      <div class="runner-panel__logs">
        <p class="runner-panel__muted">默认尾部 200 行 · 敏感字段已脱敏为 ***</p>
        <ul>
          <li v-for="(line, index) in logLines" :key="index">
            <span>{{ line.time }}</span>
            <span>{{ line.level }}</span>
            <span>{{ line.message }}</span>
          </li>
        </ul>
      </div>
    </el-drawer>
  </section>
</template>

<style scoped lang="scss">
.runner-panel {
  max-width: 760px;
}

.runner-panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-md);
  margin-bottom: var(--block-gap);
}

.runner-panel__title {
  margin: 0;
  font-size: var(--font-size-2xl);
  font-weight: 600;
  color: var(--color-neutral-900);
}

.runner-panel__hint,
.runner-panel__muted {
  font-size: var(--font-size-sm);
  color: var(--color-neutral-500);
}

.runner-panel__hint {
  margin: var(--space-xs) 0 0;
}

.runner-panel__card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-sm);
}

.runner-panel__status {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-sm);
  flex-wrap: wrap;
  padding-bottom: var(--space-md);
  border-bottom: 1px solid var(--color-neutral-200);
}

.runner-panel__dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  margin-right: var(--space-xs);
  border-radius: 50%;
  background: currentColor;
}

.runner-panel__inline-alert {
  margin-top: var(--space-md);
}

.runner-panel__desc {
  margin-top: var(--space-md);
}

.runner-panel__actions {
  display: flex;
  align-items: center;
  gap: var(--space-sm);
  flex-wrap: wrap;
  margin-top: var(--space-md);
  padding-top: var(--space-md);
  border-top: 1px solid var(--color-neutral-200);
}

.runner-panel__note {
  flex: 1;
  min-width: 160px;
  font-size: var(--font-size-xs);
  color: var(--color-neutral-500);
}

.runner-panel__error {
  margin: var(--space-sm) 0 0;
  font-size: var(--font-size-sm);
  color: var(--color-danger);
}

.runner-panel__tip {
  max-width: 760px;
  margin-top: var(--space-md);
}

.runner-panel__logs {
  ul {
    max-height: 60vh;
    overflow: auto;
    margin: var(--space-sm) 0 0;
    padding: var(--space-sm);
    list-style: none;
    font-family: var(--font-mono);
    font-size: var(--font-size-xs);
    line-height: 1.65;
    background: var(--color-neutral-50);
    border: 1px solid var(--color-neutral-200);
    border-radius: var(--radius-md);
  }

  li {
    display: flex;
    gap: var(--space-sm);
    word-break: break-all;
  }
}
</style>
