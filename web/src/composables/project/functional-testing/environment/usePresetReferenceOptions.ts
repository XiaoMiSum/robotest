import { computed, ref, watch } from 'vue'
import { fetchFtEnvironment } from '@/services/project/functional-testing/environment'
import { useAuthStore } from '@/stores/auth'
import type { FtReferenceOptions } from './ftPresetValidation'

interface ReferenceCache {
  projectId: string
  environmentIds: string[]
  entryNames: string[]
  aliases: string[]
}

/**
 * 项目级编辑器引用选项：首次展开时并行拉取本项目环境详情并汇总去重。
 * 缓存按项目 + 环境集合标识；环境变更或项目切换立即失效，过期响应不得写入新项目状态。
 */
export function usePresetReferenceOptions(getEnvironmentIds: () => string[]) {
  const authStore = useAuthStore()
  const entryNames = ref<string[]>([])
  const aliases = ref<string[]>([])
  const loading = ref(false)
  const error = ref('')
  const failedCount = ref(0)
  const complete = ref(false)
  const cache = ref<ReferenceCache | null>(null)

  let requestSeq = 0

  const referenceOptions = computed<FtReferenceOptions>(() => ({
    entryNames: entryNames.value,
    aliases: aliases.value,
  }))

  function currentProjectId(): string {
    return authStore.activeProjectId ?? ''
  }

  function invalidate(): void {
    // 递增序号使在途响应作废：项目切换后不得把旧项目数据写入新项目
    requestSeq += 1
    cache.value = null
    entryNames.value = []
    aliases.value = []
    error.value = ''
    failedCount.value = 0
    complete.value = false
    loading.value = false
  }

  watch(() => authStore.activeProjectId, () => invalidate())

  async function load(force = false): Promise<boolean> {
    const projectId = currentProjectId()
    const environmentIds = getEnvironmentIds()
    const cached = cache.value

    if (
      !force &&
      cached &&
      cached.projectId === projectId &&
      cached.environmentIds.join('|') === environmentIds.join('|')
    ) {
      entryNames.value = [...cached.entryNames]
      aliases.value = [...cached.aliases]
      error.value = ''
      failedCount.value = 0
      complete.value = true
      return true
    }

    const seq = ++requestSeq
    loading.value = true
    error.value = ''
    failedCount.value = 0
    complete.value = false

    const results = await Promise.allSettled(environmentIds.map((id) => fetchFtEnvironment(id)))

    // 项目切换 / 环境变更后本轮结果已过期，不更新状态也不弹提示
    if (seq !== requestSeq || projectId !== currentProjectId()) return false

    const loadedEntries: string[] = []
    const loadedAliases: string[] = []
    let failures = 0
    results.forEach((result) => {
      if (result.status !== 'fulfilled') {
        failures += 1
        return
      }
      result.value.entryUrls.forEach((entry) => loadedEntries.push(entry.name.trim()))
      result.value.accounts.forEach((account) => loadedAliases.push(account.alias.trim()))
    })

    entryNames.value = [...new Set(loadedEntries.filter(Boolean))]
    aliases.value = [...new Set(loadedAliases.filter(Boolean))]
    failedCount.value = failures
    complete.value = failures === 0

    if (failures > 0) {
      error.value = `${failures} 个环境详情加载失败，引用选项不完整，请重试`
    } else {
      cache.value = {
        projectId,
        environmentIds: [...environmentIds],
        entryNames: [...entryNames.value],
        aliases: [...aliases.value],
      }
    }
    loading.value = false
    return failures === 0
  }

  return {
    entryNames,
    aliases,
    loading,
    error,
    failedCount,
    complete,
    referenceOptions,
    load,
    invalidate,
  }
}
