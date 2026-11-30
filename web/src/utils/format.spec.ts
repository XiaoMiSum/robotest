import { describe, expect, it, vi } from 'vitest'
import {
  formatDate,
  formatDateTime,
  formatDateTimeSeconds,
  formatHeartbeatAge,
  parseDateTime,
  formatLocalDateTime,
  formatRelativeTime,
  formatShortDateTime,
  formatShortId,
  truncateText,
} from './format'

const pad = (n: number): string => String(n).padStart(2, '0')

/** 由 UTC 时间分量构造 Date，再按本地时区拼期望值，与被测实现的字符串解析路径相互独立 */
function expectedLocal(y: number, mo: number, d: number, h: number, mi: number): string {
  const date = new Date(Date.UTC(y, mo - 1, d, h, mi))
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

/** 同 expectedLocal，但拼接结果带秒，供 formatDateTimeSeconds 使用 */
function expectedLocalSeconds(y: number, mo: number, d: number, h: number, mi: number, s: number): string {
  const date = new Date(Date.UTC(y, mo - 1, d, h, mi, s))
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

describe('formatDateTime UTC 转本地时区', () => {
  it('无时区标识的后端字符串按 UTC 解析后转为本地时间', () => {
    expect(formatDateTime('2026-01-15T08:30:00')).toBe(expectedLocal(2026, 1, 15, 8, 30))
  })

  it('无时区标识与显式 Z 后缀结果一致', () => {
    expect(formatDateTime('2026-07-29T02:00:00')).toBe(formatDateTime('2026-07-29T02:00:00Z'))
  })

  it('带毫秒的无时区字符串同样按 UTC 解析', () => {
    expect(formatDateTime('2026-07-29T02:00:00.123')).toBe(formatDateTime('2026-07-29T02:00:00Z'))
  })

  it('带显式偏移的字符串不重复补 Z', () => {
    expect(formatDateTime('2026-07-29T10:00:00+08:00')).toBe(expectedLocal(2026, 7, 29, 2, 0))
  })

  it('空值与非法值返回占位符', () => {
    expect(formatDateTime(null)).toBe('-')
    expect(formatDateTime(undefined)).toBe('-')
    expect(formatDateTime('')).toBe('-')
    expect(formatDateTime('not-a-date')).toBe('-')
  })
})

describe('formatDateTimeSeconds UTC 转本地时区（精确到秒）', () => {
  it('无时区标识的后端字符串按 UTC 解析并保留秒', () => {
    expect(formatDateTimeSeconds('2026-01-15T08:30:07')).toBe(expectedLocalSeconds(2026, 1, 15, 8, 30, 7))
  })

  it('带显式偏移的字符串不重复补 Z', () => {
    expect(formatDateTimeSeconds('2026-07-29T10:00:00+08:00')).toBe(expectedLocalSeconds(2026, 7, 29, 2, 0, 0))
  })

  it('空值与非法值返回占位符', () => {
    expect(formatDateTimeSeconds(null)).toBe('-')
    expect(formatDateTimeSeconds('not-a-date')).toBe('-')
  })
})

describe('parseDateTime UTC 解析', () => {
  it('解析带 Z 的 UTC 时间', () => {
    expect(parseDateTime('2026-01-15T08:30:00Z')?.toISOString()).toBe('2026-01-15T08:30:00.000Z')
  })

  it('兼容无时区字符串并按 UTC 解析', () => {
    expect(parseDateTime('2026-01-15T08:30:00')?.toISOString()).toBe('2026-01-15T08:30:00.000Z')
  })

  it('空值和非法值返回 null', () => {
    expect(parseDateTime(null)).toBeNull()
    expect(parseDateTime('not-a-date')).toBeNull()
  })
})

describe('formatLocalDateTime 业务本地时间', () => {
  it('无时区字符串按本地钟面展示，不做 UTC 转换', () => {
    expect(formatLocalDateTime('2026-09-25T00:00:00')).toBe('2026-09-25 00:00')
  })

  it('带 Z 的历史值仍按真实时刻转换到本地时区', () => {
    const value = '2026-09-24T16:00:00.000Z'
    const date = new Date(value)
    const expected = `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`

    expect(formatLocalDateTime(value)).toBe(expected)
  })

  it('空值与非法值返回占位符', () => {
    expect(formatLocalDateTime(null)).toBe('-')
    expect(formatLocalDateTime(undefined)).toBe('-')
    expect(formatLocalDateTime('')).toBe('-')
    expect(formatLocalDateTime('not-a-date')).toBe('-')
  })
})

describe('formatDate UTC 转本地时区', () => {
  it('无时区标识的后端字符串按 UTC 解析后输出本地日期', () => {
    expect(formatDate('2026-01-15T08:30:00')).toBe(expectedLocal(2026, 1, 15, 8, 30).slice(0, 10))
  })

  it('空值与非法值返回占位符', () => {
    expect(formatDate(null)).toBe('-')
    expect(formatDate(undefined)).toBe('-')
    expect(formatDate('not-a-date')).toBe('-')
  })
})

describe('formatShortDateTime UTC 转本地时区', () => {
  it('无时区标识的后端字符串按 UTC 解析后输出省略年份的本地时间', () => {
    expect(formatShortDateTime('2026-01-15T08:30:00')).toBe(expectedLocal(2026, 1, 15, 8, 30).slice(5))
  })

  it('无时区标识与显式 Z 后缀结果一致', () => {
    expect(formatShortDateTime('2026-07-29T02:00:00')).toBe(formatShortDateTime('2026-07-29T02:00:00Z'))
  })

  it('空值与非法值返回占位符', () => {
    expect(formatShortDateTime(null)).toBe('-')
    expect(formatShortDateTime(undefined)).toBe('-')
    expect(formatShortDateTime('not-a-date')).toBe('-')
  })
})

describe('formatShortId ID 缩略', () => {
  it('长 ID 输出前 4 + ... + 后 4', () => {
    expect(formatShortId('01234567-89ab-cdef-0123-456789abcdef')).toBe('0123...cdef')
  })

  it('长度不足 8 时原样返回', () => {
    expect(formatShortId('abcd1234')).toBe('abcd1234')
    expect(formatShortId('abc')).toBe('abc')
  })

  it('空值返回占位符', () => {
    expect(formatShortId(null)).toBe('-')
    expect(formatShortId(undefined)).toBe('-')
    expect(formatShortId('')).toBe('-')
  })
})

describe('formatRelativeTime 相对时间', () => {
  const now = new Date('2026-09-24T12:00:00Z')

  it('一分钟内输出刚刚', () => {
    expect(formatRelativeTime('2026-09-24T11:59:30Z', now)).toBe('刚刚')
  })

  it('一小时内输出分钟前', () => {
    expect(formatRelativeTime('2026-09-24T11:30:00Z', now)).toBe('30 分钟前')
  })

  it('一天内输出小时前', () => {
    expect(formatRelativeTime('2026-09-24T04:00:00Z', now)).toBe('8 小时前')
  })

  it('七天内输出天前', () => {
    expect(formatRelativeTime('2026-09-22T12:00:00Z', now)).toBe('2 天前')
  })

  it('超过七天回落绝对时间', () => {
    expect(formatRelativeTime('2026-09-01T12:00:00Z', now)).toBe(formatDateTime('2026-09-01T12:00:00Z'))
  })

  it('未来时间回落绝对时间，避免误导性文案', () => {
    expect(formatRelativeTime('2026-09-24T13:00:00Z', now)).toBe(formatDateTime('2026-09-24T13:00:00Z'))
  })

  it('无时区输入按 UTC 解析后同样分档', () => {
    expect(formatRelativeTime('2026-09-24 11:30:00', now)).toBe('30 分钟前')
  })

  it('空值与非法值返回占位符', () => {
    expect(formatRelativeTime(null, now)).toBe('-')
    expect(formatRelativeTime(undefined, now)).toBe('-')
    expect(formatRelativeTime('not-a-date', now)).toBe('-')
  })
})

describe('formatHeartbeatAge 执行端心跳', () => {
  const now = new Date('2026-11-30T12:00:00Z')

  it('一分钟内按秒展示', () => {
    expect(formatHeartbeatAge('2026-11-30T11:59:57Z', now)).toBe('3 秒前')
  })

  it('超过一分钟复用通用相对时间', () => {
    expect(formatHeartbeatAge('2026-11-30T11:43:00Z', now)).toBe('17 分钟前')
  })

  it('未来与非法值回落既有口径', () => {
    expect(formatHeartbeatAge('2026-11-30T13:00:00Z', now)).toBe(formatDateTime('2026-11-30T13:00:00Z'))
    expect(formatHeartbeatAge('not-a-date', now)).toBe('-')
  })
})

describe('浏览器时区变化', () => {
  it('同一 UTC 输入在不同时区输出对应本地时间', () => {
    try {
      vi.stubEnv('TZ', 'Asia/Shanghai')
      expect(formatDateTime('2026-09-24T12:00:00Z')).toBe('2026-09-24 20:00')

      vi.stubEnv('TZ', 'America/New_York')
      expect(formatDateTime('2026-09-24T12:00:00Z')).toBe('2026-09-24 08:00')
    } finally {
      vi.unstubAllEnvs()
    }
  })

  it('相对时间分档不受时区影响', () => {
    try {
      const now = new Date('2026-09-24T12:00:00Z')
      vi.stubEnv('TZ', 'Asia/Shanghai')
      const shanghai = formatRelativeTime('2026-09-24T04:00:00Z', now)
      vi.stubEnv('TZ', 'America/New_York')
      const newYork = formatRelativeTime('2026-09-24T04:00:00Z', now)
      expect(shanghai).toBe('8 小时前')
      expect(newYork).toBe('8 小时前')
    } finally {
      vi.unstubAllEnvs()
    }
  })
})

describe('truncateText 文本缩略', () => {
  it('超过上限时截断并追加省略号', () => {
    expect(truncateText('这是一个超过十三个字符的缺陷标题文本', 13)).toBe('这是一个超过十三个字符的缺…')
  })

  it('恰好等于上限时原样返回', () => {
    expect(truncateText('a'.repeat(13), 13)).toBe('a'.repeat(13))
  })

  it('未超过上限时原样返回', () => {
    expect(truncateText('短标题', 13)).toBe('短标题')
  })

  it('空值返回占位符', () => {
    expect(truncateText(null, 13)).toBe('-')
    expect(truncateText(undefined, 13)).toBe('-')
    expect(truncateText('', 13)).toBe('-')
  })
})
