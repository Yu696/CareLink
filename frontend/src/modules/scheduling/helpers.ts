/** 排班模块通用格式化、ISO 周计算与状态文案。 */
import type {
  EnableStatus,
  ImportStatus,
  RuleParseStatus,
  ScheduleStatus,
  ScheduleTaskStatus,
  SlotStatus,
  WeekPlanSourceType,
  WeekPlanStatus,
} from './types'

export const WEEKDAYS = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']

const ISO_WEEK_RE = /^(\d{4})-W(0[1-9]|[1-4]\d|5[0-3])$/

function pad2(n: number): string {
  return String(n).padStart(2, '0')
}

function utcDate(year: number, monthIndex: number, day: number): Date {
  return new Date(Date.UTC(year, monthIndex, day))
}

function formatUtcDate(d: Date): string {
  return `${d.getUTCFullYear()}-${pad2(d.getUTCMonth() + 1)}-${pad2(d.getUTCDate())}`
}

/** UTC 日期（零点）→ ISO 周代码 YYYY-Www。 */
function isoWeekCodeOfUtcDate(d: Date): string {
  const t = utcDate(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate())
  const day = t.getUTCDay() || 7
  t.setUTCDate(t.getUTCDate() + 4 - day)
  const year = t.getUTCFullYear()
  const yearStart = utcDate(year, 0, 1)
  const week = Math.ceil(((t.getTime() - yearStart.getTime()) / 86400000 + 1) / 7)
  return `${year}-W${pad2(week)}`
}

/** 当前浏览器本地日期所在 ISO 周代码（如 2027-W08）。 */
export function currentIsoWeekCode(now: Date = new Date()): string {
  return isoWeekCodeOfUtcDate(utcDate(now.getFullYear(), now.getMonth(), now.getDate()))
}

/** 今天（本地日期 YYYY-MM-DD）。 */
export function todayLocal(now: Date = new Date()): string {
  return `${now.getFullYear()}-${pad2(now.getMonth() + 1)}-${pad2(now.getDate())}`
}

export function isIsoWeekCode(code: unknown): code is string {
  if (typeof code !== 'string') return false
  const m = ISO_WEEK_RE.exec(code)
  if (!m) return false
  return isoWeekMonday(code) !== null
}

/** ISO 周代码 → 该周周一（UTC 零点 Date）；无效返回 null。 */
export function isoWeekMonday(weekCode: string): Date | null {
  const m = ISO_WEEK_RE.exec(weekCode)
  if (!m) return null
  const year = Number(m[1])
  const week = Number(m[2])
  const jan4 = utcDate(year, 0, 4)
  const dow = jan4.getUTCDay() || 7
  const monday = utcDate(year, 0, 4 - (dow - 1) + (week - 1) * 7)
  // 校验该周确实属于该 ISO 年
  if (isoWeekCodeOfUtcDate(monday) !== weekCode) return null
  return monday
}

export interface WeekDayInfo {
  date: string
  weekday: string
  day: number
  month: number
}

/** 给定 ISO 周 → 周一至周日 7 天。 */
export function isoWeekDays(weekCode: string): WeekDayInfo[] {
  const monday = isoWeekMonday(weekCode)
  if (!monday) return []
  return Array.from({ length: 7 }, (_, i) => {
    const d = utcDate(monday.getUTCFullYear(), monday.getUTCMonth(), monday.getUTCDate() + i)
    return {
      date: formatUtcDate(d),
      weekday: WEEKDAYS[d.getUTCDay()],
      day: d.getUTCDate(),
      month: d.getUTCMonth() + 1,
    }
  })
}

/** 周代码加减周数。 */
export function shiftIsoWeek(weekCode: string, deltaWeeks: number): string {
  const monday = isoWeekMonday(weekCode)
  if (!monday) return weekCode
  const next = utcDate(monday.getUTCFullYear(), monday.getUTCMonth(), monday.getUTCDate() + deltaWeeks * 7)
  return isoWeekCodeOfUtcDate(next)
}

/** 2027-W08 → "2027-W08 · 2月22日至2月28日"。 */
export function isoWeekLabel(weekCode: string): string {
  const days = isoWeekDays(weekCode)
  if (!days.length) return weekCode
  const a = days[0]
  const b = days[6]
  const tail =
    a.month === b.month
      ? `${a.month}月${a.day}日至${b.day}日`
      : `${a.month}月${a.day}日至${b.month}月${b.day}日`
  return `${weekCode} · ${tail}`
}

/** "2027-02-22" → "2月22日 周一"。 */
export function formatDateWeekday(dateStr: string | null | undefined): string {
  if (!dateStr) return '—'
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(dateStr)
  if (!m) return dateStr
  const d = utcDate(Number(m[1]), Number(m[2]) - 1, Number(m[3]))
  return `${d.getUTCMonth() + 1}月${d.getUTCDate()}日 ${WEEKDAYS[d.getUTCDay()]}`
}

/** "2027-02-22" → "2月22日"。 */
export function formatMonthDay(dateStr: string | null | undefined): string {
  if (!dateStr) return '—'
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(dateStr)
  if (!m) return dateStr
  return `${Number(m[2])}月${Number(m[3])}日`
}

/** "2027-02-22" → "2027年2月22日"。 */
export function formatDateFull(dateStr: string | null | undefined): string {
  if (!dateStr) return '—'
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(dateStr)
  if (!m) return dateStr
  return `${m[1]}年${Number(m[2])}月${Number(m[3])}日`
}

/** UTC 日期加减天数。 */
export function addDays(dateStr: string, n: number): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateStr)
  if (!m) return dateStr
  const d = utcDate(Number(m[1]), Number(m[2]) - 1, Number(m[3]) + n)
  return formatUtcDate(d)
}

const shanghaiTime = new Intl.DateTimeFormat('en-GB', {
  timeZone: 'Asia/Shanghai',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
})

/** Instant（ISO 字符串）→ 医院时区（Asia/Shanghai）HH:mm。 */
export function formatShanghaiTime(instant: string | null | undefined): string {
  if (!instant) return '--:--'
  const d = new Date(instant)
  if (Number.isNaN(d.getTime())) return '--:--'
  return shanghaiTime.format(d)
}

/** 金额格式化：¥15.00。 */
export function formatFee(fee: number | string | null | undefined): string {
  const n = Number(fee ?? 0)
  if (!Number.isFinite(n)) return '¥0.00'
  return '¥' + n.toFixed(2)
}

/** "08:00:00" → "08:00"。 */
export function hhmm(time: string | null | undefined): string {
  if (!time) return '--:--'
  return time.slice(0, 5)
}

/** HH:mm(:ss) → 分钟数。 */
export function timeToMinutes(time: string): number {
  const [h, m] = time.split(':')
  return Number(h) * 60 + Number(m || 0)
}

/** 班次模板时长（分钟），考虑跨日。 */
export function shiftMinutes(shift: { startTime: string; endTime: string; crossDay: boolean }): number {
  const start = timeToMinutes(shift.startTime)
  let end = timeToMinutes(shift.endTime)
  if (shift.crossDay) end += 1440
  return end - start
}

export function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(2)} MB`
}

/* ------------------------------ 状态文案与色调 ------------------------------ */

export type Tone = 'green' | 'warn' | 'gray' | 'blue' | 'red'

export interface StatusMeta {
  label: string
  tone: Tone
}

export function enableMeta(status: EnableStatus | string | null | undefined): StatusMeta {
  return status === 'DISABLED' ? { label: '停用', tone: 'gray' } : { label: '启用', tone: 'green' }
}

export function planStatusMeta(status: WeekPlanStatus | string | null | undefined): StatusMeta {
  switch (status) {
    case 'DRAFT':
      return { label: '草稿', tone: 'warn' }
    case 'PUBLISHED':
      return { label: '已发布', tone: 'green' }
    case 'CANCELLED':
      return { label: '已下架', tone: 'gray' }
    default:
      return { label: String(status ?? '未知'), tone: 'gray' }
  }
}

export function sourceMeta(source: WeekPlanSourceType | string | null | undefined): StatusMeta {
  switch (source) {
    case 'RULE':
      return { label: '规则生成', tone: 'blue' }
    case 'IMPORT':
      return { label: '文件导入', tone: 'blue' }
    case 'MANUAL':
    default:
      return { label: '手工排班', tone: 'gray' }
  }
}

export function scheduleStatusMeta(status: ScheduleStatus | string | null | undefined): StatusMeta {
  switch (status) {
    case 'DRAFT':
      return { label: '草稿', tone: 'warn' }
    case 'PUBLISHED':
      return { label: '已发布', tone: 'green' }
    case 'SUSPENDED':
      return { label: '已停诊', tone: 'red' }
    case 'CANCELLED':
      return { label: '已取消', tone: 'gray' }
    case 'FINISHED':
      return { label: '已完成', tone: 'blue' }
    default:
      return { label: String(status ?? '未知'), tone: 'gray' }
  }
}

export function slotStatusMeta(status: SlotStatus | string | null | undefined): StatusMeta {
  switch (status) {
    case 'OPEN':
      return { label: '开放预约', tone: 'green' }
    case 'STOPPED':
      return { label: '已停约', tone: 'warn' }
    case 'CANCELLED':
      return { label: '已取消', tone: 'gray' }
    default:
      return { label: String(status ?? '未知'), tone: 'gray' }
  }
}

export function parseStatusMeta(status: RuleParseStatus | string | null | undefined): StatusMeta {
  switch (status) {
    case 'PENDING':
      return { label: '待解析', tone: 'gray' }
    case 'SUCCESS':
      return { label: '解析成功', tone: 'green' }
    case 'FAILED':
      return { label: '解析失败', tone: 'red' }
    default:
      return { label: String(status ?? '未知'), tone: 'gray' }
  }
}

export function taskStatusMeta(status: ScheduleTaskStatus | string | null | undefined): StatusMeta {
  switch (status) {
    case 'PENDING':
      return { label: '排队中', tone: 'warn' }
    case 'RUNNING':
      return { label: '生成中', tone: 'blue' }
    case 'SUCCESS':
      return { label: '生成完成', tone: 'green' }
    case 'FAILED':
      return { label: '生成失败', tone: 'red' }
    default:
      return { label: String(status ?? '未知'), tone: 'gray' }
  }
}

export function importStatusMeta(status: ImportStatus | string | null | undefined): StatusMeta {
  switch (status) {
    case 'UPLOADED':
      return { label: '已上传', tone: 'blue' }
    case 'PARSING':
      return { label: '校验中', tone: 'warn' }
    case 'VALID':
      return { label: '校验通过', tone: 'green' }
    case 'INVALID':
      return { label: '校验未通过', tone: 'red' }
    case 'COMMITTED':
      return { label: '已导入', tone: 'green' }
    case 'FAILED':
      return { label: '导入失败', tone: 'red' }
    default:
      return { label: String(status ?? '未知'), tone: 'gray' }
  }
}

/** Express 式错误消息提取。 */
export function errorMessage(error: unknown): string {
  if (error instanceof Error && error.message) return error.message
  if (typeof error === 'string' && error) return error
  return '操作未成功，请稍后重试'
}

/** 解析周计划发布冲突错误里的 scheduleId / conflictScheduleId，用于定位到日期与班次。 */
export function conflictIdsFrom(error: unknown): string[] {
  const data = (error as { data?: unknown } | null)?.data
  if (!data || typeof data !== 'object') return []
  const record = data as Record<string, unknown>
  const ids: string[] = []
  for (const key of ['scheduleId', 'conflictScheduleId']) {
    const v = record[key]
    if (typeof v === 'string' || typeof v === 'number') ids.push(String(v))
  }
  return Array.from(new Set(ids))
}
