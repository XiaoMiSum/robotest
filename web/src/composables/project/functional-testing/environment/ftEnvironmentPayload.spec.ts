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
  entryUrls: [{ name: 'Web端', url: 'https://app.example.com' }],
  accounts: [
    {
      username: 'admin',
      alias: '管理员',
      role: 'admin',
      note: '只读账号',
      passwordSet: true,
    },
  ],
  dataState: '订单表已清空',
  tips: '新建按钮在右上',
  presetMode: 'override',
  initialActions: [{ action: 'navigate', params: { entryName: 'Web端' } }],
  execParams: defaultExecParams(),
}

const steps: FtPresetActionDTO[] = [{ action: 'navigate', params: { entryName: 'Web端' } }]

describe('ftEnvironmentPayload', () => {
  it('详情转草稿只保留 passwordSet，明文密码始终为空', () => {
    const draft = detailToDraft(detail)
    expect(draft.accounts[0]).toMatchObject({ alias: '管理员', passwordSet: true, password: '' })
    expect(draft.presetMode).toBe('override')
    expect(draft.execParams).toEqual(defaultExecParams())
    expect(draft.initialActions).toEqual(steps)
  })

  it('新建与复制种子：名称清空、默认关闭，复制账号按新账号重填密码', () => {
    expect(createEmptyDraft().name).toBe('')
    const copied = createDraftFromSource(detail)
    expect(copied.name).toBe('')
    expect(copied.isDefault).toBe(false)
    expect(copied.entryUrls).toEqual(detail.entryUrls)
    expect(copied.accounts[0]).toMatchObject({ alias: '管理员', passwordSet: false, password: '' })
    expect(copied.presetMode).toBe('override')
  })

  it('构建载荷时既有账号留空省略 password，新账号带明文密码', () => {
    const draft = detailToDraft(detail)
    draft.accounts.push({
      username: 'tester',
      alias: '测试员',
      role: 'tester',
      note: '',
      passwordSet: false,
      password: 'secret',
    })
    const payload = buildSavePayload(draft, steps)
    expect(payload.accounts[0]).toEqual({
      username: 'admin',
      alias: '管理员',
      role: 'admin',
      note: '只读账号',
    })
    expect(payload.accounts[1]).toMatchObject({ alias: '测试员', password: 'secret' })
    expect(payload.accounts[0]).not.toHaveProperty('password')
    expect(payload.initialActions).toEqual(steps)
    expect(payload).not.toHaveProperty('id')
  })

  it('非覆盖态不带 initialActions，避免把禁用序列写成生效配置', () => {
    const draft = detailToDraft(detail)
    draft.presetMode = 'disabled'
    expect(buildSavePayload(draft, steps)).not.toHaveProperty('initialActions')
    draft.presetMode = 'inherit'
    expect(buildSavePayload(draft, steps)).not.toHaveProperty('initialActions')
  })

  it('表单校验覆盖名称、URL、密码、重复别名与环境级步骤', () => {
    const draft = detailToDraft(detail)
    draft.name = ''
    draft.entryUrls.push({ name: 'Web端', url: 'ftp://x' })
    draft.accounts[0].alias = ''
    const issues = validateEnvironmentForm(draft, steps, {
      isNew: false,
      existingNames: ['staging'],
      entryNames: ['Web端'],
      aliases: ['管理员'],
    })
    expect(issues.map((issue) => issue.msg)).toContain('环境名称必填')
    expect(issues.map((issue) => issue.msg)).toContain('1000011032 入口 URL 不合法（须 http(s)）：ftp://x')
    expect(issues.map((issue) => issue.msg)).toContain('账号 1：别名必填')
  })

  it('新建时重名被前端拦截，编辑时同名不算冲突', () => {
    const draft = detailToDraft(detail)
    const options = {
      isNew: true,
      existingNames: ['STAGING'],
      entryNames: ['Web端'],
      aliases: ['管理员'],
    }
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
      entryNames: ['Web端'],
      aliases: ['管理员'],
    })
    expect(issues.map((issue) => issue.msg)).toContain('1000011034 新账号「管理员」密码不能为空')
  })

  it('overrides 态清空步骤被拦截，提示切换为不使用流程', () => {
    const draft = detailToDraft(detail)
    const issues = validateEnvironmentForm(draft, [], {
      isNew: false,
      existingNames: ['staging'],
      entryNames: ['Web端'],
      aliases: ['管理员'],
    })
    expect(issues).toEqual([
      {
        group: 'preset',
        msg: '使用本环境自己的流程时至少需要 1 个步骤；如需清空请选择「不使用初始化流程」',
        stepIndex: -1,
      },
    ])
  })

  it('服务端错误码定位到分组，别名重复归账号分组', () => {
    expect(mapServerCodeToGroup(1000011031, '')).toBe('basic')
    expect(mapServerCodeToGroup(1000011032, '')).toBe('entries')
    expect(mapServerCodeToGroup(1000011033, '')).toBe('preset')
    expect(mapServerCodeToGroup(1000011034, '')).toBe('accounts')
    expect(mapServerCodeToGroup(1000011046, '账号别名重复')).toBe('accounts')
    expect(mapServerCodeToGroup(1000011046, '入口名称重复')).toBe('entries')
    expect(mapServerCodeToGroup(500, '')).toBeUndefined()
  })

  it('三态列表文案与详设一致', () => {
    expect(presetModeText('inherit')).toBe('项目默认')
    expect(presetModeText('override')).toBe('已覆盖')
    expect(presetModeText('disabled')).toBe('已禁用')
  })
})
