/** 将日期时间中的空格分隔统一为 ISO `T` 分隔，避免不同解析器产生差异。 */
function normalizeDateTime(value: string): string {
  return value.includes('T') || !value.includes(' ') ? value : value.replace(' ', 'T')
}

/**
 * 解析后端 UTC 时间字符串为 Date。
 * 后端返回的是 UTC 时间但无时区标识（如 `2026-07-29T02:00:00`），
 * 直接 new Date() 会被 JS 误解析为本地时间，因此无时区标识时补 `Z` 按 UTC 解析。
 */
function parseUtc(value: string): Date {
  const normalized = normalizeDateTime(value)
  const timePart = normalized.indexOf('T') >= 0 ? normalized.slice(normalized.indexOf('T') + 1) : ''
  const hasZone = /(?:Z|[+-]\d{2}:?\d{2})$/i.test(timePart)
  return new Date(timePart && !hasZone ? `${normalized}Z` : normalized)
}

/** 解析 UTC API 时间，供排序、比较和倒计时复用统一解析规则。 */
export function parseDateTime(value?: string | null): Date | null {
  if (!value) return null
  const date = parseUtc(value)
  return Number.isNaN(date.getTime()) ? null : date
}

/** 业务本地时间不能套用 UTC 解析，否则用户选择的时间会发生时区偏移。 */
function parseLocalDateTime(value: string): Date {
  return new Date(normalizeDateTime(value))
}

/** 将后端 UTC 时间字符串按本地时区格式化为 `YYYY-MM-DD HH:mm`，空值返回占位符 */
export function formatDateTime(value?: string | null): string {
  if (!value) return '-'
  const date = parseUtc(value)
  if (Number.isNaN(date.getTime())) return '-'
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

/** 同 formatDateTime，但精确到秒（`YYYY-MM-DD HH:mm:ss`），用于需要区分同分钟先后的场景 */
export function formatDateTimeSeconds(value?: string | null): string {
  if (!value) return '-'
  const date = parseUtc(value)
  if (Number.isNaN(date.getTime())) return '-'
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

/** 展示用户选择的业务本地时间；无时区字符串按本地钟面解释。 */
export function formatLocalDateTime(value?: string | null): string {
  if (!value) return '-'
  const date = parseLocalDateTime(value)
  if (Number.isNaN(date.getTime())) return '-'
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

/**
 * 回填 date-picker 的本地墙钟值 `YYYY-MM-DDTHH:mm:ss`，空值返回空串。
 * 服务端返回 UTC 瞬时值，而 picker 以无时区墙钟提交（00-spec 01-api.md §4.3，服务端持久化适配层只换算一次）；
 * 直接回填 UTC 串会被按本地钟面显示成前一天。
 */
export function formatPickerDateTime(value?: string | null): string {
  const date = parseDateTime(value)
  if (!date) return ''
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

/** 仅格式化日期部分 `YYYY-MM-DD`，同样按本地时区输出 */
export function formatDate(value?: string | null): string {
  if (!value) return '-'
  const date = parseUtc(value)
  if (Number.isNaN(date.getTime())) return '-'
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

/** 省略年份的紧凑格式 `MM-dd HH:mm`，用于列表等窄列场景，同样按本地时区输出 */
export function formatShortDateTime(value?: string | null): string {
  if (!value) return '-'
  const date = parseUtc(value)
  if (Number.isNaN(date.getTime())) return '-'
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

/** 仅保留数值部分，供相对时间复用 */
function diffParts(ms: number): { days: number; hours: number; minutes: number } {
  return {
    days: Math.floor(ms / 86_400_000),
    hours: Math.floor(ms / 3_600_000),
    minutes: Math.floor(ms / 60_000),
  }
}

/**
 * 相对时间展示：同一入口按与当前时刻的差值分档，禁止页面自行拼接。
 * 超过 7 天或时间在未来（时钟偏移/脏数据）时回落绝对时间，避免产生误导性"前"文案。
 */
/** 执行端心跳按秒级刷新，单独提供秒/分钟分档，避免复用分钟级通用文案。 */
export function formatHeartbeatAge(value?: string | null, now: Date = new Date()): string {
  if (!value) return '-'
  const date = parseUtc(value)
  if (Number.isNaN(date.getTime())) return '-'
  const diff = now.getTime() - date.getTime()
  if (diff < 0 || diff >= 7 * 86_400_000) return formatDateTime(value)
  if (diff < 60_000) return `${Math.floor(diff / 1000)} 秒前`
  return formatRelativeTime(value, now)
}

export function formatRelativeTime(
  value?: string | null,
  now: Date = new Date(),
): string {
  if (!value) return '-'
  const date = parseUtc(value)
  if (Number.isNaN(date.getTime())) return '-'
  const diff = now.getTime() - date.getTime()
  if (diff < 0 || diff >= 7 * 86_400_000) return formatDateTime(value)
  if (diff < 60_000) return '刚刚'
  const { days, hours, minutes } = diffParts(diff)
  if (hours < 1) return `${minutes} 分钟前`
  if (days < 1) return `${hours} 小时前`
  return `${days} 天前`
}

/** ID 缩略展示：前 4 + `...` + 后 4，长度不足 8 时原样返回 */
export function formatShortId(value?: string | null): string {
  if (!value) return '-'
  if (value.length <= 8) return value
  return `${value.slice(0, 4)}...${value.slice(-4)}`
}

/** 文本缩略展示：超过 max 个字符时截断并追加省略号，用于列表窄列场景 */
export function truncateText(value: string | null | undefined, max: number): string {
  if (!value) return '-'
  if (value.length <= max) return value
  return `${value.slice(0, max)}…`
}

/** 文件大小人性化展示：B 起步逐级换算 KB / MB / GB（保留 1 位小数） */
export function formatFileSize(bytes: number | null | undefined): string {
  if (bytes == null || bytes < 0) return '-'
  if (bytes < 1024) return `${bytes} B`
  const units = ['KB', 'MB', 'GB', 'TB']
  let value = bytes
  let unitIndex = -1
  while (value >= 1024 && unitIndex < units.length - 1) {
    value /= 1024
    unitIndex += 1
  }
  return `${value.toFixed(1)} ${units[unitIndex]}`
}
