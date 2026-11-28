import { ref } from 'vue'
import { fetchFtEnvironments } from '@/services/project/functional-testing/environment'
import type { TestPlanEnvironment } from '@/types'

export interface EnvironmentOption {
  id: string
  name: string
}

/** 空值按不修改处理：编辑其他字段时不把已有绑定清掉 */
export function environmentIdForPayload(selectedId: string): string | undefined {
  return selectedId || undefined
}

/** 已删除的绑定不在候选项内，回显留空由提示引导重新选择 */
export function initialEnvironmentId(environment: TestPlanEnvironment | null): string {
  return environment?.environmentId && environment.environmentName ? environment.environmentId : ''
}

/** 加载失败不是空态，必须显示错误与重试，不能把失败误报成「暂无测试环境」 */
export function showEnvironmentCreateEntry(
  loaded: boolean,
  loadError: string,
  optionCount: number,
  loading = false,
): boolean {
  return loaded && !loadError && !loading && optionCount === 0
}

/** 下拉提示只说明缺口，历史文本不自动选中任何环境（原型 c-env-hint / e-env-hint） */
export function environmentHint(
  environment: TestPlanEnvironment | null,
  hasOptions: boolean,
  loadFailed = false,
): string {
  if (loadFailed) return ''
  if (!hasOptions) return '暂无测试环境'
  if (environment?.environmentId && !environment.environmentName) {
    return '原绑定环境已删除，请重新选择'
  }
  const legacy = environment?.legacyEnvironmentText?.trim()
  if (!environment?.environmentId && legacy) {
    return `旧文本值「${legacy}」不自动匹配环境，请手动绑定`
  }
  return ''
}

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

export function usePlanEnvironmentOptions() {
  const options = ref<EnvironmentOption[]>([])
  const loaded = ref(false)
  const loading = ref(false)
  const loadError = ref('')
  let requestSeq = 0

  async function loadEnvironmentOptions(): Promise<void> {
    const seq = ++requestSeq
    loading.value = true
    loadError.value = ''
    try {
      const result = await fetchFtEnvironments()
      if (seq === requestSeq) options.value = result
    } catch (err) {
      if (seq !== requestSeq) return
      options.value = []
      loadError.value = errorMessage(err, '环境列表加载失败，请重试')
    } finally {
      if (seq === requestSeq) {
        loaded.value = true
        loading.value = false
      }
    }
  }

  return { options, loaded, loading, loadError, loadEnvironmentOptions }
}
