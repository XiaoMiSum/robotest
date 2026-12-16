import { describe, expect, it } from 'vitest'
import pageSourceRaw from './BugCreatePage.vue?raw'

// Windows 工作区按 autocrlf 检出为 CRLF，多行断言前统一归一化（CI 为 LF）
const pageSource = pageSourceRaw.replace(/\r\n/g, '\n')

describe('BugCreatePage AI 建议弹窗（交互 2.2）', () => {
  it('结果弹窗展示原值与产物对照，不再逐项采纳', () => {
    expect(pageSource).toContain('<BugAiSuggestionDialog')
    expect(pageSource).toContain('v-model="suggestDialogVisible"')
    expect(pageSource).toContain(':title-suggestion="titleSuggestion"')
    expect(pageSource).toContain(':repro-steps-suggestion="reproStepsSuggestion"')
    expect(pageSource).toContain(':suggestions="suggestions"')
    expect(pageSource).toContain(':original-values="originalValues"')
    expect(pageSource).not.toContain('@adopt="handleAdoptSuggestion"')
  })

  it('AI 建议为仅图标按钮且无加载/禁用态，疑似重复在标题下提示且不在弹窗内展示', () => {
    expect(pageSource).toContain('<BugDuplicateSuggestList')
    expect(pageSource).toContain('class="bug-create__duplicate"')
    expect(pageSource).toContain(':items="duplicates"')
    expect(pageSource).toContain('.bug-create__duplicate {\n  margin-top: var(--space-xs);')
    expect(pageSource).toContain("import aiIcon from '@/assets/icon/ai.svg'")
    expect(pageSource).toContain('title="AI 建议"')
    expect(pageSource).toContain('aria-label="AI 建议"')
    expect(pageSource).toContain('<img :src="aiIcon" alt="" class="bug-create__ai-icon" />')
    expect(pageSource).not.toContain("'is-suggesting': suggestLoading")
    expect(pageSource).not.toContain(':disabled="!form.title.trim()"')
    expect(pageSource).not.toContain('bug-create-ai-spin')
    expect(pageSource).toContain('bug-create-ai-glow')
    expect(pageSource.match(/:loading="suggestLoading"/g)).toHaveLength(1)
  })

  it('任务完成后覆盖回填表单，枚举写 key、模块写 id、关联用例写节点 id', () => {
    expect(pageSource).toContain("if (typeof titleSuggestion.value?.value === 'string') form.title = titleSuggestion.value.value")
    expect(pageSource).toContain("if (typeof reproStepsSuggestion.value?.value === 'string') form.reproSteps = reproStepsSuggestion.value.value")
    expect(pageSource).toContain('if (suggestions.value.bugType) form.bugType = suggestions.value.bugType.value')
    expect(pageSource).toContain('if (suggestions.value.severity) form.severity = suggestions.value.severity.value')
    expect(pageSource).toContain('if (suggestions.value.priority) form.priority = suggestions.value.priority.value')
    expect(pageSource).toContain("if (typeof suggestions.value.moduleId?.value === 'string') form.moduleId = suggestions.value.moduleId.value")
    expect(pageSource).toContain("if (suggestions.value.keywords?.value.length) form.keywords = suggestions.value.keywords.value.join(' ')")
    expect(pageSource).toContain('if (relatedCase.value) {')
    expect(pageSource).toContain('form.relatedCaseId = relatedCase.value.value')
  })

  it('同一页面重开只回显，不重复发起任务', () => {
    expect(pageSource).toContain('if (suggestLoading.value || suggestHasResult.value) return')
    expect(pageSource).toContain('originalValues.value = captureOriginalValues()')
    expect(pageSource).toContain("reproSteps: normalizedReproSteps.value || '（未填写）'")
    expect(pageSource).toContain('if (!suggestError.value && suggestHasResult.value) applySuggestionToForm()')
  })

  it('AI 建议通过通用任务链路请求，不再使用独立 suggest 接口', () => {
    expect(pageSource).toContain('requestSuggestion({')
    expect(pageSource).toContain('title: form.title.trim()')
    expect(pageSource).not.toContain('suggestBugDraft')
    expect(pageSource).not.toContain('/analysis/suggest')
  })
})
