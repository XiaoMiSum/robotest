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

/** 下拉提示只说明缺口，历史文本不自动选中任何环境（原型 c-env-hint / e-env-hint） */
export function environmentHint(environment: TestPlanEnvironment | null, hasOptions: boolean): string {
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

export function usePlanEnvironmentOptions() {
  const options = ref<EnvironmentOption[]>([])
  const loaded = ref(false)

  async function loadEnvironmentOptions(): Promise<void> {
    try {
      options.value = await fetchFtEnvironments()
    } catch {
      // 候选加载失败降级为空列表，由表单提示承载，不阻塞计划保存
      options.value = []
    } finally {
      loaded.value = true
    }
  }

  return { options, loaded, loadEnvironmentOptions }
}
