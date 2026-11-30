<script setup lang="ts">
import { computed } from 'vue'
import { useAuthStore } from '@/stores/auth'
import RunnerSettingsPanel from '@/components/settings/RunnerSettingsPanel.vue'
import { isDesktopClient } from '@/utils/clientForm'

const authStore = useAuthStore()
const desktop = isDesktopClient()

// V1 只开放执行端设置；常规/通知保留壳层呈现，不臆造持久化接口。
const clientName = computed(() => `${authStore.displayName || '当前用户'} 的 RoboTest`)
</script>

<template>
  <div class="personal-settings">
    <header class="personal-settings__head">
      <h1 class="personal-settings__title">个人设置</h1>
      <p class="personal-settings__hint">
        {{ desktop ? '桌面版' : 'Web 版' }} · 执行端设置仅在桌面版提供
      </p>
    </header>

    <el-tabs class="personal-settings__tabs" tab-position="left">
      <el-tab-pane label="常规">
        <section class="personal-settings__panel">
          <h2>常规</h2>
          <p>其他设置项不受执行端状态影响，可独立查看。</p>
          <el-form class="personal-settings__form" label-position="top">
            <el-form-item label="客户端名称">
              <el-input :model-value="clientName" disabled maxlength="50" />
            </el-form-item>
            <el-form-item label="默认启动页">
              <el-select model-value="workspaces" disabled>
                <el-option label="我的空间" value="workspaces" />
                <el-option label="项目工作台" value="dashboard" />
                <el-option label="AI 任务中心" value="tasks" />
              </el-select>
            </el-form-item>
          </el-form>
          <el-alert
            type="info"
            :closable="false"
            title="V1 仅开放执行端设置，常规项暂不支持修改。"
          />
        </section>
      </el-tab-pane>

      <el-tab-pane label="通知">
        <section class="personal-settings__panel">
          <h2>通知</h2>
          <p>执行端状态查询失败不阻塞此处设置。</p>
          <el-form class="personal-settings__form" label-position="top">
            <el-form-item label="通知邮箱">
              <el-input model-value="未设置" disabled />
            </el-form-item>
          </el-form>
          <el-alert
            type="info"
            :closable="false"
            title="V1 批次不发送完成 / 停批通知，状态在页面可见。"
          />
        </section>
      </el-tab-pane>

      <el-tab-pane v-if="desktop" label="执行端">
        <RunnerSettingsPanel />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped lang="scss">
.personal-settings {
  height: 100%;
  min-height: 0;
  padding: var(--space-lg);
  overflow: auto;
}

.personal-settings__head {
  margin-bottom: var(--space-lg);
}

.personal-settings__title {
  margin: 0;
  font-size: var(--font-size-2xl);
  font-weight: 600;
  color: var(--color-neutral-900);
}

.personal-settings__hint {
  margin: var(--space-xs) 0 0;
  font-size: var(--font-size-sm);
  color: var(--color-neutral-500);
}

.personal-settings__tabs {
  :deep(.el-tabs__header) {
    margin-right: var(--space-lg);
  }
}

.personal-settings__panel {
  max-width: 720px;

  h2 {
    margin: 0;
    font-size: var(--font-size-xl);
    font-weight: 600;
    color: var(--color-neutral-900);
  }

  p {
    margin: var(--space-xs) 0 var(--space-lg);
    font-size: var(--font-size-sm);
    color: var(--color-neutral-500);
  }
}

.personal-settings__form {
  max-width: 420px;
  margin-bottom: var(--space-md);
}
</style>
