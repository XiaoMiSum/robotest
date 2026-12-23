<script setup lang="ts">
import { computed, watch } from 'vue'
import { useFilePreview } from '@/composables/admin/useFilePreview'
import type { FileItem } from '@/types'

const props = defineProps<{
  modelValue: boolean
  file: FileItem | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
}>()

// el-dialog 的 v-model：对外收敛为 update:modelValue，关闭仅切换可见性
const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value),
})

const { loading, errorMsg, previewUrl, kind, load, reset, download } = useFilePreview()

watch(
  () => [props.modelValue, props.file?.id ?? ''] as const,
  ([open]) => {
    if (open) {
      void load(props.file)
    } else {
      reset()
    }
  },
)
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="file?.fileName || '文件预览'"
    width="860px"
    top="8vh"
    append-to-body
    destroy-on-close
    class="file-preview-dialog"
    @closed="reset"
  >
    <div v-loading="loading" class="file-preview__body">
      <el-alert v-if="errorMsg" type="error" :closable="false" show-icon :title="errorMsg" />
      <div v-else-if="kind === 'unsupported'" class="file-preview__unsupported">
        <el-icon class="file-preview__unsupported-icon"><Document /></el-icon>
        <p class="file-preview__unsupported-title">该文件类型暂不支持在线预览</p>
        <p class="file-preview__unsupported-desc">请下载后使用本地应用打开</p>
      </div>
      <template v-else-if="previewUrl">
        <el-image
          v-if="kind === 'image'"
          :src="previewUrl"
          fit="contain"
          :preview-src-list="[previewUrl]"
          class="file-preview__image"
        />
        <video v-else-if="kind === 'video'" :src="previewUrl" controls class="file-preview__media" />
        <audio v-else-if="kind === 'audio'" :src="previewUrl" controls class="file-preview__audio" />
        <iframe v-else :src="previewUrl" class="file-preview__frame" title="文件预览" />
      </template>
    </div>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
      <el-button type="primary" @click="download(file)">下载</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.file-preview__body {
  min-height: 360px;
}

.file-preview__frame {
  width: 100%;
  height: 68vh;
  border: 0;
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
}

.file-preview__image {
  display: block;
  max-height: 68vh;
  margin: 0 auto;
}

.file-preview__media {
  display: block;
  max-width: 100%;
  max-height: 68vh;
  margin: 0 auto;
}

.file-preview__audio {
  width: 100%;
}

.file-preview__unsupported {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 64px 24px;
  color: var(--el-text-color-secondary);
}

.file-preview__unsupported-icon {
  font-size: 40px;
  color: var(--el-text-color-placeholder);
}

.file-preview__unsupported-title {
  margin: 0;
  font-size: 15px;
  color: var(--el-text-color-regular);
}

.file-preview__unsupported-desc {
  margin: 0;
  font-size: 13px;
}
</style>
