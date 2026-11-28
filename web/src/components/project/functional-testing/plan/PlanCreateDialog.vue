<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import type { RequirementPick } from '@/composables/project/requirement/useRequirementPicker'
import type { TestPlanCreatePayload } from '@/types'
import RequirementPickerDialog from '@/components/common/RequirementPickerDialog.vue'
import { useMemberOptions } from '@/composables/project/functional-testing/useMemberOptions'
import {
  environmentHint,
  environmentIdForPayload,
  showEnvironmentCreateEntry,
  usePlanEnvironmentOptions,
} from '@/composables/project/functional-testing/plan/planEnvironmentForm'

const props = defineProps<{
  modelValue: boolean
  submitting?: boolean
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  /** 校验通过后交由调用方落库（列表页直接创建） */
  submit: [payload: TestPlanCreatePayload]
}>()

const router = useRouter()
const { memberOptions, loadMemberOptions } = useMemberOptions()
const {
  options: environmentOptions,
  loaded: environmentLoaded,
  loading: environmentLoading,
  loadError: environmentLoadError,
  loadEnvironmentOptions,
} = usePlanEnvironmentOptions()

const canGoCreateEnvironment = computed(() =>
  showEnvironmentCreateEntry(
    environmentLoaded.value,
    environmentLoadError.value,
    environmentOptions.value.length,
    environmentLoading.value,
  ),
)

const requirementPickerVisible = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({
  name: '',
  description: '',
  executorId: '',
  startTime: null as string | null,
  endTime: null as string | null,
  environmentId: '',
  requirementIds: [] as string[],
  requirements: [] as RequirementPick[],
})
const envHint = computed(() =>
  environmentHint(null, environmentOptions.value.length > 0, Boolean(environmentLoadError.value)),
)
const rules: FormRules = {
  name: [{ required: true, message: '请输入计划名称', trigger: 'blur' }],
}

/** 每次打开重置表单 */
watch(
  () => props.modelValue,
  (visible) => {
    if (!visible) return
    form.name = ''
    form.description = ''
    form.executorId = ''
    form.startTime = null
    form.endTime = null
    form.environmentId = ''
    form.requirementIds = []
    form.requirements = []
    void loadMemberOptions()
    void loadEnvironmentOptions()
  },
)

function handleRequirementConfirmed(ids: string[], picks: RequirementPick[]): void {
  form.requirementIds = ids
  form.requirements = picks
}

function goCreateEnvironment(): void {
  emit('update:modelValue', false)
  void router.push({ name: 'FunctionalTesting', query: { tab: 'ft-environments' } })
}

async function submit(): Promise<void> {
  if (!formRef.value) return
  try {
    await formRef.value.validate()
  } catch {
    return
  }
  if (!form.requirementIds.length) {
    ElMessage.warning('请关联至少一个需求')
    return
  }
  emit('submit', {
    name: form.name.trim(),
    description: form.description.trim() || undefined,
    executorId: form.executorId || undefined,
    startTime: form.startTime || null,
    endTime: form.endTime || null,
    environmentId: environmentIdForPayload(form.environmentId),
    requirementIds: form.requirementIds,
  })
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="新建计划"
    width="600px"
    @update:model-value="(value: boolean) => emit('update:modelValue', value)"
  >
    <el-form ref="formRef" :model="form" :rules="rules" label-width="80px">
      <el-form-item label="名称" prop="name">
        <el-input v-model="form.name" placeholder="请输入计划名称" maxlength="100" show-word-limit />
      </el-form-item>
      <el-form-item label="描述">
        <el-input v-model="form.description" type="textarea" :rows="2" placeholder="计划描述（可选）" />
      </el-form-item>
      <el-form-item label="负责人">
        <el-select v-model="form.executorId" filterable clearable placeholder="选择负责人" style="width: 100%">
          <el-option v-for="m in memberOptions" :key="m.userId" :label="m.name || m.username" :value="m.userId" />
        </el-select>
      </el-form-item>
      <el-form-item label="开始时间">
        <el-date-picker
          v-model="form.startTime"
          type="date"
          value-format="YYYY-MM-DDTHH:mm:ss"
          placeholder="选择日期"
          style="width: 100%"
        />
      </el-form-item>
      <el-form-item label="结束时间">
        <el-date-picker
          v-model="form.endTime"
          type="date"
          value-format="YYYY-MM-DDTHH:mm:ss"
          placeholder="选择日期"
          style="width: 100%"
        />
      </el-form-item>
      <el-form-item label="执行环境">
        <el-select
          v-model="form.environmentId"
          filterable
          :disabled="environmentOptions.length === 0"
          placeholder="请选择环境"
          style="width: 100%"
        >
          <el-option
            v-for="option in environmentOptions"
            :key="option.id"
            :label="option.name"
            :value="option.id"
          />
        </el-select>
        <div v-if="environmentLoadError" class="plan-form__env-error" role="alert">
          环境列表加载失败：{{ environmentLoadError }}
          <el-button link type="primary" size="small" @click="loadEnvironmentOptions">重试</el-button>
        </div>
        <div v-else-if="canGoCreateEnvironment" class="plan-form__env-hint">
          暂无测试环境，<el-button link type="primary" size="small" @click="goCreateEnvironment">去创建</el-button>
        </div>
        <div v-else-if="envHint" class="plan-form__env-hint">{{ envHint }}</div>
      </el-form-item>
      <el-form-item label="关联需求">
        <el-button @click="requirementPickerVisible = true">选择需求</el-button>
        <span v-if="form.requirementIds.length" class="plan-create__requirement-count">
          已选 {{ form.requirementIds.length }} 个需求
        </span>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submit">创建</el-button>
    </template>

    <RequirementPickerDialog
      v-model="requirementPickerVisible"
      :initial="form.requirements"
      @confirm="handleRequirementConfirmed"
    />
  </el-dialog>
</template>

<style scoped lang="scss">
.plan-create__requirement-count {
  margin-left: var(--space-sm);
  font-size: var(--font-size-2xs);
  color: var(--color-neutral-400);
}
.plan-form__env-hint {
  font-size: var(--font-size-xs);
  color: var(--color-warning-strong);
}
.plan-form__env-error {
  font-size: var(--font-size-xs);
  color: var(--color-danger-strong);
}
</style>
