<script setup lang="ts">
import { computed, onBeforeUnmount, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useNavStore } from '@/stores/nav'
import { useAiTaskStore } from '@/stores/aiTask'

/**
 * 顶栏 AI 任务指示器（交互 07 §1）：项目模式显隐，
 * 角标为进行中（status = running，含执行挂起）任务数，0 时不显示角标；点击进任务中心。
 */
const route = useRoute()
const router = useRouter()
const navStore = useNavStore()
const aiTaskStore = useAiTaskStore()

const visible = computed(() => navStore.isProjectMode)

// 任务详情是任务中心的下钻页，共用入口激活态（交互 07 §1）
const active = computed(() => route.path.startsWith('/workspace/projects/ai/tasks'))

// 计数轮询随显隐启停（交互 07 §5）：workspace 模式时不空转请求
watch(
  visible,
  (show) => {
    if (show) aiTaskStore.startCountPolling()
    else aiTaskStore.stopCountPolling()
  },
  { immediate: true },
)

onBeforeUnmount(() => aiTaskStore.stopCountPolling())

// 提交/再次执行后均跳任务详情页：进入任务中心域即刷新角标，不等下一轮 15s 轮询
watch(
  () => route.path,
  (path) => {
    if (visible.value && path.startsWith('/workspace/projects/ai/tasks')) {
      void aiTaskStore.refreshRunningCount()
    }
  },
)

function openTaskCenter(): void {
  void router.push('/workspace/projects/ai/tasks')
}
</script>

<template>
  <el-tooltip v-if="visible" content="AI 任务" placement="bottom" :show-after="300">
    <button
      type="button"
      class="top-nav__icon-btn top-nav__icon-btn--icon-only"
      :class="{ 'top-nav__icon-btn--active': active }"
      aria-label="AI 任务"
      @click="openTaskCenter"
    >
      <el-badge :value="aiTaskStore.runningCount" :hidden="aiTaskStore.runningCount === 0">
        <svg class="top-nav__ai-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M12 3.5l1.7 4.8 4.8 1.7-4.8 1.7L12 16.5l-1.7-4.8L5.5 10l4.8-1.7z"/>
          <path d="M18.5 16.5l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8z"/>
        </svg>
      </el-badge>
    </button>
  </el-tooltip>
</template>

<style scoped lang="scss">
.top-nav__icon-btn {
  display: flex;
  align-items: center;
  gap: 5px;
  padding: 6px 10px;
  border-radius: var(--radius-md);
  font-size: 12px;
  color: var(--shell-text);
  cursor: pointer;
  transition: all var(--transition-fast);
  white-space: nowrap;
  user-select: none;
  border: 0;
  background: transparent;
  font-family: inherit;

  &:hover {
    color: var(--color-neutral-900);
    background: var(--shell-item-hover);
  }

  &--active {
    color: var(--color-primary-700);
    background: var(--shell-item-active);
    font-weight: 500;
  }

  &--icon-only {
    padding: 7px 11px;
    min-width: 34px;
    justify-content: center;
  }
}

.top-nav__ai-icon {
  width: 16px;
  height: 16px;
  display: block;
  flex-shrink: 0;
}
</style>
