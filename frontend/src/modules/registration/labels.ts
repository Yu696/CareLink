export const relationTypeLabels: Record<string, string> = {
  SELF: '本人', PARENT: '父母', CHILD: '子女', SPOUSE: '配偶', OTHER: '其他',
}

export const relationStatusLabels: Record<string, string> = {
  PENDING: '待核验', ACTIVE: '有效', REVOKED: '已解除',
}

export const genderLabels: Record<string, string> = {
  MALE: '男', FEMALE: '女', UNKNOWN: '未知',
}

export const insuranceLabels: Record<string, string> = {
  EMPLOYEE_MI: '职工医保', RESIDENT_MI: '居民医保', SELF_PAY: '自费',
  COMMERCIAL: '商业保险', CROSS_PROVINCE: '异地医保',
}

export const orderStatusLabels: Record<string, string> = {
  PENDING_PAYMENT: '待缴费', RESERVED: '预约成功', CHECKED_IN: '已签到',
  VISITED: '已完成', CANCELLED: '已取消', SUSPENDED_CANCELLED: '停诊取消', NO_SHOW: '爽约',
}

export const payStatusLabels: Record<string, string> = {
  UNPAID: '未缴费', PAID: '已缴费', REFUNDED: '已退款',
}

export const waitlistTypeLabels: Record<string, string> = {
  WAIT_FOR_RELEASE: '候补', ADD_SLOT: '加号',
}

export const waitlistStatusLabels: Record<string, string> = {
  QUEUING: '排队中', NOTIFIED: '待确认', CONVERTED: '已转单',
  CANCELLED: '已取消', EXPIRED: '已过期', REJECTED: '已拒绝',
}

export const sourceLabels: Record<string, string> = {
  ONLINE: '线上普通挂号', AI_TRIAGE: 'AI 导诊推荐',
}

export function label(map: Record<string, string>, key?: string | null) {
  return key ? (map[key] || key) : '—'
}

export function shanghaiDate(date = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Shanghai' }).format(date)
}

export function formatTime(value?: string | null): string {
  if (!value) return '—'
  return new Date(value).toLocaleTimeString('zh-CN', {
    timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', hour12: false,
  })
}

export function formatDateTime(value?: string | null): string {
  if (!value) return '—'
  return new Date(value).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' })
}

export function timeRange(start?: string | null, end?: string | null): string {
  if (!start) return '—'
  return formatTime(start) + '–' + formatTime(end)
}

export function money(value?: number | string | null): string {
  const amount = Number(value ?? 0)
  return '¥' + amount.toFixed(2)
}

export function shortId(value?: string | null): string {
  if (!value) return '—'
  return value.length > 8 ? '…' + value.slice(-6) : value
}

export function canCancelOrder(status: string, startTime: string): boolean {
  return ['PENDING_PAYMENT', 'RESERVED'].includes(status) && new Date(startTime).getTime() > Date.now()
}

/** 患者本人自助签到：仅 RESERVED、就诊当日、本人挂号单（代办不算）。 */
export function canCheckInOrder(status: string, visitDate: string, patientId: string, selfPatientIds: string[]): boolean {
  return status === 'RESERVED' && visitDate === shanghaiDate() && selfPatientIds.includes(patientId)
}
