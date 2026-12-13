import { describe, expect, it } from 'vitest'
import type { FtPresetActionDTO } from '@/types'
import {
  FT_PRESET_PRIMITIVES,
  blankPresetStep,
  buildHint,
  clonePresetSteps,
  denormalizePresetSteps,
  isAliasReferenced,
  isEntryReferenced,
  locatorSummary,
  missingPresetReferences,
  normalizePresetSteps,
  parseHint,
  readHint,
  stepSummary,
  stepTypeLabel,
  summarizePresetSteps,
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
    expect(blankPresetStep('press').params).toEqual({ key: 'Enter' })
    const source = [step('navigate', { entryName: 'Web端' })]
    const cloned = clonePresetSteps(source)
    cloned[0].params!.entryName = '移动端'
    expect(source[0].params!.entryName).toBe('Web端')
  })

  it('定位方式序列化与历史值兼容', () => {
    expect(buildHint('placeholder', '用户名')).toBe('placeholder=用户名')
    expect(buildHint('text', ' 登录 ')).toBe('text=登录')
    expect(buildHint('text', '   ')).toBe('')
    expect(parseHint('placeholder=用户名')).toEqual({ type: 'placeholder', value: '用户名' })
    expect(parseHint('text=登录')).toEqual({ type: 'text', value: '登录' })
    expect(parseHint('历史文本')).toEqual({ type: 'text', value: '历史文本' })
  })

  it('结构化字段优先，回退 hint 与 find_text 的 value', () => {
    expect(readHint({ hintType: 'placeholder', hintValue: '用户名' })).toEqual({
      type: 'placeholder',
      value: '用户名',
    })
    expect(readHint({ hintValue: '登录' })).toEqual({ type: 'text', value: '登录' })
    expect(readHint({ hint: 'text=登录' })).toEqual({ type: 'text', value: '登录' })
    expect(readHint({ value: '欢迎回来' })).toEqual({ type: 'text', value: '欢迎回来' })
  })

  it('自然语言步骤摘要覆盖所有原语', () => {
    expect(stepTypeLabel('navigate')).toBe('打开页面')
    expect(stepTypeLabel('unknown')).toBe('未配置步骤')
    expect(locatorSummary({ type: 'text', value: '' })).toBe('未指定目标')
    expect(stepSummary(step('navigate', { entryName: 'Web端' }))).toBe('打开入口「Web端」')
    expect(
      stepSummary(step('fill', { hintType: 'placeholder', hintValue: '用户名', mode: 'text', text: 'admin' })),
    ).toBe('在占位符「用户名」输入文本「admin」')
    expect(
      stepSummary(step('fill', { hint: 'placeholder=密码', mode: 'account', credentialAlias: '管理员' })),
    ).toBe('在占位符「密码」输入账号「管理员」')
    expect(stepSummary(step('click', { hint: 'text=登录' }))).toBe('点击文本「登录」')
    expect(stepSummary(step('press', { key: 'Enter' }))).toBe('按下按键「Enter」')
    expect(stepSummary(step('select', { hint: 'text=地区', value: 'cn-east' }))).toBe(
      '在文本「地区」选择「cn-east」',
    )
    expect(stepSummary(step('wait', { seconds: 3 }))).toBe('等待 3 秒')
    expect(stepSummary(step('find_text', { hintValue: '欢迎回来' }))).toBe(
      '确认页面出现文本「欢迎回来」',
    )
    expect(stepSummary(step(''))).toBe('请选择步骤类型并填写内容')
    expect(summarizePresetSteps([step('wait', { seconds: 1 })])).toEqual(['等待 1 秒'])
  })

  it('历史 hint 归一化为结构化字段，保存时写回旧契约', () => {
    const normalized = normalizePresetSteps([
      step('fill', { hint: 'placeholder=用户名', mode: 'text', text: 'admin' }),
      step('click', { hint: '登录' }),
      step('find_text', { value: '欢迎回来' }),
      step('wait', { seconds: 2 }),
    ])
    expect(normalized[0].params).toMatchObject({ hintType: 'placeholder', hintValue: '用户名' })
    expect(normalized[1].params).toMatchObject({ hintType: 'text', hintValue: '登录' })
    expect(normalized[2].params).toMatchObject({ hintType: 'text', hintValue: '欢迎回来' })

    const legacy = denormalizePresetSteps(normalized)
    expect(legacy[0].params).toMatchObject({ hint: 'placeholder=用户名', mode: 'text' })
    expect(legacy[1].params).toMatchObject({ hint: 'text=登录' })
    expect(legacy[2].params).toEqual({ hint: '欢迎回来' })
    expect(legacy[3].params).toEqual({ seconds: 2 })
    expect(legacy[0].params).not.toHaveProperty('hintValue')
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

  it('未选步骤类型、缺省参数与越界等待均被拦截', () => {
    const steps = [
      step(''),
      step('navigate', {}),
      step('fill', { hint: '', mode: 'text', text: '' }),
      step('press', {}),
      step('wait', { seconds: 11 }),
      step('evaluate', {}),
    ]
    expect(validatePresetSteps(steps, options).map((issue) => issue.msg)).toEqual([
      '步骤 1：未选择步骤类型',
      '步骤 2：未选择入口',
      '步骤 3：缺少定位内容',
      '步骤 4：未选择按键',
      '步骤 5：等待秒数须为 1–10',
      '步骤 6：不支持的原语：evaluate',
    ])
  })

  it('select 拦截历史缺值及纯空白，校验成功时保留选项原值', () => {
    const empty = { entryNames: [], aliases: [] }
    expect(validatePresetSteps([{ action: 'select', params: { hint: '地区' } }], empty)).toEqual([
      { index: 0, msg: '步骤 1：缺少选项值' },
    ])
    const target = { action: 'select', params: { hint: '地区', value: ' ' } }
    expect(validatePresetSteps([target], empty)).toHaveLength(1)
    target.params.value = ' cn-east '
    expect(validatePresetSteps([target], empty)).toEqual([])
    expect(clonePresetSteps([target])[0]?.params?.value).toBe(' cn-east ')
  })

  it('find_text 允许结构化文本，空文本被拦截', () => {
    expect(validatePresetSteps([step('find_text', { hintValue: '欢迎回来' })], options)).toEqual([])
    expect(validatePresetSteps([step('find_text', { hint: '' })], options)).toEqual([
      { index: 0, msg: '步骤 1：缺少文本内容' },
    ])
  })

  it('缺失引用汇总用于 inherit 卡片提示', () => {
    expect(
      missingPresetReferences(
        [step('navigate', { entryName: 'Web端' }), step('navigate', { entryName: 'Web端' })],
        ['Web端'],
        [],
      ),
    ).toEqual([])
    expect(
      missingPresetReferences(
        [
          step('navigate', { entryName: '管理端' }),
          step('fill', { hint: '密码', mode: 'account', credentialAlias: '幽灵' }),
        ],
        ['Web端'],
        ['管理员'],
      ),
    ).toEqual(['入口「管理端」', '账号「幽灵」'])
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
