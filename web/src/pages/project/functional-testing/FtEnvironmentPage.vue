<script setup lang="ts">
import { computed, onMounted } from 'vue'
import ProjectPresetBar from '@/components/project/functional-testing/environment/ProjectPresetBar.vue'
import EnvironmentListPanel from '@/components/project/functional-testing/environment/EnvironmentListPanel.vue'
import EnvironmentFormPanel from '@/components/project/functional-testing/environment/EnvironmentFormPanel.vue'
import { useFtEnvironmentPage } from '@/composables/project/functional-testing/environment/useFtEnvironmentPage'
import { useFtPresetActions } from '@/composables/project/functional-testing/environment/useFtPresetActions'
import { usePresetReferenceOptions } from '@/composables/project/functional-testing/environment/usePresetReferenceOptions'

let invalidateReference = (): void => {}
const environment = useFtEnvironmentPage({ onEnvironmentChanged: () => invalidateReference() })
const preset = useFtPresetActions()
const reference = usePresetReferenceOptions(() =>
  environment.list.value.map((item) => item.id),
)
invalidateReference = () => reference.invalidate()

const {
  list: environments,
  listLoading,
  listError,
  detailLoading,
  detailError,
  selectedId,
  formMode,
  draft,
  envSteps,
  dirty: environmentDirty,
  saving: environmentSaving,
  testing: environmentTesting,
  formIssues,
  highlightGroup,
  isNew,
  markDirty,
  clearHighlight,
  loadList,
  doSelect,
  selectEnvironment,
  startCreate,
  startCopy,
  cancelCreate,
  save: saveEnvironment,
  testConnection: testEnvironmentConnection,
  setDefault,
  remove,
  confirmLeave: confirmEnvironmentLeave,
} = environment
const {
  committed: presetSteps,
  draft: presetDraft,
  error: presetError,
  loading: presetLoading,
  expanded: presetExpanded,
  saving: presetSaving,
  issues: presetIssues,
  load: loadPreset,
  beginEdit,
  cancelEdit,
  confirmLeave: confirmPresetLeave,
  save: savePresetSteps,
} = preset
const {
  loading: referenceLoading,
  referenceOptions,
  load: loadReference,
} = reference

const canCopy = computed(() => Boolean(selectedId.value && !isNew.value))
const showFormEmpty = computed(
  () => !environments.value.length && !listLoading.value && !listError.value && !isNew.value,
)
const presetReferenceError = computed(() =>
  listError.value
    ? '环境列表加载失败，无法校验预置动作引用，请先重新加载列表'
    : reference.error.value,
)
const presetReferenceComplete = computed(
  () => !listError.value && reference.complete.value,
)

onMounted(async () => {
  await Promise.all([loadList(), loadPreset()])
  if (!listError.value && environments.value.length) {
    await doSelect(environments.value[0].id)
  }
})

async function retryList(): Promise<void> {
  await loadList()
  if (
    !listError.value &&
    environments.value.length &&
    !selectedId.value &&
    !isNew.value
  ) {
    await doSelect(environments.value[0].id)
  }
}

function retryDetail(): void {
  if (selectedId.value) void doSelect(selectedId.value)
}

async function editPreset(): Promise<void> {
  beginEdit()
  if (!listError.value) await loadReference()
}

async function retryReference(): Promise<void> {
  if (listError.value) {
    await loadList()
    if (listError.value) return
  }
  await loadReference(true)
}

async function savePreset(): Promise<void> {
  await savePresetSteps(referenceOptions.value, presetReferenceComplete.value)
}

async function confirmLeave(): Promise<boolean> {
  if (!(await confirmEnvironmentLeave())) return false
  return confirmPresetLeave()
}

defineExpose({ confirmLeave })
</script>

<template>
  <div class="ft-environment-page">
    <ProjectPresetBar
      v-model="presetDraft"
      :count="presetSteps.length"
      :loading="presetLoading"
      :error="presetError"
      :expanded="presetExpanded"
      :saving="presetSaving"
      :issues="presetIssues"
      :reference-error="presetReferenceError"
      :reference-loading="referenceLoading"
      :reference-complete="presetReferenceComplete"
      :entry-names="referenceOptions.entryNames"
      :aliases="referenceOptions.aliases"
      @edit="editPreset"
      @cancel="cancelEdit"
      @save="savePreset"
      @retry="loadPreset"
      @retry-reference="retryReference"
    />

    <div class="ft-environment-page__body">
      <EnvironmentListPanel
        :list="environments"
        :loading="listLoading"
        :error="listError"
        :selected-id="selectedId"
        :can-copy="canCopy"
        @select="selectEnvironment"
        @create="startCreate"
        @copy="startCopy"
        @retry="retryList"
        @set-default="setDefault"
      />

      <div v-if="showFormEmpty" class="ft-environment-page__empty">
        <p>暂无环境，点击「＋ 新建」创建第一个环境</p>
        <el-button type="primary" size="small" @click="startCreate">新建环境</el-button>
      </div>
      <EnvironmentFormPanel
        v-else
        v-model="draft"
        v-model:steps="envSteps"
        :mode="formMode"
        :loading="detailLoading || listLoading"
        :error="detailError"
        :saving="environmentSaving"
        :testing="environmentTesting"
        :dirty="environmentDirty"
        :issues="formIssues"
        :highlight-group="highlightGroup"
        :project-steps="presetSteps"
        @save="saveEnvironment"
        @test="testEnvironmentConnection"
        @cancel="cancelCreate"
        @delete="remove"
        @change="markDirty"
        @retry="retryDetail"
        @clear-highlight="clearHighlight"
      />
    </div>
  </div>
</template>

<style scoped>
.ft-environment-page {
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.ft-environment-page__body {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  gap: 12px;
}
.ft-environment-page__empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  color: var(--el-text-color-secondary);
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px;
}
</style>
