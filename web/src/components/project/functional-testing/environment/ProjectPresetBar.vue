<script setup lang="ts">
import type { FtPresetActionDTO } from '@/types'
import type { FtStepIssue } from '@/composables/project/functional-testing/environment/ftPresetValidation'
import PresetActionEditor from './PresetActionEditor.vue'

defineProps<{
  count: number
  loading: boolean
  error: string
  expanded: boolean
  saving: boolean
  issues: FtStepIssue[]
  referenceError: string
  referenceLoading: boolean
  referenceComplete: boolean
  entryNames: string[]
  aliases: string[]
}>()

const emit = defineEmits<{
  edit: []
  cancel: []
  save: []
  retry: []
  'retry-reference': []
}>()

const steps = defineModel<FtPresetActionDTO[]>({ required: true })
</script>

<template>
  <section class="preset-bar">
    <div class="preset-bar__head">
      <strong>预置动作（项目默认）</strong>
      <span v-if="!error" class="preset-bar__count">{{ count }} 步</span>
      <el-button
        v-if="!error && !expanded"
        link
        type="primary"
        size="small"
        :loading="loading"
        @click="emit('edit')"
      >
        编辑
      </el-button>
      <span class="preset-bar__hint">项目级默认；环境可选继承 / 覆盖 / 禁用</span>
    </div>

    <div v-if="error" class="preset-bar__error" role="alert">
      <span>预置动作加载失败，环境表单其余部分仍可操作</span>
      <el-button link type="primary" size="small" @click="emit('retry')">重试</el-button>
    </div>

    <template v-else-if="expanded">
      <div v-if="referenceError" class="preset-bar__error" role="alert">
        <span>{{ referenceError }}</span>
        <el-button link type="primary" size="small" :loading="referenceLoading" @click="emit('retry-reference')">
          重试
        </el-button>
      </div>
      <PresetActionEditor
        v-model="steps"
        :entry-names="entryNames"
        :aliases="aliases"
        :issues="issues"
      />
      <div class="preset-bar__actions">
        <el-button
          type="primary"
          size="small"
          :loading="saving"
          :disabled="!referenceComplete"
          @click="emit('save')"
        >
          完成
        </el-button>
        <el-button size="small" @click="emit('cancel')">取消</el-button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.preset-bar {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px 16px;
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px;
}
.preset-bar__head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.preset-bar__count {
  color: var(--el-text-color-secondary);
}
.preset-bar__hint {
  margin-left: auto;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.preset-bar__error {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--el-color-danger);
  font-size: 12px;
}
.preset-bar__actions {
  display: flex;
  gap: 8px;
}
</style>
