import { describe, expect, it } from 'vitest'
import type { FtPresetActionDTO } from '@/types'
import {
  FT_PRESET_PRIMITIVES,
  blankPresetStep,
  clonePresetSteps,
  isAliasReferenced,
  isEntryReferenced,
  validatePresetSteps,
} from './ftPresetValidation'

const options = { entryNames: ['Web端', '移动端'], aliases: ['管理员', '测试员'] }

function step(action: string, params: Record<string, unknown> = {}): FtPresetActionDTO {
  return { action, params }
}

describe('ftPresetValidation', () => {
  it('只开放七个原语，evaluate 不在选项内', () => {
    expect(FT_PRESET_PRIMITIVES).toEqual([
      'navigate',
      'click',
      'fill',
      'press',
      'select',
      'wait',
      'find_text',
    ])
    expect(FT_PRESET_PRIMITIVES).not.toContain('evaluate')
  })

  it('空白步骤与克隆不共享 params 引用', () => {
    expect(blankPresetStep()).toEqual({ action: '', params: {} })
    const source = [step('navigate', { entryName: 'Web端' })]
    const cloned = clonePresetSteps(source)
    cloned[0].params!.entryName = '移动端'
    expect(source[0].params!.entryName).toBe('Web端')
  })

  it('合法序列无错误（含引用式账号与 wait 边界）', () => {
    const steps = [
      step('navigate', { entryName: 'Web端' }),
      step('fill', { hint: 'placeholder=用户名', mode: 'text', text: 'admin' }),
      step('fill', { hint: 'placeholder=密码', mode: 'account', credentialAlias: '管理员' }),
      step('press', { key: 'Enter' }),
      step('wait', { seconds: 10 }),
    ]
    expect(validatePresetSteps(steps, options)).toEqual([])
  })

  it('步数超过 20 时报序列级错误', () => {
    const steps = Array.from({ length: 21 }, () => step('wait', { seconds: 1 }))
    expect(validatePresetSteps(steps, options)).toEqual([
      { index: -1, msg: '预置动作步数不能超过 20' },
    ])
  })

  it('引用不存在的入口与账号时报步骤行内错误', () => {
    const steps = [
      step('navigate', { entryName: '不存在端' }),
      step('fill', { hint: '用户名', mode: 'account', credentialAlias: '幽灵' }),
    ]
    expect(validatePresetSteps(steps, options)).toEqual([
      { index: 0, msg: '步骤 1：入口引用「不存在端」不存在' },
      { index: 1, msg: '步骤 2：账号引用「幽灵」不存在' },
    ])
  })

  it('未选原语、缺省参数与越界等待均被拦截', () => {
    const steps = [
      step(''),
      step('navigate', {}),
      step('fill', { hint: '', mode: 'text', text: '' }),
      step('press', {}),
      step('wait', { seconds: 11 }),
      step('evaluate', {}),
    ]
    expect(validatePresetSteps(steps, options).map((issue) => issue.msg)).toEqual([
      '步骤 1：未选择原语',
      '步骤 2：未选择入口条目',
      '步骤 3：缺少定位文本',
      '步骤 4：未选择按键',
      '步骤 5：等待秒数须为 1–10',
      '步骤 6：不支持的原语：evaluate',
    ])
  })

  it('select 拦截历史缺值及纯空白，校验成功时保留选项原值', () => {
    const options = { entryNames: [], aliases: [] }
    expect(validatePresetSteps([{ action: 'select', params: { hint: '地区' } }], options))
      .toEqual([{ index: 0, msg: '步骤 1：缺少选项值' }])
    const step = { action: 'select', params: { hint: '地区', value: ' ' } }
    expect(validatePresetSteps([step], options)).toHaveLength(1)
    step.params.value = ' cn-east '
    expect(validatePresetSteps([step], options)).toEqual([])
    expect(clonePresetSteps([step])[0]?.params?.value).toBe(' cn-east ')
  })

  it('引用检测只认对应原语与引用字段', () => {
    const steps = [
      step('navigate', { entryName: 'Web端' }),
      step('fill', { hint: '密码', mode: 'account', credentialAlias: '管理员' }),
      step('fill', { hint: '备注', mode: 'text', text: '管理员' }),
    ]
    expect(isEntryReferenced(steps, 'Web端')).toBe(true)
    expect(isEntryReferenced(steps, '移动端')).toBe(false)
    expect(isAliasReferenced(steps, '管理员')).toBe(true)
    expect(isAliasReferenced(steps, '测试员')).toBe(false)
  })
})
