<script setup lang="ts">
import { computed, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { FtEnvironmentDraft, FtEnvironmentFormMode, FtPresetActionDTO } from '@/types'
import type { FtFormGroup } from '@/composables/project/functional-testing/environment/ftEnvironmentPayload'
import {
  isAliasReferenced,
  isEntryReferenced,
} from '@/composables/project/functional-testing/environment/ftPresetValidation'
import type { FtFormIssue } from '@/composables/project/functional-testing/environment/ftEnvironmentPayload'
import type { FtStepIssue } from '@/composables/project/functional-testing/environment/ftPresetValidation'
import PresetActionEditor from './PresetActionEditor.vue'

const props = defineProps<{
  mode: FtEnvironmentFormMode
  loading: boolean
  error: string
  saving: boolean
  testing: boolean
  dirty: boolean
  issues: FtFormIssue[]
  highlightGroup: FtFormGroup | ''
  projectSteps: FtPresetActionDTO[]
}>()

const emit = defineEmits<{
  save: []
  test: []
  cancel: []
  delete: []
  change: []
  retry: []
  'clear-highlight': []
}>()

const model = defineModel<FtEnvironmentDraft>({ required: true })
const steps = defineModel<FtPresetActionDTO[]>('steps', { required: true })

const title = computed(() => {
  if (props.mode === 'create') return '新建环境'
  if (props.mode === 'copy') return '新建（复制填充）'
  return model.value.name || '环境详情'
})

const testHint = computed(() => {
  if (props.mode !== 'edit') return '保存后可测试连接'
  if (!model.value.entryUrls.length) return '请先添加入口 URL'
  return ''
})

const timeoutSeconds = computed({
  get: () => model.value.execParams.actionTimeoutMs / 1000,
  set: (value: number) => {
    model.value.execParams.actionTimeoutMs = Math.round((value || 0) * 1000)
  },
})

const presetIssues = computed<FtStepIssue[]>(() =>
  props.issues
    .filter((issue) => issue.group === 'preset')
    .map((issue) => ({ index: issue.stepIndex ?? -1, msg: issue.msg })),
)

const presetDescriptions: Record<string, string> = {
  inherit: '继承项目默认；项目级为空时由 AI 自主完成前置。',
  override: '使用本环境步骤，编辑器展开；随环境保存提交。',
  disabled: '本环境不使用任何预置动作（与覆盖为空不同），登录等前置由 AI 自主完成。',
}

// 只读环境不允许脚本执行，详情回显若为 true 也必须强制关闭
watch(
  () => model.value.execParams.readOnly,
  (readOnly) => {
    if (readOnly) model.value.execParams.allowEvaluate = false
  },
  { immediate: true },
)

watch(
  () => props.highlightGroup,
  (group) => {
    if (!group) return
    window.setTimeout(() => emit('clear-highlight'), 1600)
  },
)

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
  const entry = model.value.entryUrls[index]
  if (
    entry &&
    (isEntryReferenced(steps.value, entry.name) || isEntryReferenced(props.projectSteps, entry.name))
  ) {
    ElMessage.error('该条目被预置动作引用，请先修改（1000011041）')
    return
  }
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
  const account = model.value.accounts[index]
  if (
    account &&
    (isAliasReferenced(steps.value, account.alias) ||
      isAliasReferenced(props.projectSteps, account.alias))
  ) {
    ElMessage.error('该条目被预置动作引用，请先修改（1000011041）')
    return
  }
  model.value.accounts.splice(index, 1)
  touch()
}
</script>

<template>
  <section class="form-panel">
    <div class="form-panel__head">
      <strong>{{ title }}</strong>
      <el-tag v-if="dirty" type="warning" size="small" effect="plain">未保存</el-tag>
      <div class="form-panel__actions">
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
        <el-button
          size="small"
          :disabled="saving || loading || mode !== 'edit'"
          @click="emit('delete')"
        >
          删除
        </el-button>
        <el-button v-if="mode !== 'edit'" size="small" @click="emit('cancel')">取消</el-button>
        <el-button type="primary" size="small" :loading="saving" :disabled="loading" @click="emit('save')">
          保存
        </el-button>
      </div>
    </div>

    <div v-if="mode === 'copy'" class="form-panel__tip">
      已按源环境填充新建表单：名称清空、默认标记关闭、id 不带入；<b>密码不可复制，请逐个重填</b>。
    </div>
    <div v-if="error" class="form-panel__error" role="alert">
      <span>{{ error }}</span>
      <el-button link type="primary" size="small" @click="emit('retry')">重试</el-button>
    </div>

    <div v-loading="loading" class="form-panel__body">
      <div
        class="form-group"
        :class="{ 'is-error': highlightGroup === 'basic' }"
      >
        <h3>基本信息 <small>名称必填，≤100 字</small></h3>
        <p v-if="errorOf('basic')" class="form-group__err">{{ errorOf('basic') }}</p>
        <div class="form-group__fields">
          <label>环境名称</label>
          <el-input v-model="model.name" maxlength="100" placeholder="如：staging" @input="touch" />
          <label>默认标记</label>
          <span class="form-group__inline">
            <el-switch v-model="model.isDefault" @change="touch" />
            <span v-if="model.isDefault" class="form-group__hint">将取消其他环境的默认标记</span>
          </span>
          <label>描述</label>
          <el-input v-model="model.description" type="textarea" :rows="2" maxlength="500" @input="touch" />
        </div>
      </div>

      <div class="form-group" :class="{ 'is-error': highlightGroup === 'entries' }">
        <h3>入口 URL <small>名称供预置动作引用</small></h3>
        <p v-if="errorOf('entries')" class="form-group__err">{{ errorOf('entries') }}</p>
        <div class="form-group__table">
          <div class="form-group__table-head">
            <span>名称</span><span>URL</span><span />
          </div>
          <div v-for="(entry, index) in model.entryUrls" :key="index" class="form-group__table-row">
            <el-input v-model="entry.name" placeholder="如：Web端" @input="touch" />
            <el-input v-model="entry.url" placeholder="https://..." @input="touch" />
            <el-button link type="danger" size="small" @click="removeEntry(index)">删除</el-button>
          </div>
          <p v-if="!model.entryUrls.length" class="form-group__hint">暂无入口，点击「＋ 添加入口」新增</p>
          <el-button link type="primary" size="small" @click="addEntry">＋ 添加入口</el-button>
        </div>
        <p class="form-group__note">
          入口 URL 须为 http(s)；被预置动作引用的条目不能删除 / 重命名（1000011041）。
        </p>
      </div>

      <div class="form-group" :class="{ 'is-error': highlightGroup === 'accounts' }">
        <h3>账号 <small>别名供预置动作引用；密码仅入站一次</small></h3>
        <p v-if="errorOf('accounts')" class="form-group__err">{{ errorOf('accounts') }}</p>
        <div class="form-group__table form-group__table--accounts">
          <div class="form-group__table-head">
            <span>用户名</span><span>别名</span><span>角色</span><span>备注</span><span>密码</span><span />
          </div>
          <div v-for="(account, index) in model.accounts" :key="index" class="form-group__table-row">
            <el-input v-model="account.username" @input="touch" />
            <el-input v-model="account.alias" @input="touch" />
            <el-input v-model="account.role" @input="touch" />
            <el-input v-model="account.note" @input="touch" />
            <div class="form-group__password">
              <span v-if="account.passwordSet" class="form-group__hint">●●●●● 已设置</span>
              <el-input
                v-model="account.password"
                type="password"
                :placeholder="account.passwordSet ? '留空不修改' : '必填'"
                @input="touch"
              />
            </div>
            <el-button link type="danger" size="small" @click="removeAccount(index)">删除</el-button>
          </div>
          <p v-if="!model.accounts.length" class="form-group__hint">暂无账号，点击「＋ 添加账号」新增</p>
          <el-button link type="primary" size="small" @click="addAccount">＋ 添加账号</el-button>
        </div>
        <p class="form-group__note">
          已保存账号密码留空 = 不修改；新账号密码必填（1000011034）。目标账号应为<b>只读账号或隔离副本</b>。
        </p>
      </div>

      <div class="form-group">
        <h3>已知数据状态</h3>
        <el-input v-model="model.dataState" type="textarea" :rows="2" maxlength="500" @input="touch" />
      </div>

      <div class="form-group">
        <h3>操作提示</h3>
        <el-input v-model="model.tips" type="textarea" :rows="2" maxlength="500" @input="touch" />
      </div>

      <div class="form-group">
        <h3>执行参数</h3>
        <div class="form-group__fields">
          <label>视口宽度</label>
          <el-input-number v-model="model.execParams.viewport.width" :min="1" @change="touch" />
          <label>视口高度</label>
          <el-input-number v-model="model.execParams.viewport.height" :min="1" @change="touch" />
          <label>动作超时（秒）</label>
          <el-input-number v-model="timeoutSeconds" :min="1" :max="60" :controls="false" @change="touch" />
          <span class="form-group__note">对应 execParams.actionTimeoutMs（秒 × 1000）</span>
          <label>允许执行 JS（evaluate）</label>
          <span class="form-group__inline">
            <el-switch
              v-model="model.execParams.allowEvaluate"
              :disabled="model.execParams.readOnly"
              @change="touch"
            />
            <span class="form-group__hint">
              {{
                model.execParams.readOnly
                  ? '只读环境下 evaluate 强制关闭'
                  : '默认关闭；开启需满足安全护栏'
              }}
            </span>
          </span>
          <label>只读环境</label>
          <span class="form-group__inline">
            <el-switch v-model="model.execParams.readOnly" @change="touch" />
            <span class="form-group__hint">目标账号应为只读身份或隔离副本</span>
          </span>
          <span v-if="model.execParams.readOnly" class="form-group__warn">
            只读环境不支持脚本执行（evaluate 强制关闭）
          </span>
        </div>
      </div>

      <div class="form-group" :class="{ 'is-error': highlightGroup === 'preset' }">
        <h3>预置动作 <small>三态：继承 / 覆盖 / 禁用</small></h3>
        <p v-if="errorOf('preset')" class="form-group__err">{{ errorOf('preset') }}</p>
        <el-radio-group v-model="model.presetMode" @change="touch">
          <el-radio value="inherit">继承项目默认</el-radio>
          <el-radio value="override">自定义覆盖</el-radio>
          <el-radio value="disabled">禁用</el-radio>
        </el-radio-group>
        <p class="form-group__note">{{ presetDescriptions[model.presetMode] }}</p>
        <PresetActionEditor
          v-if="model.presetMode === 'override'"
          v-model="steps"
          :entry-names="model.entryUrls.map((entry) => entry.name)"
          :aliases="model.accounts.map((account) => account.alias)"
          :issues="presetIssues"
        />
      </div>
    </div>
  </section>
</template>

<style scoped>
.form-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-height: 0;
  padding: 12px 16px;
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px;
}
.form-panel__head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.form-panel__actions {
  margin-left: auto;
  display: flex;
  gap: 8px;
}
.form-panel__tip {
  padding: 8px 12px;
  font-size: 12px;
  color: var(--el-color-warning-dark-2);
  background: var(--el-color-warning-light-9);
  border-radius: 4px;
}
.form-panel__error {
  color: var(--el-color-danger);
  font-size: 12px;
  display: flex;
  align-items: center;
  gap: 8px;
}
.form-panel__body {
  overflow: auto;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.form-group {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px;
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.form-group.is-error {
  border-color: var(--el-color-danger);
}
.form-group h3 {
  margin: 0;
  font-size: 14px;
}
.form-group h3 small {
  font-weight: 400;
  color: var(--el-text-color-secondary);
}
.form-group__fields {
  display: grid;
  grid-template-columns: 120px minmax(0, 1fr);
  align-items: center;
  gap: 8px;
}
.form-group__table {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.form-group__table-head,
.form-group__table-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.6fr) 60px;
  gap: 6px;
  align-items: center;
}
.form-group__table--accounts .form-group__table-head,
.form-group__table--accounts .form-group__table-row {
  grid-template-columns: repeat(4, minmax(0, 1fr)) minmax(0, 1.4fr) 60px;
}
.form-group__password {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.form-group__inline {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.form-group__hint,
.form-group__note {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.form-group__note {
  margin: 0;
}
.form-group__warn {
  font-size: 12px;
  color: var(--el-color-warning-dark-2);
}
.form-group__err {
  margin: 0;
  color: var(--el-color-danger);
  font-size: 12px;
}
</style>
