<script setup lang="ts">
import { computed } from 'vue'
import type { FtPresetActionDTO } from '@/types'
import type { FtStepIssue } from '@/composables/project/functional-testing/environment/ftPresetValidation'
import PresetStepEditor from './PresetStepEditor.vue'

const props = defineProps<{
  loading: boolean
  error: string
  saving: boolean
  dirty: boolean
  issues: FtStepIssue[]
  entryNames: string[]
  aliases: string[]
  usageCount: number
  referenceLoading: boolean
  referenceError: string
}>()

const emit = defineEmits<{
  back: []
  save: []
  retry: []
  change: []
  'retry-reference': []
}>()

const steps = defineModel<FtPresetActionDTO[]>({ required: true })

const stepErrorCount = computed(() => props.issues.filter((issue) => issue.index >= 0).length)
const hasGlobalIssue = computed(() => props.issues.some((issue) => issue.index < 0))
const entriesText = computed(() => (props.entryNames.length ? props.entryNames.join('、') : '暂无'))
const aliasesText = computed(() => (props.aliases.length ? props.aliases.join('、') : '暂无'))
</script>

<template>
  <div class="preset-page">
    <div class="preset-page__head">
      <div class="preset-page__head-left">
        <el-button size="small" @click="emit('back')">← 返回列表</el-button>
        <div>
          <h1 class="preset-page__title">
            <span>项目默认初始化流程</span>
            <el-tag v-if="dirty" type="warning" size="small" effect="plain">未保存</el-tag>
          </h1>
          <p class="preset-page__subtitle">
            项目下环境默认复用这套流程；环境选择「自定义」时可复制后修改。
          </p>
        </div>
      </div>
      <el-button
        type="primary"
        size="small"
        :loading="saving"
        :disabled="loading || Boolean(error)"
        @click="emit('save')"
      >
        保存默认流程
      </el-button>
    </div>

    <div v-if="error" class="preset-page__error" role="alert">
      <span>{{ error }}</span>
      <el-button link type="primary" size="small" :loading="loading" @click="emit('retry')">
        重试
      </el-button>
    </div>

    <div v-if="referenceError" class="preset-page__error" role="alert">
      <span>{{ referenceError }}</span>
      <el-button link type="primary" size="small" :loading="referenceLoading" @click="emit('retry-reference')">
        重新加载引用
      </el-button>
    </div>

    <div v-if="loading" class="preset-page__loading">
      <el-skeleton :rows="8" animated />
    </div>

    <div v-else class="preset-page__layout">
      <div class="preset-page__main">
        <section class="panel">
          <div class="panel__head">
            <div>
              <h2 class="panel__title">流程步骤</h2>
              <p class="panel__desc">用自然语言配置步骤。保存时会校验引用的入口/账号是否存在。</p>
            </div>
          </div>
          <PresetStepEditor
            v-model="steps"
            :entry-names="entryNames"
            :aliases="aliases"
            :issues="issues"
            empty-text="未配置项目默认流程，AI 将自主完成登录等前置。"
            @change="emit('change')"
          />
          <p v-if="stepErrorCount || hasGlobalIssue" class="field-error">
            有 {{ stepErrorCount }} 个步骤需要修正，请检查标红步骤。
          </p>
        </section>
      </div>

      <aside class="side-card">
        <h3 class="side-card__title">说明</h3>
        <div class="side-card__item"><span>被环境使用</span><span>{{ usageCount }} 个环境</span></div>
        <div class="side-card__item"><span>可用入口</span><span>{{ entriesText }}</span></div>
        <div class="side-card__item"><span>可用账号</span><span>{{ aliasesText }}</span></div>
        <p class="side-card__note">
          项目默认流程不直接绑定某一个环境；它引用入口名和账号别名。执行时会在所选环境里解析这些引用。
        </p>
        <p class="side-card__note">
          如果某个环境缺少被引用的入口或账号，执行前会明确失败并指出步骤。
        </p>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.preset-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-height: 0;
  overflow: auto;
}
.preset-page__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}
.preset-page__head-left {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}
.preset-page__title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  font-size: 22px;
  color: var(--el-text-color-primary);
}
.preset-page__subtitle {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.preset-page__error {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  font-size: 12px;
  color: var(--el-color-danger);
  border: 1px solid var(--el-color-danger-light-7);
  border-radius: 8px;
  background: var(--el-color-danger-light-9);
}
.preset-page__loading {
  padding: 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
}
.preset-page__layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 280px;
  gap: 16px;
  align-items: start;
}
.preset-page__main {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}
.panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
}
.panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.panel__title {
  margin: 0;
  font-size: 16px;
  color: var(--el-text-color-primary);
}
.panel__desc {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.side-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
}
.side-card__title {
  margin: 0 0 4px;
  font-size: 14px;
  color: var(--el-text-color-primary);
}
.side-card__item {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.side-card__item > span:last-child {
  color: var(--el-text-color-primary);
  text-align: right;
  overflow-wrap: anywhere;
}
.side-card__note {
  margin: 8px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--el-text-color-secondary);
}
.field-error {
  margin: 0;
  font-size: 12px;
  color: var(--el-color-danger);
}
@media (max-width: 1100px) {
  .preset-page__layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 760px) {
  .preset-page__head {
    flex-direction: column;
  }
}
</style>
