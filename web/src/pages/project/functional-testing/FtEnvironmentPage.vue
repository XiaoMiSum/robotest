<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import EnvironmentOverview from '@/components/project/functional-testing/environment/EnvironmentOverview.vue'
import EnvironmentEditor from '@/components/project/functional-testing/environment/EnvironmentEditor.vue'
import ProjectPresetEditor from '@/components/project/functional-testing/environment/ProjectPresetEditor.vue'
import { useFtEnvironmentPage } from '@/composables/project/functional-testing/environment/useFtEnvironmentPage'
import { useFtPresetActions } from '@/composables/project/functional-testing/environment/useFtPresetActions'
import { usePresetReferenceOptions } from '@/composables/project/functional-testing/environment/usePresetReferenceOptions'
import { clonePresetSteps } from '@/composables/project/functional-testing/environment/ftPresetValidation'

const route = useRoute()
const router = useRouter()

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
  copySourceId,
  copySourceName,
  draft,
  envSteps,
  dirty: environmentDirty,
  saving: environmentSaving,
  testing: environmentTesting,
  formIssues,
  highlightGroup,
  isNew,
  markDirty,
  loadList,
  doSelect,
  startCreate,
  startCopy,
  resetSelection,
  save: saveEnvironment,
  testConnection: testEnvironmentConnection,
  setDefault,
  remove,
  confirmLeave: confirmEnvironmentLeave,
} = environment
const {
  committed: presetSteps,
  draft: presetDraft,
  updatedAt: presetUpdatedAt,
  error: presetError,
  loading: presetLoading,
  initialized: presetInitialized,
  saving: presetSaving,
  issues: presetIssues,
  dirty: presetDirty,
  load: loadPreset,
  beginEdit,
  cancelEdit,
  confirmLeave: confirmPresetLeave,
  save: savePresetSteps,
} = preset
const {
  loading: referenceLoading,
  error: referenceError,
  complete: referenceComplete,
  referenceOptions,
  load: loadReference,
} = reference

const wizardStep = ref(1)

/** 同一路由按 query 拆四种全页形态，不新增路由 */
const view = computed<'list' | 'detail' | 'wizard' | 'preset'>(() => {
  if (route.query.view === 'project-preset') return 'preset'
  const mode = route.query.mode
  if (mode === 'new' || mode === 'copy') return 'wizard'
  return typeof route.query.id === 'string' && route.query.id ? 'detail' : 'list'
})

const inheritCount = computed(
  () => environments.value.filter((item) => (item.presetMode ?? 'inherit') === 'inherit').length,
)
const presetReferenceError = computed(() =>
  listError.value
    ? '环境列表加载失败，无法校验预置动作引用，请先重新加载列表'
    : referenceError.value,
)
const presetReferenceComplete = computed(() => !listError.value && referenceComplete.value)

function queryText(value: unknown): string {
  return typeof value === 'string' ? value : ''
}

function signatureOf(query: Record<string, unknown>): string {
  return [
    queryText(query.tab),
    queryText(query.id),
    queryText(query.mode),
    queryText(query.sourceId),
    queryText(query.view),
  ].join('|')
}

let appliedSignature = ''

function replaceQuery(extra: Record<string, string>): void {
  const next = { tab: 'ft-environments', ...extra }
  // 标记来自页面自身的导航，避免 watcher 重复加载已准备好的状态
  appliedSignature = signatureOf(next)
  void router.replace({ query: next })
}

async function ensureReference(): Promise<void> {
  if (listError.value) return
  await loadReference()
}

async function openPresetDraft(): Promise<void> {
  if (!presetInitialized.value) beginEdit()
  await ensureReference()
}

/** 复制 inherit 环境时把项目默认步骤带入草稿，切到自定义即可直接改 */
function inheritPresetStepsForCopy(sourceId: string): void {
  const source = environments.value.find((item) => item.id === sourceId)
  if ((source?.presetMode ?? 'inherit') === 'inherit' && presetSteps.value.length) {
    envSteps.value = clonePresetSteps(presetSteps.value)
  }
}

async function applyQuery(): Promise<void> {
  appliedSignature = signatureOf(route.query)
  if (view.value === 'preset') {
    await openPresetDraft()
    return
  }
  if (view.value === 'wizard') {
    const sourceId = queryText(route.query.sourceId)
    if (route.query.mode === 'copy') {
      if (formMode.value === 'copy' && copySourceId.value === sourceId) return
      if (!sourceId) {
        replaceQuery({})
        return
      }
      if (await startCopy(sourceId, true)) {
        inheritPresetStepsForCopy(sourceId)
        wizardStep.value = 1
      } else replaceQuery({})
      return
    }
    if (formMode.value === 'create') return
    if (await startCreate(true)) wizardStep.value = 1
    return
  }
  if (view.value === 'detail') {
    const id = queryText(route.query.id)
    if (selectedId.value === id && formMode.value === 'edit' && !detailError.value) return
    await doSelect(id)
    return
  }
  resetSelection()
}

onMounted(async () => {
  await Promise.all([loadList(), loadPreset()])
  await applyQuery()
})

watch(
  () => signatureOf(route.query),
  (signature) => {
    if (signature === appliedSignature) return
    void applyQuery()
  },
  { flush: 'post' },
)

// ==================== 总览 ====================

function openEnvironment(id: string): void {
  replaceQuery({ id })
  if (selectedId.value !== id || formMode.value !== 'edit') void doSelect(id)
}

async function createEnvironment(): Promise<void> {
  if (!(await startCreate())) return
  wizardStep.value = 1
  replaceQuery({ mode: 'new' })
}

async function copyEnvironment(sourceId = ''): Promise<void> {
  const id = sourceId || selectedId.value
  if (!id) return
  if (!(await startCopy(id))) return
  inheritPresetStepsForCopy(id)
  wizardStep.value = 1
  replaceQuery({ mode: 'copy', sourceId: id })
}

async function deleteEnvironment(id = ''): Promise<void> {
  if (!(await remove(id))) return
  wizardStep.value = 1
  replaceQuery({})
}

async function retryList(): Promise<void> {
  await loadList()
  if (!listError.value) await ensureReference()
}

// ==================== 环境详情 / 向导 ====================

async function handleEditorBack(): Promise<void> {
  if (isNew.value) {
    await cancelWizard()
    return
  }
  if (!(await confirmEnvironmentLeave())) return
  resetSelection()
  replaceQuery({})
}

function retryDetail(): void {
  if (selectedId.value) void doSelect(selectedId.value)
}

function previousWizardStep(): void {
  if (wizardStep.value > 1) wizardStep.value -= 1
}

async function saveEnvironmentForm(): Promise<void> {
  if (!(await saveEnvironment())) return
  wizardStep.value = 1
  if (selectedId.value) replaceQuery({ id: selectedId.value })
}

async function nextWizardStep(): Promise<void> {
  if (wizardStep.value === 1) {
    if (!draft.value.name.trim()) {
      formIssues.value = [{ group: 'basic', msg: '环境名称必填' }]
      highlightGroup.value = 'basic'
      ElMessage.error('环境名称必填')
      return
    }
    formIssues.value = []
    highlightGroup.value = ''
    wizardStep.value = 2
    return
  }
  if (wizardStep.value === 2) {
    wizardStep.value = 3
    return
  }
  await saveEnvironmentForm()
}

async function cancelWizard(): Promise<void> {
  if (!(await confirmEnvironmentLeave())) return
  resetSelection()
  wizardStep.value = 1
  replaceQuery({})
}

// ==================== 项目默认流程 ====================

async function editProjectPreset(): Promise<void> {
  beginEdit()
  await ensureReference()
  replaceQuery({ view: 'project-preset' })
}

async function retryPreset(): Promise<void> {
  await loadPreset()
  if (!presetError.value) beginEdit()
  await ensureReference()
}

async function saveProjectPreset(): Promise<void> {
  if (!(await savePresetSteps(referenceOptions.value, presetReferenceComplete.value))) return
  cancelEdit()
  replaceQuery({})
}

async function backFromPreset(): Promise<void> {
  if (!(await confirmPresetLeave())) return
  cancelEdit()
  replaceQuery({})
}

async function retryPresetReference(): Promise<void> {
  if (listError.value) {
    await loadList()
    if (listError.value) return
  }
  await loadReference(true)
}

async function confirmLeave(): Promise<boolean> {
  if (!(await confirmEnvironmentLeave())) return false
  return confirmPresetLeave()
}

defineExpose({ confirmLeave })
</script>

<template>
  <div class="ft-environment-page">
    <div class="ft-environment-page__body">
      <EnvironmentOverview
        v-if="view === 'list'"
        class="ft-environment-page__view"
        :list="environments"
        :loading="listLoading"
        :error="listError"
        :preset-steps="presetSteps"
        :preset-loading="presetLoading"
        :preset-error="presetError"
        :preset-updated-at="presetUpdatedAt"
        :inherit-count="inheritCount"
        @create="createEnvironment"
        @edit="openEnvironment"
        @copy="copyEnvironment"
        @test="testEnvironmentConnection"
        @set-default="setDefault"
        @delete="deleteEnvironment"
        @retry-list="retryList"
        @edit-preset="editProjectPreset"
        @retry-preset="loadPreset"
      />

      <EnvironmentEditor
        v-else-if="view === 'detail' || view === 'wizard'"
        v-model="draft"
        v-model:steps="envSteps"
        class="ft-environment-page__view"
        :mode="formMode"
        :wizard-step="wizardStep"
        :loading="detailLoading || listLoading"
        :error="detailError"
        :saving="environmentSaving"
        :testing="environmentTesting"
        :dirty="environmentDirty"
        :issues="formIssues"
        :highlight-group="highlightGroup"
        :project-steps="presetSteps"
        :copy-source-name="copySourceName"
        @back="handleEditorBack"
        @save="saveEnvironmentForm"
        @test="testEnvironmentConnection"
        @delete="deleteEnvironment()"
        @copy="copyEnvironment()"
        @cancel="cancelWizard"
        @change="markDirty"
        @retry="retryDetail"
        @next="nextWizardStep"
        @prev="previousWizardStep"
      />

      <ProjectPresetEditor
        v-else
        v-model="presetDraft"
        class="ft-environment-page__view"
        :loading="presetLoading"
        :error="presetError"
        :saving="presetSaving"
        :dirty="presetDirty"
        :issues="presetIssues"
        :entry-names="referenceOptions.entryNames"
        :aliases="referenceOptions.aliases"
        :usage-count="inheritCount"
        :reference-loading="referenceLoading"
        :reference-error="presetReferenceError"
        @back="backFromPreset"
        @save="saveProjectPreset"
        @retry="retryPreset"
        @retry-reference="retryPresetReference"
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
  overflow: hidden;
}
.ft-environment-page__body {
  display: flex;
  flex: 1;
  min-height: 0;
  flex-direction: column;
}
.ft-environment-page__view {
  flex: 1;
  min-height: 0;
}
</style>
