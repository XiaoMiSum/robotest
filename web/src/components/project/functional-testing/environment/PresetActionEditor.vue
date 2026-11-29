<script setup lang="ts">
import { computed } from 'vue'
import type { FtPresetActionDTO } from '@/types'
import {
  FT_PRESET_PRIMITIVES,
  blankPresetStep,
  clonePresetSteps,
  type FtStepIssue,
} from '@/composables/project/functional-testing/environment/ftPresetValidation'

const props = defineProps<{
  entryNames: string[]
  aliases: string[]
  issues: FtStepIssue[]
}>()

const steps = defineModel<FtPresetActionDTO[]>({ required: true })

const primitiveLabels: Record<string, string> = {
  navigate: 'navigate 导航',
  click: 'click 点击',
  fill: 'fill 填写',
  press: 'press 按键',
  select: 'select 选择',
  wait: 'wait 等待',
  find_text: 'find_text 查找文本',
}
const keyOptions = ['Enter', 'Tab', 'Escape', 'Space', 'ArrowDown', 'ArrowUp']

const rowIssues = computed(() => {
  const map = new Map<number, string>()
  props.issues.forEach((issue) => {
    if (issue.index >= 0 && !map.has(issue.index)) map.set(issue.index, issue.msg)
  })
  return map
})
const globalIssue = computed(() => props.issues.find((issue) => issue.index < 0)?.msg ?? '')

function issueOf(index: number): string {
  return rowIssues.value.get(index) ?? ''
}

function readParam(step: FtPresetActionDTO, key: string): string {
  const value = step.params?.[key]
  return typeof value === 'string' ? value : ''
}

function setParam(step: FtPresetActionDTO, key: string, value: unknown): void {
  if (!step.params) step.params = {}
  step.params[key] = value
}

/** v-bind 传值而非在模板里改函数返回值，避免 v-model 落在不可赋值表达式上 */
function paramProps(step: FtPresetActionDTO, key: string) {
  return {
    modelValue: readParam(step, key),
    'onUpdate:modelValue': (value: unknown) => setParam(step, key, value ?? ''),
  }
}

function numberParamProps(step: FtPresetActionDTO, key: string) {
  const value = step.params?.[key]
  return {
    modelValue: typeof value === 'number' ? value : undefined,
    'onUpdate:modelValue': (next: unknown) => setParam(step, key, next),
  }
}

function setMode(step: FtPresetActionDTO, value: unknown): void {
  setParam(step, 'mode', value)
  if (value === 'account') delete step.params?.text
  else delete step.params?.credentialAlias
}

function onPrimitiveChange(index: number, value: unknown): void {
  const step = steps.value[index]
  step.action = typeof value === 'string' ? value : ''
  step.params = {}
}

function addStep(): void {
  steps.value = [...steps.value, blankPresetStep()]
}

function moveStep(index: number, offset: number): void {
  const target = index + offset
  if (target < 0 || target >= steps.value.length) return
  const next = clonePresetSteps(steps.value)
  ;[next[index], next[target]] = [next[target], next[index]]
  steps.value = next
}

function removeStep(index: number): void {
  steps.value = steps.value.filter((_, current) => current !== index)
}
</script>

<template>
  <div class="preset-editor">
    <p v-if="!steps.length" class="preset-editor__empty">
      未配置项目默认预置动作，AI 将自主完成登录等前置
    </p>
    <template v-else>
      <div
        v-for="(step, index) in steps"
        :key="index"
        class="preset-editor__row"
        :class="{ 'is-error': Boolean(issueOf(index)) }"
      >
        <div class="preset-editor__head">
          <span class="preset-editor__index">步骤 {{ index + 1 }}</span>
          <el-select
            :model-value="step.action"
            placeholder="请选择原语"
            class="preset-editor__primitive"
            @update:model-value="onPrimitiveChange(index, $event)"
          >
            <el-option
              v-for="primitive in FT_PRESET_PRIMITIVES"
              :key="primitive"
              :value="primitive"
              :label="primitiveLabels[primitive]"
            />
          </el-select>
          <el-button link size="small" :disabled="index === 0" @click="moveStep(index, -1)">↑</el-button>
          <el-button
            link
            size="small"
            :disabled="index === steps.length - 1"
            @click="moveStep(index, 1)"
            >↓</el-button
          >
          <el-button link size="small" type="danger" @click="removeStep(index)">🗑</el-button>
        </div>
        <div class="preset-editor__params">
          <template v-if="step.action === 'navigate'">
            <el-select class="preset-editor__field" v-bind="paramProps(step, 'entryName')" placeholder="请选择入口条目">
              <el-option
                v-for="name in entryNames"
                :key="name"
                :value="name"
                :label="name"
              />
            </el-select>
            <span class="preset-editor__note">存 entryName，不填字面 URL</span>
          </template>
          <template v-else-if="step.action === 'fill'">
            <el-input class="preset-editor__field" v-bind="paramProps(step, 'hint')" placeholder="定位文本，如 placeholder=用户名" />
            <el-radio-group
              :model-value="readParam(step, 'mode')"
              @update:model-value="setMode(step, $event)"
            >
              <el-radio value="text">文本</el-radio>
              <el-radio value="account">账号</el-radio>
            </el-radio-group>
            <el-input
              v-if="readParam(step, 'mode') !== 'account'"
              class="preset-editor__field"
              v-bind="paramProps(step, 'text')"
              placeholder="填写文本"
            />
            <el-select
              v-else
              class="preset-editor__field"
              v-bind="paramProps(step, 'credentialAlias')"
              placeholder="请选择账号别名"
            >
              <el-option v-for="alias in aliases" :key="alias" :value="alias" :label="alias" />
            </el-select>
          </template>
          <template v-else-if="step.action === 'click' || step.action === 'select' || step.action === 'find_text'">
            <el-input class="preset-editor__field" v-bind="paramProps(step, 'hint')" placeholder="定位文本" />
            <el-input
              v-if="step.action === 'select'"
              class="preset-editor__field"
              v-bind="paramProps(step, 'value')"
              aria-label="选项值（必填）"
              placeholder="选项值（必填），如 cn-east"
            />
          </template>
          <el-select
            v-else-if="step.action === 'press'"
            class="preset-editor__field"
            v-bind="paramProps(step, 'key')"
            placeholder="请选择按键"
          >
            <el-option v-for="key in keyOptions" :key="key" :value="key" :label="key" />
          </el-select>
          <el-input-number
            v-else-if="step.action === 'wait'"
            class="preset-editor__field"
            v-bind="numberParamProps(step, 'seconds')"
            :min="1"
            :max="10"
            :controls="false"
          />
          <span v-if="step.action === 'wait'" class="preset-editor__note">秒数（≤10）</span>
        </div>
        <p v-if="issueOf(index)" class="preset-editor__err">{{ issueOf(index) }}</p>
      </div>
      <p v-if="globalIssue" class="preset-editor__err">{{ globalIssue }}</p>
    </template>
    <el-button link type="primary" size="small" @click="addStep">＋ 添加步骤</el-button>
  </div>
</template>

<style scoped>
.preset-editor {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.preset-editor__empty {
  margin: 0;
  color: var(--el-text-color-secondary);
}
.preset-editor__row {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px;
  padding: 8px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.preset-editor__row.is-error {
  border-color: var(--el-color-danger);
}
.preset-editor__head,
.preset-editor__params {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.preset-editor__index {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.preset-editor__primitive {
  width: 180px;
}
.preset-editor__field {
  width: 220px;
}
.preset-editor__note {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.preset-editor__err {
  margin: 0;
  color: var(--el-color-danger);
  font-size: 12px;
}
</style>
