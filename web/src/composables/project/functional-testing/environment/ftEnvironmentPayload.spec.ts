import { describe, expect, it } from 'vitest'
import type { FtEnvironmentDetail, FtPresetActionDTO } from '@/types'
import {
  buildSavePayload,
  createDraftFromSource,
  createEmptyDraft,
  defaultExecParams,
  detailToDraft,
  mapServerCodeToGroup,
  presetModeText,
  validateEnvironmentForm,
} from './ftEnvironmentPayload'

const detail: FtEnvironmentDetail = {
  id: 'env-1',
  name: 'staging',
  description: '预发环境',
  isDefault: true,
  entryUrl: 'https://app.example.com',
  account: {
    username: 'admin',
    role: 'admin',
    note: '只读账号',
    passwordSet: true,
  },
  dataState: '订单表已清空',
  tips: '新建按钮在右上',
  presetMode: 'override',
  initialActions: [{ action: 'navigate', params: {} }],
  execParams: defaultExecParams(),
}

const steps: FtPresetActionDTO[] = [{ action: 'navigate', params: {} }]

describe('ftEnvironmentPayload', () => {
  it('详情转草稿只保留 passwordSet，明文密码始终为空', () => {
    const draft = detailToDraft(detail)
    expect(draft.account).toMatchObject({
      username: 'admin',
      role: 'admin',
      note: '只读账号',
      passwordSet: true,
      password: '',
    })
    expect(draft.entryUrl).toBe('https://app.example.com')
    expect(draft.presetMode).toBe('override')
    expect(draft.execParams).toEqual(defaultExecParams())
    expect(draft.initialActions).toEqual(steps)
  })

  it('新建与复制种子：名称清空、默认关闭，复制账号按新账号重填密码', () => {
    expect(createEmptyDraft().name).toBe('')
    expect(createEmptyDraft().account).toBeNull()
    const copied = createDraftFromSource(detail)
    expect(copied.name).toBe('')
    expect(copied.isDefault).toBe(false)
    expect(copied.entryUrl).toBe('https://app.example.com')
    expect(copied.account).toMatchObject({ passwordSet: false, password: '' })
    expect(copied.presetMode).toBe('override')
  })

  it('构建载荷时既有账号留空省略 password，新填密码才提交', () => {
    const draft = detailToDraft(detail)
    const payload = buildSavePayload(draft, steps)
    expect(payload.account).toEqual({
      username: 'admin',
      role: 'admin',
      note: '只读账号',
    })
    expect(payload.account).not.toHaveProperty('password')
    expect(payload.entryUrl).toBe('https://app.example.com')
    expect(payload.initialActions).toEqual(steps)
    expect(payload).not.toHaveProperty('id')

    draft.account!.password = 'secret'
    expect(buildSavePayload(draft, steps).account).toMatchObject({ password: 'secret' })
  })

  it('未配置入口与账号时显式提交空入口与 null 账号以清空', () => {
    const draft = createEmptyDraft()
    draft.name = 'staging'
    const payload = buildSavePayload(draft, steps)
    expect(payload.entryUrl).toBe('')
    expect(payload.account).toBeNull()
  })

  it('非覆盖态不带 initialActions，避免把禁用序列写成生效配置', () => {
    const draft = detailToDraft(detail)
    draft.presetMode = 'disabled'
    expect(buildSavePayload(draft, steps)).not.toHaveProperty('initialActions')
    draft.presetMode = 'inherit'
    expect(buildSavePayload(draft, steps)).not.toHaveProperty('initialActions')
  })

  it('表单校验覆盖名称、入口 URL、账号用户名与新账号密码', () => {
    const draft = detailToDraft(detail)
    draft.name = ''
    draft.entryUrl = 'ftp://x'
    draft.account = { username: '', role: '', note: '', passwordSet: false, password: '' }
    const issues = validateEnvironmentForm(draft, steps, {
      isNew: false,
      existingNames: ['staging'],
    })
    expect(issues.map((issue) => issue.msg)).toContain('环境名称必填')
    expect(issues.map((issue) => issue.msg)).toContain('入口 URL 须以 http(s):// 开头')
    expect(issues.map((issue) => issue.msg)).toContain('账号用户名必填')
    expect(issues.map((issue) => issue.msg)).toContain('1000011034 新账号「未填写用户名」密码不能为空')
  })

  it('入口与账号均为可选，空入口与无账号可通过校验', () => {
    const draft = createEmptyDraft()
    draft.name = 'staging'
    expect(
      validateEnvironmentForm(draft, [], { isNew: true, existingNames: [] }),
    ).toEqual([])
  })

  it('新建时重名被前端拦截，编辑时同名不算冲突', () => {
    const draft = detailToDraft(detail)
    const options = { isNew: true, existingNames: ['STAGING'] }
    expect(validateEnvironmentForm(draft, steps, options).map((issue) => issue.msg)).toContain(
      '1000011031 环境名称已存在',
    )
    expect(
      validateEnvironmentForm(draft, steps, { ...options, isNew: false }).map((issue) => issue.msg),
    ).not.toContain('1000011031 环境名称已存在')
  })

  it('复制后未补密码的新账号被拦截', () => {
    const copied = createDraftFromSource(detail)
    const issues = validateEnvironmentForm(copied, steps, {
      isNew: true,
      existingNames: [],
    })
    expect(issues.map((issue) => issue.msg)).toContain('1000011034 新账号「admin」密码不能为空')
  })

  it('override 态清空步骤被拦截，提示切换为不使用流程', () => {
    const draft = detailToDraft(detail)
    const issues = validateEnvironmentForm(draft, [], {
      isNew: false,
      existingNames: ['staging'],
    })
    expect(issues).toEqual([
      {
        group: 'preset',
        msg: '使用本环境自己的流程时至少需要 1 个步骤；如需清空请选择「不使用初始化流程」',
        stepIndex: -1,
      },
    ])
  })

  it('账号模式步骤在未配置账号时被拦截，配置后通过', () => {
    const accountStep: FtPresetActionDTO[] = [
      { action: 'fill', params: { hintType: 'placeholder', hintValue: '密码', mode: 'account' } },
    ]
    const draft = detailToDraft(detail)
    expect(validateEnvironmentForm(draft, accountStep, { isNew: false, existingNames: [] })).toEqual([])

    draft.account = null
    expect(
      validateEnvironmentForm(draft, accountStep, { isNew: false, existingNames: [] }).map(
        (issue) => issue.msg,
      ),
    ).toContain('步骤 1：本环境未配置测试账号')
  })

  it('服务端错误码定位到分组，废弃错误码不再映射', () => {
    expect(mapServerCodeToGroup(1000011031, '')).toBe('basic')
    expect(mapServerCodeToGroup(1000011032, '')).toBe('entries')
    expect(mapServerCodeToGroup(1000011033, '')).toBe('preset')
    expect(mapServerCodeToGroup(1000011034, '')).toBe('accounts')
    expect(mapServerCodeToGroup(1000011046, '账号别名重复')).toBeUndefined()
    expect(mapServerCodeToGroup(1000011047, '入口名称重复')).toBeUndefined()
    expect(mapServerCodeToGroup(500, '')).toBeUndefined()
  })

  it('三态列表文案与详设一致', () => {
    expect(presetModeText('inherit')).toBe('项目默认')
    expect(presetModeText('override')).toBe('已覆盖')
    expect(presetModeText('disabled')).toBe('已禁用')
  })
})
