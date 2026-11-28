<script setup lang="ts">
import { computed } from 'vue'
import type { FtEnvironmentListItem } from '@/types'
import { presetModeText } from '@/composables/project/functional-testing/environment/ftEnvironmentPayload'

const props = defineProps<{
  list: FtEnvironmentListItem[]
  loading: boolean
  error: string
  selectedId: string
  canCopy: boolean
}>()

const emit = defineEmits<{
  select: [id: string]
  create: []
  copy: []
  retry: []
  'set-default': [id: string]
}>()

const ordered = computed(() =>
  [...props.list].sort((a, b) => Number(b.isDefault) - Number(a.isDefault)),
)

function modeText(value?: string | null): string {
  if (value === 'override' || value === 'disabled' || value === 'inherit') {
    return presetModeText(value)
  }
  return '项目默认'
}
</script>

<template>
  <section class="env-list-panel">
    <div class="env-list-panel__head">
      <strong>环境列表</strong>
      <div class="env-list-panel__buttons">
        <el-button type="primary" size="small" @click="emit('create')">＋ 新建</el-button>
        <el-tooltip content="请先选择源环境" :disabled="canCopy">
          <span>
            <el-button size="small" :disabled="!canCopy" @click="emit('copy')">复制所选环境</el-button>
          </span>
        </el-tooltip>
      </div>
    </div>

    <div v-if="error" class="env-list-panel__error" role="alert">
      <span>环境列表加载失败，请重试</span>
      <el-button link type="primary" size="small" @click="emit('retry')">重新加载</el-button>
    </div>
    <el-skeleton v-else-if="loading" :rows="4" animated />
    <div v-else-if="!ordered.length" class="env-list-panel__empty">
      <p>暂无环境，点击「＋ 新建」创建第一个环境</p>
      <el-button type="primary" size="small" @click="emit('create')">新建环境</el-button>
    </div>
    <ul v-else class="env-list-panel__items">
      <li
        v-for="env in ordered"
        :key="env.id"
        class="env-list-panel__item"
        :class="{ 'is-active': env.id === selectedId }"
      >
        <button type="button" class="env-list-panel__select" @click="emit('select', env.id)">
          <span class="env-list-panel__name">{{ env.name }}</span>
          <el-tag v-if="env.isDefault" type="primary" size="small" effect="plain">默认</el-tag>
          <span class="env-list-panel__meta">
            入口 {{ env.entryCount ?? 0 }} · 账号 {{ env.accountCount ?? 0 }} · 预置动作：{{
              modeText(env.presetMode)
            }}
          </span>
        </button>
        <el-button
          v-if="!env.isDefault"
          link
          type="primary"
          size="small"
          @click="emit('set-default', env.id)"
        >
          设为默认
        </el-button>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.env-list-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-height: 0;
  padding: 12px 16px;
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px;
}
.env-list-panel__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.env-list-panel__buttons {
  display: flex;
  gap: 8px;
}
.env-list-panel__error {
  color: var(--el-color-danger);
  font-size: 12px;
  display: flex;
  align-items: center;
  gap: 8px;
}
.env-list-panel__empty {
  color: var(--el-text-color-secondary);
  text-align: center;
  padding: 24px 0;
}
.env-list-panel__items {
  list-style: none;
  margin: 0;
  padding: 0;
  overflow: auto;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.env-list-panel__item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 4px;
  padding: 6px 8px;
  border-radius: 4px;
}
.env-list-panel__item.is-active {
  background: var(--el-color-primary-light-9);
}
.env-list-panel__select {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  flex: 1;
  min-width: 0;
  border: 0;
  background: transparent;
  cursor: pointer;
  text-align: left;
  color: inherit;
  padding: 0;
}
.env-list-panel__name {
  font-weight: 600;
}
.env-list-panel__meta {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
</style>
