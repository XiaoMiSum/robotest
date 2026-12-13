<script setup lang="ts">
import { computed, ref } from 'vue'
import type { FtEnvironmentListItem, FtPresetActionDTO } from '@/types'
import { stepTypeLabel } from '@/composables/project/functional-testing/environment/ftPresetValidation'
import { formatDateTime } from '@/utils/format'

const props = defineProps<{
  list: FtEnvironmentListItem[]
  loading: boolean
  error: string
  presetSteps: FtPresetActionDTO[]
  presetLoading: boolean
  presetError: string
  presetUpdatedAt: string | null
  inheritCount: number
}>()

const emit = defineEmits<{
  create: []
  edit: [id: string]
  copy: [id: string]
  test: [id: string]
  'set-default': [id: string]
  delete: [id: string]
  'retry-list': []
  'edit-preset': []
  'retry-preset': []
}>()

const keyword = ref('')

const filtered = computed(() => {
  const value = keyword.value.trim().toLowerCase()
  if (!value) return props.list
  return props.list.filter(
    (item) =>
      item.name.toLowerCase().includes(value) ||
      (item.description ?? '').toLowerCase().includes(value),
  )
})

const countText = computed(() => {
  const value = keyword.value.trim()
  return `共 ${filtered.value.length} 个环境${value ? `（匹配“${value}”）` : ''}`
})

const flowPills = computed(() => props.presetSteps.slice(0, 4))

function modeText(value?: string | null): string {
  if (value === 'override') return '自定义流程'
  if (value === 'disabled') return '不使用初始化流程'
  return '项目默认流程'
}

function modeType(value?: string | null): 'info' | 'primary' | 'warning' {
  if (value === 'override') return 'primary'
  if (value === 'disabled') return 'warning'
  return 'info'
}
</script>

<template>
  <div class="env-overview">
    <div class="env-overview__head">
      <div>
        <h1 class="env-overview__title">测试环境</h1>
        <p class="env-overview__desc">为 AI 执行配置入口、账号、执行参数与初始化流程。</p>
      </div>
      <el-button type="primary" @click="emit('create')">＋ 新建环境</el-button>
    </div>

    <section class="preset-banner">
      <div class="preset-banner__head">
        <div class="preset-banner__main">
          <div class="preset-banner__eyebrow">项目默认初始化流程</div>
          <div class="preset-banner__title">
            <span>AI 执行前先完成这些准备</span>
            <el-tag v-if="!presetError && !presetLoading" type="info" size="small" effect="plain">
              {{ presetSteps.length }} 步
            </el-tag>
          </div>
          <div v-if="!presetError" class="preset-banner__meta">
            <span>{{ inheritCount }} 个环境正在使用</span>
            <span>最近更新：{{ formatDateTime(presetUpdatedAt) }}</span>
          </div>
        </div>
        <el-button size="small" :disabled="Boolean(presetError)" @click="emit('edit-preset')">
          编辑默认流程
        </el-button>
      </div>

      <div v-if="presetError" class="preset-banner__error" role="alert">
        <span>项目默认流程加载失败，环境配置仍可继续编辑。</span>
        <el-button
          link
          type="primary"
          size="small"
          :loading="presetLoading"
          @click="emit('retry-preset')"
        >
          重试
        </el-button>
      </div>
      <el-skeleton v-else-if="presetLoading" :rows="1" animated />
      <div v-else-if="flowPills.length" class="preset-banner__flow">
        <template v-for="(step, index) in flowPills" :key="index">
          <span v-if="index" class="preset-banner__arrow">→</span>
          <el-tag size="small" effect="plain">{{ index + 1 }}. {{ stepTypeLabel(step.action) }}</el-tag>
        </template>
        <template v-if="presetSteps.length > 4">
          <span class="preset-banner__arrow">→</span>
          <el-tag size="small" effect="plain">共 {{ presetSteps.length }} 步</el-tag>
        </template>
      </div>
      <p v-else class="preset-banner__empty">未配置项目默认流程，AI 将自主完成前置。</p>
    </section>

    <div class="env-overview__toolbar">
      <el-input
        v-model="keyword"
        class="env-overview__search"
        clearable
        placeholder="搜索环境名称 / 描述"
      />
      <span class="env-overview__count">{{ countText }}</span>
    </div>

    <div v-if="error" class="env-overview__error" role="alert">
      <span>环境列表加载失败，请重试。</span>
      <el-button link type="primary" size="small" @click="emit('retry-list')">重新加载</el-button>
    </div>

    <div v-else-if="loading" class="env-overview__grid">
      <div v-for="index in 3" :key="index" class="env-card env-card--skeleton">
        <el-skeleton :rows="4" animated />
      </div>
    </div>

    <div v-else-if="!list.length" class="env-overview__empty">
      <p class="env-overview__empty-title">还没有测试环境</p>
      <p class="env-overview__empty-desc">
        创建环境后，AI 执行才能知道从哪里进入系统、使用哪个账号、是否需要先执行登录流程。
      </p>
      <el-button type="primary" @click="emit('create')">新建第一个环境</el-button>
    </div>

    <div v-else-if="!filtered.length" class="env-overview__empty">
      <p class="env-overview__empty-title">没有匹配的环境</p>
      <p class="env-overview__empty-desc">换个关键词试试，或清空搜索查看全部环境。</p>
      <el-button @click="keyword = ''">清空搜索</el-button>
    </div>

    <div v-else class="env-overview__grid">
      <article v-for="env in filtered" :key="env.id" class="env-card">
        <div class="env-card__head">
          <div class="env-card__name">
            <span>{{ env.name }}</span>
            <el-tag v-if="env.isDefault" type="primary" size="small" effect="plain">默认</el-tag>
          </div>
          <el-tag :type="modeType(env.presetMode)" size="small" effect="plain">
            {{ modeText(env.presetMode) }}
          </el-tag>
        </div>
        <p class="env-card__desc">{{ env.description || '暂无描述' }}</p>
        <div class="env-card__meta">
          <span>入口 <b>{{ env.entryCount ?? 0 }}</b></span>
          <span>账号 <b>{{ env.accountCount ?? 0 }}</b></span>
          <span>更新于 {{ formatDateTime(env.updatedAt) }}</span>
        </div>
        <p v-if="!env.entryCount" class="env-card__warn">
          未配置入口 URL，AI 执行无法从这个环境开始。
        </p>
        <div class="env-card__foot">
          <div class="env-card__actions">
            <el-button type="primary" size="small" @click="emit('edit', env.id)">编辑</el-button>
            <el-tooltip content="请先配置入口" :disabled="Boolean(env.entryCount)" placement="top">
              <span>
                <el-button
                  size="small"
                  :disabled="!env.entryCount"
                  @click="emit('test', env.id)"
                >
                  测试连接
                </el-button>
              </span>
            </el-tooltip>
            <el-button size="small" @click="emit('copy', env.id)">复制</el-button>
            <el-button v-if="!env.isDefault" size="small" @click="emit('set-default', env.id)">
              设为默认
            </el-button>
            <el-button size="small" type="danger" plain @click="emit('delete', env.id)">删除</el-button>
          </div>
        </div>
      </article>
    </div>
  </div>
</template>

<style scoped>
.env-overview {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-height: 0;
  overflow: auto;
}
.env-overview__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.env-overview__title {
  margin: 0;
  font-size: 22px;
  color: var(--el-text-color-primary);
}
.env-overview__desc {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.preset-banner {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
}
.preset-banner__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.preset-banner__eyebrow {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-bottom: 4px;
}
.preset-banner__title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 16px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.preset-banner__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 8px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.preset-banner__flow {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.preset-banner__arrow {
  color: var(--el-text-color-placeholder);
}
.preset-banner__empty {
  margin: 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.preset-banner__error {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--el-color-danger);
}
.env-overview__toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
.env-overview__search {
  max-width: 320px;
}
.env-overview__count {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.env-overview__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: 12px;
}
.env-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
}
.env-card--skeleton {
  min-height: 180px;
}
.env-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}
.env-card__name {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: 16px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  overflow-wrap: anywhere;
}
.env-card__desc {
  margin: 0;
  font-size: 13px;
  color: var(--el-text-color-secondary);
  min-height: 20px;
}
.env-card__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.env-card__warn {
  margin: 0;
  padding: 6px 8px;
  font-size: 12px;
  color: var(--el-color-warning-dark-2);
  background: var(--el-color-warning-light-9);
  border-radius: 4px;
}
.env-card__foot {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: auto;
}
.env-card__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.env-overview__error {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  font-size: 12px;
  color: var(--el-color-danger);
  border: 1px solid var(--el-color-danger-light-7);
  border-radius: 6px;
  background: var(--el-color-danger-light-9);
}
.env-overview__empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 48px 16px;
  text-align: center;
  border: 1px dashed var(--el-border-color);
  border-radius: 8px;
}
.env-overview__empty-title {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
}
.env-overview__empty-desc {
  margin: 0;
  max-width: 560px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
</style>
