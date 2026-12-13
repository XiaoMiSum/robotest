<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type {
  FtEnvironmentDraft,
  FtEnvironmentFormMode,
  FtPresetActionDTO,
  FtPresetMode,
} from '@/types'
import type { FtFormGroup, FtFormIssue } from '@/composables/project/functional-testing/environment/ftEnvironmentPayload'
import {
  OVERRIDE_EMPTY_MESSAGE,
  clonePresetSteps,
  missingPresetReferences,
  stepSummary,
  validatePresetSteps,
  type FtStepIssue,
} from '@/composables/project/functional-testing/environment/ftPresetValidation'
import PresetStepEditor from './PresetStepEditor.vue'

const props = defineProps<{
  mode: FtEnvironmentFormMode
  wizardStep: number
  loading: boolean
  error: string
  saving: boolean
  testing: boolean
  dirty: boolean
  issues: FtFormIssue[]
  highlightGroup: FtFormGroup | ''
  projectSteps: FtPresetActionDTO[]
  copySourceName: string
}>()

const emit = defineEmits<{
  back: []
  save: []
  test: []
  delete: []
  cancel: []
  change: []
  retry: []
  next: []
  prev: []
  copy: []
}>()

const model = defineModel<FtEnvironmentDraft>({ required: true })
const steps = defineModel<FtPresetActionDTO[]>('steps', { required: true })

const presetValidated = ref(false)
const copiedHint = ref('')
const timeoutSeconds = computed({
  get: () => model.value.execParams.actionTimeoutMs / 1000,
  set: (value: number) => {
    model.value.execParams.actionTimeoutMs = Math.round((value || 0) * 1000)
  },
})

const isWizard = computed(() => props.mode !== 'edit')
const title = computed(() => {
  if (props.mode === 'copy') return `复制环境 · ${props.copySourceName}`
  if (props.mode === 'create') return '新建环境'
  return model.value.name || '环境详情'
})
const subtitle = computed(() => {
  if (props.mode === 'copy') {
    return '已带入源环境配置；名称已清空、默认标记关闭、密码全部留空。'
  }
  if (props.mode === 'create') return '按向导完成配置；保存后可在环境详情里继续调整。'
  return '修改后统一保存；离开前会检查未保存内容。'
})

const entryNames = computed(() =>
  model.value.entryUrls.map((entry) => entry.name.trim()).filter(Boolean),
)
const aliasNames = computed(() =>
  model.value.accounts.map((account) => account.alias.trim()).filter(Boolean),
)

const missingInherit = computed(() =>
  missingPresetReferences(props.projectSteps, entryNames.value, aliasNames.value),
)

const inheritPreview = computed(() => {
  if (!props.projectSteps.length) return '项目默认尚未配置，AI 将自主完成前置。'
  return `${props.projectSteps.length} 步 · ${stepSummary(props.projectSteps[0])} 等`
})

const flowModeCards: Array<{ mode: FtPresetMode; title: string; desc: string; preview: string }> = [
  {
    mode: 'inherit',
    title: '使用项目默认流程',
    desc: '跟随项目统一配置。项目默认更新后，这个环境自动生效。',
    preview: '',
  },
  {
    mode: 'override',
    title: '使用本环境自己的流程',
    desc: '只影响当前环境。适合登录入口或步骤与其他环境不同的情况。',
    preview: '可从项目默认复制一份再修改。',
  },
  {
    mode: 'disabled',
    title: '不使用初始化流程',
    desc: '执行时不做预置动作，由 AI 根据环境信息自主完成登录等前置。',
    preview: '适合无需固定登录流程的环境。',
  },
]

const presetIssues = computed<FtStepIssue[]>(() => {
  if (!presetValidated.value) {
    return props.issues
      .filter((issue) => issue.group === 'preset')
      .map((issue) => ({ index: issue.stepIndex ?? -1, msg: issue.msg }))
  }
  const found = validatePresetSteps(steps.value, {
    entryNames: entryNames.value,
    aliases: aliasNames.value,
  })
  if (model.value.presetMode === 'override' && !steps.value.length) {
    found.unshift({ index: -1, msg: OVERRIDE_EMPTY_MESSAGE })
  }
  return found
})

const flowSummary = computed(() => {
  if (!presetValidated.value) return ''
  const count = presetIssues.value.filter((issue) => issue.index >= 0).length
  return count ? `有 ${count} 个步骤需要修正，请检查标红步骤。` : ''
})

const flowHint = computed(() => {
  if (copiedHint.value) return copiedHint.value
  if (model.value.presetMode === 'override') return '从项目默认复制后可按需修改。'
  return ''
})

const statusText = computed(() => {
  if (isWizard.value) return '新建中'
  return props.dirty ? '有未保存修改' : '已保存'
})
const flowText = computed(() => {
  if (model.value.presetMode === 'inherit') return '项目默认'
  if (model.value.presetMode === 'override') return '自定义流程'
  return '不使用'
})
const connectionText = computed(() => {
  if (isWizard.value || !model.value.entryUrls.length) {
    return model.value.entryUrls.length ? '保存后可测试' : '请先配置入口'
  }
  return props.dirty ? '保存后可测试' : '可测试'
})
const testHint = computed(() => {
  if (isWizard.value || !model.value.entryUrls.length || props.dirty) {
    return model.value.entryUrls.length ? '保存后可测试连接' : '请先添加入口 URL'
  }
  return ''
})

const summaryItems = computed(() => {
  const mode = model.value.presetMode
  const modeText =
    mode === 'inherit' ? '使用项目默认流程' : mode === 'override' ? '使用本环境自定义流程' : '不使用初始化流程'
  const stepCount = mode === 'inherit' ? props.projectSteps.length : mode === 'override' ? steps.value.length : 0
  return [
    { label: '环境名称', value: model.value.name || '未填写' },
    { label: '默认环境', value: model.value.isDefault ? '是' : '否' },
    {
      label: '入口',
      value: model.value.entryUrls.length
        ? model.value.entryUrls.map((entry) => entry.name || '未命名').join('、')
        : '未配置',
    },
    {
      label: '账号',
      value: model.value.accounts.length
        ? model.value.accounts.map((account) => account.alias || account.username || '未命名').join('、')
        : '未配置',
    },
    { label: '初始化流程', value: modeText + (stepCount ? ` · ${stepCount} 步` : '') },
    {
      label: '执行参数',
      value:
        `${model.value.execParams.viewport.width}×${model.value.execParams.viewport.height}` +
        ` · 超时 ${Math.round(model.value.execParams.actionTimeoutMs / 1000)} 秒` +
        (model.value.execParams.readOnly ? ' · 只读' : ''),
    },
  ]
})

watch(
  () => props.issues,
  (issues) => {
    if (issues.some((issue) => issue.group === 'preset')) presetValidated.value = true
  },
  { deep: true },
)

// 只读环境不允许脚本执行，详情回显若为 true 也必须强制关闭
watch(
  () => model.value.execParams.readOnly,
  (readOnly) => {
    if (readOnly) model.value.execParams.allowEvaluate = false
  },
  { immediate: true },
)

function sectionVisible(section: 'basic' | 'access' | 'flow' | 'params'): boolean {
  if (!isWizard.value) return true
  if (props.wizardStep === 1) return section === 'basic'
  if (props.wizardStep === 2) return section === 'access'
  return section === 'flow' || section === 'params'
}

function touch(): void {
  emit('change')
}

function errorOf(group: FtFormGroup): string {
  return props.issues.find((issue) => issue.group === group)?.msg ?? ''
}

function addEntry(): void {
  model.value.entryUrls.push({ name: '', url: '' })
  touch()
}

function removeEntry(index: number): void {
  model.value.entryUrls.splice(index, 1)
  touch()
}

function addAccount(): void {
  model.value.accounts.push({
    username: '',
    alias: '',
    role: '',
    note: '',
    passwordSet: false,
    password: '',
  })
  touch()
}

function removeAccount(index: number): void {
  model.value.accounts.splice(index, 1)
  touch()
}

function selectMode(mode: FtPresetMode): void {
  if (model.value.presetMode === mode) return
  model.value.presetMode = mode
  if (mode === 'override' && !steps.value.length && props.projectSteps.length) {
    steps.value = clonePresetSteps(props.projectSteps)
    copiedHint.value = `已从项目默认复制 ${props.projectSteps.length} 步，可修改或清空。`
  }
  touch()
}

async function copyFromProject(): Promise<void> {
  if (!props.projectSteps.length) {
    ElMessage.warning('项目默认流程为空')
    return
  }
  try {
    await ElMessageBox.confirm('从项目默认复制会覆盖当前环境流程，确认继续？', '复制项目默认流程', {
      type: 'warning',
      confirmButtonText: '复制',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  steps.value = clonePresetSteps(props.projectSteps)
  copiedHint.value = `已从项目默认复制 ${props.projectSteps.length} 步，可修改或清空。`
  touch()
}

async function clearFlow(): Promise<void> {
  if (!steps.value.length) return
  try {
    await ElMessageBox.confirm('清空后当前环境的步骤将移除，需要时可重新添加。确认清空？', '清空步骤', {
      type: 'warning',
      confirmButtonText: '清空',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  steps.value = []
  copiedHint.value = ''
  touch()
}
</script>

<template>
  <div class="env-editor">
    <div class="env-editor__head">
      <div class="env-editor__head-left">
        <el-button link type="primary" size="small" @click="emit('back')">← 返回列表</el-button>
        <div>
          <h1 class="env-editor__title">
            <span>{{ title }}</span>
            <el-tag v-if="dirty" type="warning" size="small" effect="plain">未保存</el-tag>
          </h1>
          <p class="env-editor__subtitle">{{ subtitle }}</p>
        </div>
      </div>
      <div class="env-editor__head-actions">
        <template v-if="!isWizard">
          <el-tooltip :content="testHint" :disabled="!testHint" placement="top">
            <span>
              <el-button
                size="small"
                :loading="testing"
                :disabled="Boolean(testHint) || saving || loading"
                @click="emit('test')"
              >
                测试连接
              </el-button>
            </span>
          </el-tooltip>
          <el-button size="small" type="danger" plain :disabled="saving || loading" @click="emit('delete')">
            删除
          </el-button>
          <el-button type="primary" size="small" :loading="saving" :disabled="loading" @click="emit('save')">
            保存环境
          </el-button>
        </template>
      </div>
    </div>

    <div v-if="isWizard" class="wizard-bar">
      <span class="wizard-step" :class="{ 'is-active': wizardStep === 1, 'is-done': wizardStep > 1 }">
        1. 基本信息
      </span>
      <span class="wizard-step" :class="{ 'is-active': wizardStep === 2, 'is-done': wizardStep > 2 }">
        2. 入口与账号
      </span>
      <span class="wizard-step" :class="{ 'is-active': wizardStep === 3 }">3. 初始化流程与执行参数</span>
    </div>

    <div v-if="error" class="env-editor__error" role="alert">
      <span>{{ error }}</span>
      <el-button link type="primary" size="small" @click="emit('retry')">重试</el-button>
    </div>

    <div v-if="loading" class="env-editor__loading">
      <el-skeleton :rows="8" animated />
    </div>

    <div v-else class="env-editor__layout">
      <div class="env-editor__main">
        <section v-if="sectionVisible('basic')" class="panel" :class="{ 'is-error': highlightGroup === 'basic' }">
          <div class="panel__head">
            <div>
              <h2 class="panel__title">基本信息</h2>
              <p class="panel__desc">给环境一个清晰的名字，方便执行时选择。</p>
            </div>
          </div>
          <div class="form-grid">
            <label>环境名称 <span class="required">*</span></label>
            <div>
              <el-input
                v-model="model.name"
                maxlength="100"
                placeholder="如 staging / 预发环境"
                @input="touch"
              />
              <p v-if="errorOf('basic')" class="field-error">{{ errorOf('basic') }}</p>
            </div>
            <label>描述</label>
            <el-input
              v-model="model.description"
              type="textarea"
              :rows="2"
              maxlength="500"
              placeholder="可选，说明环境用途、数据版本或注意事项"
              @input="touch"
            />
            <label>默认环境</label>
            <div>
              <el-switch v-model="model.isDefault" @change="touch" />
              <p v-if="model.isDefault" class="field-hint warn">保存后会取消其他环境的默认标记。</p>
            </div>
          </div>
        </section>

        <section v-if="sectionVisible('access')" class="panel">
          <div class="panel__head">
            <div>
              <h2 class="panel__title">入口与账号</h2>
              <p class="panel__desc">
                入口用于打开系统；账号用于初始化流程或 AI 自主登录。密码只在保存时提交，不会回显明文。
              </p>
            </div>
          </div>

          <div class="sub-panel" :class="{ 'is-error': highlightGroup === 'entries' }">
            <div class="sub-panel__head">
              <div>
                <h3 class="sub-panel__title">入口 URL</h3>
                <p class="panel__desc">名称会被初始化流程引用，例如“打开 Web端”。</p>
              </div>
              <el-button size="small" @click="addEntry">＋ 添加入口</el-button>
            </div>
            <p v-if="errorOf('entries')" class="field-error">{{ errorOf('entries') }}</p>
            <div v-if="model.entryUrls.length" class="entry-list">
              <div v-for="(entry, index) in model.entryUrls" :key="index" class="entry-row">
                <el-input v-model="entry.name" placeholder="名称，如 Web端" @input="touch" />
                <el-input v-model="entry.url" placeholder="https://..." @input="touch" />
                <el-button link type="danger" size="small" @click="removeEntry(index)">删除</el-button>
              </div>
            </div>
            <p v-else class="empty-hint">暂无入口，点击「＋ 添加入口」开始配置。</p>
          </div>

          <div class="sub-panel" :class="{ 'is-error': highlightGroup === 'accounts' }">
            <div class="sub-panel__head">
              <div>
                <h3 class="sub-panel__title">测试账号</h3>
                <p class="panel__desc">建议使用只读账号或隔离副本，避免 AI 执行污染真实业务数据。</p>
              </div>
              <el-button size="small" @click="addAccount">＋ 添加账号</el-button>
            </div>
            <p v-if="errorOf('accounts')" class="field-error">{{ errorOf('accounts') }}</p>
            <div v-if="model.accounts.length" class="account-list">
              <div v-for="(account, index) in model.accounts" :key="index" class="account-card">
                <div class="account-card__head">
                  <span class="account-card__title">
                    账号 {{ index + 1 }}{{ account.alias ? ` · ${account.alias}` : '' }}
                  </span>
                  <el-button link type="danger" size="small" @click="removeAccount(index)">删除</el-button>
                </div>
                <div class="account-card__grid">
                  <div>
                    <span class="mini-label">用户名</span>
                    <el-input v-model="account.username" @input="touch" />
                  </div>
                  <div>
                    <span class="mini-label">别名（供流程引用）</span>
                    <el-input v-model="account.alias" @input="touch" />
                  </div>
                  <div>
                    <span class="mini-label">角色</span>
                    <el-input v-model="account.role" @input="touch" />
                  </div>
                  <div>
                    <span class="mini-label">备注</span>
                    <el-input v-model="account.note" @input="touch" />
                  </div>
                  <div>
                    <span class="mini-label">密码</span>
                    <el-input
                      v-model="account.password"
                      type="password"
                      :placeholder="account.passwordSet ? '已设置，留空不修改' : '新账号必填'"
                      @input="touch"
                    />
                    <p class="field-hint">
                      {{ account.passwordSet ? '●●●●● 已设置，留空表示不修改' : '仅保存时提交一次，不会回显' }}
                    </p>
                  </div>
                </div>
              </div>
            </div>
            <p v-else class="empty-hint">暂无账号，点击「＋ 添加账号」开始配置。</p>
          </div>
        </section>

        <section
          v-if="sectionVisible('flow')"
          class="panel"
          :class="{ 'is-error': highlightGroup === 'preset' }"
        >
          <div class="panel__head">
            <div>
              <h2 class="panel__title">初始化流程</h2>
              <p class="panel__desc">执行前先把浏览器准备好。大多数环境直接复用项目默认即可。</p>
            </div>
          </div>

          <div class="mode-cards">
            <button
              v-for="card in flowModeCards"
              :key="card.mode"
              type="button"
              class="mode-card"
              :class="{ 'is-active': model.presetMode === card.mode }"
              @click="selectMode(card.mode)"
            >
              <span class="mode-card__radio">{{ model.presetMode === card.mode ? '●' : '○' }}</span>
              <span class="mode-card__title">{{ card.title }}</span>
              <span class="mode-card__desc">{{ card.desc }}</span>
              <span v-if="card.mode === 'inherit'" class="mode-card__preview">{{ inheritPreview }}</span>
              <span v-else class="mode-card__preview">{{ card.preview }}</span>
              <span v-if="card.mode === 'inherit' && missingInherit.length" class="mode-card__warn">
                本环境缺少：{{ missingInherit.join('、') }}，执行前会失败。
              </span>
            </button>
          </div>

          <div v-if="model.presetMode === 'override'" class="flow-editor">
            <div class="flow-editor__head">
              <div>
                <div class="flow-editor__title">本环境流程步骤</div>
                <p class="panel__desc">{{ flowHint }}</p>
              </div>
              <div class="flow-editor__actions">
                <el-button size="small" @click="copyFromProject">从项目默认复制</el-button>
                <el-button size="small" :disabled="!steps.length" @click="clearFlow">清空</el-button>
              </div>
            </div>
            <PresetStepEditor
              v-model="steps"
              :entry-names="entryNames"
              :aliases="aliasNames"
              :issues="presetIssues"
              empty-text="还没有步骤，可从项目默认复制或手动添加。"
              @change="touch"
            />
            <p v-if="flowSummary" class="field-error">{{ flowSummary }}</p>
          </div>
        </section>

        <section v-if="sectionVisible('params')" class="panel">
          <div class="panel__head">
            <div>
              <h2 class="panel__title">执行参数</h2>
              <p class="panel__desc">控制 AI 执行时的浏览器视口、超时和安全边界。</p>
            </div>
          </div>
          <div class="form-grid">
            <label>浏览器视口</label>
            <div class="inline-row">
              <el-input-number
                v-model="model.execParams.viewport.width"
                :min="1"
                :controls="false"
                aria-label="视口宽度"
                @change="touch"
              />
              <span class="muted">×</span>
              <el-input-number
                v-model="model.execParams.viewport.height"
                :min="1"
                :controls="false"
                aria-label="视口高度"
                @change="touch"
              />
              <span class="muted">像素</span>
            </div>
            <label>动作超时</label>
            <div class="inline-row">
              <el-input-number
                v-model="timeoutSeconds"
                :min="1"
                :max="60"
                :controls="false"
                @change="touch"
              />
              <span class="muted">秒（保存为毫秒）</span>
            </div>
            <label>允许执行 JS</label>
            <div>
              <el-switch
                v-model="model.execParams.allowEvaluate"
                :disabled="model.execParams.readOnly"
                @change="touch"
              />
              <p class="field-hint">
                {{
                  model.execParams.readOnly
                    ? '只读环境会强制关闭 JS 执行。'
                    : '默认关闭。开启后仅用于元素级动作无法完成的场景，执行源码会逐字留痕。'
                }}
              </p>
            </div>
            <label>只读环境</label>
            <div>
              <el-switch v-model="model.execParams.readOnly" @change="touch" />
              <p class="field-hint">只读环境会强制关闭 JS 执行，适合生产观察或隔离副本。</p>
            </div>
            <label>已知数据状态</label>
            <el-input
              v-model="model.dataState"
              type="textarea"
              :rows="2"
              maxlength="500"
              placeholder="例如：订单表已清空，仅保留演示账号"
              @input="touch"
            />
            <label>操作提示</label>
            <el-input
              v-model="model.tips"
              type="textarea"
              :rows="2"
              maxlength="500"
              placeholder="例如：新建按钮在列表右上角；验证码固定 0000"
              @input="touch"
            />
          </div>
        </section>

        <section v-if="isWizard && wizardStep === 3" class="panel">
          <div class="panel__head">
            <div>
              <h2 class="panel__title">确认配置</h2>
              <p class="panel__desc">保存后可在环境详情里继续调整。密码不会显示在摘要中。</p>
            </div>
          </div>
          <div class="summary-grid">
            <div v-for="item in summaryItems" :key="item.label" class="summary-item">
              <div class="summary-item__label">{{ item.label }}</div>
              <div class="summary-item__value">{{ item.value }}</div>
            </div>
          </div>
        </section>

        <div v-if="isWizard" class="wizard-foot">
          <el-button @click="emit('cancel')">取消</el-button>
          <div class="wizard-foot__right">
            <el-button v-if="wizardStep > 1" @click="emit('prev')">上一步</el-button>
            <el-button type="primary" :loading="saving" @click="emit('next')">
              {{ wizardStep === 3 ? '保存并创建' : '下一步' }}
            </el-button>
          </div>
        </div>
      </div>

      <aside class="side-card">
        <h3 class="side-card__title">配置概览</h3>
        <div class="side-card__item"><span>环境状态</span><span>{{ statusText }}</span></div>
        <div class="side-card__item"><span>入口</span><span>{{ model.entryUrls.length }}</span></div>
        <div class="side-card__item"><span>账号</span><span>{{ model.accounts.length }}</span></div>
        <div class="side-card__item"><span>初始化流程</span><span>{{ flowText }}</span></div>
        <div class="side-card__item"><span>测试连接</span><span>{{ connectionText }}</span></div>
        <div v-if="!isWizard" class="side-card__actions">
          <el-button size="small" :disabled="loading || saving" @click="emit('copy')">
            复制为新环境
          </el-button>
          <el-tooltip :content="testHint" :disabled="!testHint" placement="top">
            <span>
              <el-button
                size="small"
                :loading="testing"
                :disabled="Boolean(testHint) || saving || loading"
                @click="emit('test')"
              >
                测试连接
              </el-button>
            </span>
          </el-tooltip>
        </div>
        <p class="field-hint side-card__note">
          删除不会影响执行中的批次；已被计划引用的环境删除后，计划页显示“已删除环境”。
        </p>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.env-editor {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-height: 0;
  overflow: auto;
}
.env-editor__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}
.env-editor__head-left {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}
.env-editor__title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  font-size: 22px;
  color: var(--el-text-color-primary);
  overflow-wrap: anywhere;
}
.env-editor__subtitle {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.env-editor__head-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.env-editor__layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 280px;
  gap: 16px;
  align-items: start;
}
.env-editor__main {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}
.env-editor__loading {
  padding: 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
}
.env-editor__error {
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
.wizard-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.wizard-step {
  padding: 6px 12px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  border: 1px solid var(--el-border-color);
  border-radius: 999px;
  background: var(--el-bg-color);
}
.wizard-step.is-active {
  color: var(--el-color-primary);
  border-color: var(--el-color-primary-light-5);
  background: var(--el-color-primary-light-9);
  font-weight: 600;
}
.wizard-step.is-done {
  color: var(--el-color-success);
  border-color: var(--el-color-success-light-5);
  background: var(--el-color-success-light-9);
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
.panel.is-error {
  border-color: var(--el-color-danger);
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
.form-grid {
  display: grid;
  grid-template-columns: 140px minmax(0, 1fr);
  gap: 12px 16px;
  align-items: start;
}
.form-grid > label {
  padding-top: 8px;
  font-size: 13px;
  color: var(--el-text-color-regular);
}
.sub-panel {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
}
.sub-panel.is-error {
  border-color: var(--el-color-danger);
}
.sub-panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.sub-panel__title {
  margin: 0;
  font-size: 14px;
  color: var(--el-text-color-primary);
}
.entry-list,
.account-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.entry-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.6fr) 52px;
  gap: 8px;
  align-items: center;
}
.account-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
}
.account-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.account-card__title {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.account-card__grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr)) minmax(0, 1.4fr);
  gap: 8px;
}
.mini-label {
  display: block;
  margin-bottom: 4px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.mode-cards {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.mode-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  padding: 12px;
  text-align: left;
  cursor: pointer;
  border: 1px solid var(--el-border-color);
  border-radius: 8px;
  background: var(--el-bg-color);
  transition: border-color 0.15s, background 0.15s;
}
.mode-card.is-active {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.mode-card__radio {
  color: var(--el-color-primary);
  font-size: 12px;
}
.mode-card__title {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.mode-card__desc,
.mode-card__preview {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.5;
}
.mode-card__warn {
  font-size: 12px;
  color: var(--el-color-danger);
  line-height: 1.5;
}
.flow-editor {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
}
.flow-editor__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.flow-editor__title {
  font-size: 14px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.flow-editor__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.inline-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.muted {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.required {
  color: var(--el-color-danger);
}
.field-error {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--el-color-danger);
}
.field-hint {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.field-hint.warn {
  color: var(--el-color-warning-dark-2);
}
.empty-hint {
  margin: 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.summary-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 10px;
}
.summary-item {
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
}
.summary-item__label {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.summary-item__value {
  margin-top: 4px;
  font-size: 13px;
  color: var(--el-text-color-primary);
  overflow-wrap: anywhere;
}
.wizard-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--el-border-color-lighter);
}
.wizard-foot__right {
  display: flex;
  gap: 8px;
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
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.side-card__item > span:last-child {
  color: var(--el-text-color-primary);
  text-align: right;
}
.side-card__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 4px;
}
.side-card__note {
  margin-top: 8px;
}
@media (max-width: 1100px) {
  .env-editor__layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 760px) {
  .form-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .form-grid > label {
    padding-top: 0;
  }
  .account-card__grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .mode-cards {
    grid-template-columns: minmax(0, 1fr);
  }
  .entry-row {
    grid-template-columns: minmax(0, 1fr);
  }
  .env-editor__head {
    flex-direction: column;
  }
}
</style>
