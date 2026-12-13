<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { FtPresetActionDTO } from '@/types'
import {
  FT_PRESET_PRIMITIVES,
  blankPresetStep,
  buildHint,
  clonePresetSteps,
  readHint,
  stepSummary,
  stepTypeLabel,
  summarizePresetSteps,
  type FtHintType,
  type FtStepIssue,
} from '@/composables/project/functional-testing/environment/ftPresetValidation'

const props = withDefaults(
  defineProps<{
    entryNames: string[]
    aliases: string[]
    issues: FtStepIssue[]
    emptyText?: string
  }>(),
  { emptyText: '还没有步骤，可从项目默认复制或手动添加。' },
)

const emit = defineEmits<{ change: [] }>()

const steps = defineModel<FtPresetActionDTO[]>({ required: true })

const keyOptions = ['Enter', 'Tab', 'Escape', 'Space', 'ArrowDown', 'ArrowUp']
const newStepType = ref('navigate')
const expanded = ref<Set<number>>(new Set())

const rowIssues = computed(() => {
  const map = new Map<number, string>()
  props.issues.forEach((issue) => {
    if (issue.index >= 0 && !map.has(issue.index)) map.set(issue.index, issue.msg)
  })
  return map
})
const globalIssue = computed(() => props.issues.find((issue) => issue.index < 0)?.msg ?? '')
const preview = computed(() => summarizePresetSteps(steps.value))

function issueOf(index: number): string {
  return rowIssues.value.get(index) ?? ''
}

function isOpen(index: number): boolean {
  return expanded.value.has(index)
}

function toggle(index: number): void {
  const next = new Set(expanded.value)
  if (next.has(index)) next.delete(index)
  else next.add(index)
  expanded.value = next
}

function readParam(step: FtPresetActionDTO, key: string): string {
  const value = step.params?.[key]
  return typeof value === 'string' ? value : ''
}

function readNumber(step: FtPresetActionDTO, key: string): number | undefined {
  const value = step.params?.[key]
  return typeof value === 'number' ? value : undefined
}

function setParam(step: FtPresetActionDTO, key: string, value: unknown): void {
  if (!step.params) step.params = {}
  step.params[key] = value
  emit('change')
}

function hintOf(step: FtPresetActionDTO) {
  return readHint(step.params)
}

function setHint(step: FtPresetActionDTO, type: FtHintType | undefined, value: string | undefined): void {
  const current = hintOf(step)
  const nextType = type ?? (step.action === 'find_text' ? 'text' : current.type)
  const nextValue = value ?? current.value
  if (!step.params) step.params = {}
  step.params.hintType = nextType
  step.params.hintValue = nextValue
  step.params.hint = step.action === 'find_text' ? nextValue : buildHint(nextType, nextValue)
  emit('change')
}

function setHintType(step: FtPresetActionDTO, value: unknown): void {
  setHint(step, value === 'placeholder' ? 'placeholder' : 'text', undefined)
}

function setStepType(step: FtPresetActionDTO, value: unknown): void {
  const action = typeof value === 'string' ? value : ''
  step.action = action
  step.params = blankPresetStep(action).params
  emit('change')
}

function setFillMode(step: FtPresetActionDTO, mode: unknown): void {
  const next = mode === 'account' ? 'account' : 'text'
  if (!step.params) step.params = {}
  step.params.mode = next
  if (next === 'account') delete step.params.text
  else delete step.params.credentialAlias
  emit('change')
}

function shiftExpanded(from: number, delta: number): void {
  const next = new Set<number>()
  expanded.value.forEach((index) => {
    if (index === from) return
    next.add(index >= from ? index + delta : index)
  })
  expanded.value = next
}

function addStep(): void {
  if (steps.value.length >= 20) {
    ElMessage.warning('预置动作最多 20 步')
    return
  }
  const step = blankPresetStep(newStepType.value)
  steps.value = [...steps.value, step]
  expanded.value = new Set([...expanded.value, steps.value.length - 1])
  emit('change')
}

function moveStep(index: number, offset: number): void {
  const target = index + offset
  if (target < 0 || target >= steps.value.length) return
  const next = clonePresetSteps(steps.value)
  ;[next[index], next[target]] = [next[target], next[index]]
  steps.value = next
  // 折叠态跟随步骤本身移动，避免操作后展开的卡片突然换位
  const nextExpanded = new Set<number>()
  expanded.value.forEach((current) => {
    if (current === index) nextExpanded.add(target)
    else if (current === target) nextExpanded.add(index)
    else nextExpanded.add(current)
  })
  expanded.value = nextExpanded
  emit('change')
}

function copyStep(index: number): void {
  if (steps.value.length >= 20) {
    ElMessage.warning('预置动作最多 20 步')
    return
  }
  const next = clonePresetSteps(steps.value)
  next.splice(index + 1, 0, clonePresetSteps([steps.value[index]])[0])
  steps.value = next
  shiftExpanded(index, 1)
  expanded.value = new Set([...expanded.value, index + 1])
  emit('change')
}

function removeStep(index: number): void {
  steps.value = steps.value.filter((_, current) => current !== index)
  shiftExpanded(index, -1)
  emit('change')
}

async function clearSteps(): Promise<void> {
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
  expanded.value = new Set()
  emit('change')
}

defineExpose({ clearSteps })
</script>

<template>
  <div class="preset-steps">
    <p v-if="!steps.length" class="preset-steps__empty">{{ emptyText }}</p>
    <div
      v-for="(step, index) in steps"
      :key="index"
      class="preset-step"
      :class="{ 'is-error': Boolean(issueOf(index)) }"
    >
      <div class="preset-step__summary" @click="toggle(index)">
        <span class="preset-step__index">{{ index + 1 }}</span>
        <div class="preset-step__text">
          <div class="preset-step__name">{{ stepTypeLabel(step.action) }}</div>
          <div class="preset-step__detail">{{ stepSummary(step) }}</div>
        </div>
        <div class="preset-step__ops" @click.stop>
          <el-button link size="small" :disabled="index === 0" @click="moveStep(index, -1)">↑</el-button>
          <el-button
            link
            size="small"
            :disabled="index === steps.length - 1"
            @click="moveStep(index, 1)"
          >
            ↓
          </el-button>
          <el-button link size="small" @click="copyStep(index)">复制</el-button>
          <el-button link size="small" type="danger" @click="removeStep(index)">删除</el-button>
          <el-button link size="small" type="primary" @click="toggle(index)">
            {{ isOpen(index) ? '收起' : '编辑' }}
          </el-button>
        </div>
      </div>

      <div v-show="isOpen(index)" class="preset-step__body">
        <div v-if="step.action === 'navigate'" class="preset-step__fields">
          <label>入口</label>
          <el-select
            :model-value="readParam(step, 'entryName')"
            placeholder="请选择入口"
            @update:model-value="setParam(step, 'entryName', $event)"
          >
            <el-option v-for="name in entryNames" :key="name" :value="name" :label="name" />
            <el-option
              v-if="readParam(step, 'entryName') && !entryNames.includes(readParam(step, 'entryName'))"
              :value="readParam(step, 'entryName')"
              :label="`${readParam(step, 'entryName')}（已失效）`"
            />
          </el-select>
        </div>

        <div v-else-if="step.action === 'fill'" class="preset-step__fields">
          <label>定位方式</label>
          <div class="preset-step__inline">
            <el-select
              class="preset-step__hint-type"
              :model-value="hintOf(step).type"
              @update:model-value="setHintType(step, $event)"
            >
              <el-option value="placeholder" label="按占位符" />
              <el-option value="text" label="按可见文本" />
            </el-select>
            <el-input
              :model-value="hintOf(step).value"
              placeholder="如：用户名 / 登录"
              @update:model-value="setHint(step, undefined, $event)"
            />
          </div>
          <label>内容</label>
          <el-radio-group
            :model-value="readParam(step, 'mode') || 'text'"
            @update:model-value="setFillMode(step, $event)"
          >
            <el-radio value="text">固定文本</el-radio>
            <el-radio value="account">账号</el-radio>
          </el-radio-group>
          <template v-if="readParam(step, 'mode') === 'account'">
            <label>账号</label>
            <el-select
              :model-value="readParam(step, 'credentialAlias')"
              placeholder="请选择账号"
              @update:model-value="setParam(step, 'credentialAlias', $event)"
            >
              <el-option v-for="alias in aliases" :key="alias" :value="alias" :label="alias" />
              <el-option
                v-if="
                  readParam(step, 'credentialAlias') &&
                  !aliases.includes(readParam(step, 'credentialAlias'))
                "
                :value="readParam(step, 'credentialAlias')"
                :label="`${readParam(step, 'credentialAlias')}（已失效）`"
              />
            </el-select>
          </template>
          <template v-else>
            <label>文本</label>
            <el-input
              :model-value="readParam(step, 'text')"
              placeholder="要输入的内容"
              @update:model-value="setParam(step, 'text', $event)"
            />
          </template>
        </div>

        <div v-else-if="step.action === 'click' || step.action === 'select'" class="preset-step__fields">
          <label>定位方式</label>
          <div class="preset-step__inline">
            <el-select
              class="preset-step__hint-type"
              :model-value="hintOf(step).type"
              @update:model-value="setHintType(step, $event)"
            >
              <el-option value="placeholder" label="按占位符" />
              <el-option value="text" label="按可见文本" />
            </el-select>
            <el-input
              :model-value="hintOf(step).value"
              placeholder="如：登录"
              @update:model-value="setHint(step, undefined, $event)"
            />
          </div>
          <template v-if="step.action === 'select'">
            <label>选项值</label>
            <el-input
              :model-value="readParam(step, 'value')"
              placeholder="如：cn-east"
              @update:model-value="setParam(step, 'value', $event)"
            />
          </template>
        </div>

        <div v-else-if="step.action === 'press'" class="preset-step__fields">
          <label>按键</label>
          <el-select
            :model-value="readParam(step, 'key')"
            placeholder="请选择按键"
            @update:model-value="setParam(step, 'key', $event)"
          >
            <el-option v-for="key in keyOptions" :key="key" :value="key" :label="key" />
          </el-select>
        </div>

        <div v-else-if="step.action === 'wait'" class="preset-step__fields">
          <label>等待秒数</label>
          <div class="preset-step__inline">
            <el-input-number
              :model-value="readNumber(step, 'seconds')"
              :min="1"
              :max="10"
              :controls="false"
              @update:model-value="setParam(step, 'seconds', $event)"
            />
            <span class="preset-step__note">1–10 秒</span>
          </div>
        </div>

        <div v-else-if="step.action === 'find_text'" class="preset-step__fields">
          <label>文本</label>
          <el-input
            :model-value="hintOf(step).value"
            placeholder="如：欢迎回来"
            @update:model-value="setHint(step, 'text', $event)"
          />
        </div>

        <div v-else class="preset-step__fields">
          <label>步骤类型</label>
          <el-select
            :model-value="step.action"
            placeholder="请选择步骤类型"
            @update:model-value="setStepType(step, $event)"
          >
            <el-option
              v-for="primitive in FT_PRESET_PRIMITIVES"
              :key="primitive"
              :value="primitive"
              :label="stepTypeLabel(primitive)"
            />
          </el-select>
        </div>

        <p v-if="issueOf(index)" class="preset-step__error">{{ issueOf(index) }}</p>
      </div>
    </div>

    <p v-if="globalIssue" class="preset-step__error">{{ globalIssue }}</p>

    <div class="preset-steps__add">
      <el-select v-model="newStepType" class="preset-steps__type">
        <el-option
          v-for="primitive in FT_PRESET_PRIMITIVES"
          :key="primitive"
          :value="primitive"
          :label="stepTypeLabel(primitive)"
        />
      </el-select>
      <el-button size="small" @click="addStep">＋ 添加步骤</el-button>
      <span class="preset-step__note">{{ steps.length }} / 20</span>
    </div>

    <div class="preset-steps__preview">
      <div class="preset-steps__preview-title">执行预览</div>
      <ol v-if="preview.length" class="preset-steps__preview-list">
        <li v-for="(line, index) in preview" :key="index">{{ line }}</li>
      </ol>
      <p v-else class="preset-step__note">未配置步骤，AI 将根据环境信息自主完成前置。</p>
    </div>
  </div>
</template>

<style scoped>
.preset-steps {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.preset-steps__empty {
  margin: 0;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.preset-step {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-bg-color);
}
.preset-step.is-error {
  border-color: var(--el-color-danger);
}
.preset-step__summary {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  cursor: pointer;
}
.preset-step__index {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-regular);
  font-size: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.preset-step__text {
  flex: 1;
  min-width: 0;
}
.preset-step__name {
  font-size: 13px;
  color: var(--el-text-color-primary);
  font-weight: 500;
}
.preset-step__detail {
  margin-top: 2px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.preset-step__ops {
  display: flex;
  gap: 2px;
  flex-wrap: wrap;
}
.preset-step__body {
  padding: 0 12px 12px;
  border-top: 1px solid var(--el-border-color-lighter);
}
.preset-step__fields {
  display: grid;
  grid-template-columns: 120px minmax(0, 1fr);
  gap: 10px 12px;
  align-items: start;
  margin-top: 12px;
}
.preset-step__fields > label {
  font-size: 12px;
  color: var(--el-text-color-regular);
  padding-top: 8px;
}
.preset-step__inline {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.preset-step__hint-type {
  width: 140px;
  flex-shrink: 0;
}
.preset-step__note {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.preset-step__error {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--el-color-danger);
}
.preset-steps__add {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.preset-steps__type {
  width: 180px;
}
.preset-steps__preview {
  margin-top: 6px;
  padding: 12px;
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
}
.preset-steps__preview-title {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-bottom: 8px;
}
.preset-steps__preview-list {
  margin: 0;
  padding-left: 18px;
  font-size: 12px;
  color: var(--el-text-color-regular);
  line-height: 1.8;
}
@media (max-width: 760px) {
  .preset-step__fields {
    grid-template-columns: 1fr;
  }
  .preset-step__fields > label {
    padding-top: 0;
  }
}
</style>
