/**
 * 排班模块接口封装（余组前端分工 · 杨）。
 * 复用 shared/api.ts 的 http 实例（/api/v1 前缀、登录态注入），模块内统一处理：
 * - 业务码 200 与 202（S021 异步受理）；
 * - 保留业务错误码 code、data、traceId（供冲突定位、导入逐行错误、价格复核提示使用）；
 * - 文件上传 FormData、模板下载二进制、AI 解析 / 上传 / 导入的独立超时。
 * 共享 api.ts 后续由余统一升级请求行为时，本文件只需保持导出签名不变。
 */
import { http, tokenKey, expireSession } from '../../api'
import type {
  ClinicRoom,
  DepartmentView,
  DoctorView,
  EnableStatus,
  GenerateRequest,
  GenerationTask,
  ImportRecord,
  LevelSave,
  PageResult,
  RegistrationLevel,
  RoomSave,
  RuleCreate,
  RuleUpdate,
  ScheduleRule,
  ScheduleSave,
  ScheduleUpdate,
  ScheduleView,
  ShiftPeriod,
  ShiftSave,
  SlotStatus,
  SlotView,
  SuspensionResult,
  WeekPlan,
  WeekPlanStatus,
  Id,
} from './types'

export class ApiError extends Error {
  /** 业务码（如 44004、44008、45005）；HTTP 错误未带业务码时为 HTTP 状态。 */
  code: number
  data: unknown
  traceId?: string
  status?: number

  constructor(message: string, options: { code?: number; data?: unknown; traceId?: string; status?: number } = {}) {
    super(message)
    this.name = 'ApiError'
    this.code = options.code ?? 0
    this.data = options.data
    this.traceId = options.traceId
    this.status = options.status
  }
}

interface ResultEnvelope<T> {
  code: number
  message: string
  data: T
  traceId?: string
  timestamp?: string
}

interface CallOptions {
  data?: unknown
  /** Idempotency-Key（S011、S014、S017、S021、S033、S038 使用） */
  key?: string
  /** 毫秒；不传沿用共享 http 的 12 秒默认值 */
  timeout?: number
  /** 下载二进制文件时为 true */
  blob?: boolean
}

function buildQuery(params: Record<string, string | number | boolean | undefined | null>): string {
  const search = new URLSearchParams()
  for (const [k, v] of Object.entries(params)) {
    if (v === undefined || v === null || v === '') continue
    search.set(k, String(v))
  }
  const q = search.toString()
  return q ? '?' + q : ''
}

async function call<T>(method: string, url: string, options: CallOptions = {}): Promise<T> {
  if (!url.startsWith('/') || url.startsWith('//') || url.includes('\\')) {
    throw new ApiError('请使用组内 API 相对路径')
  }
  let res
  try {
    res = await http.request<ResultEnvelope<T> | Blob>({
      method,
      url,
      data: options.data,
      headers: options.key ? { 'Idempotency-Key': options.key } : undefined,
      timeout: options.timeout,
      responseType: options.blob ? 'blob' : 'json',
      // 交给我们自己解析业务码，避免共享拦截器丢弃业务 code / data / traceId
      validateStatus: () => true,
    })
  } catch (error) {
    // 网络错误、超时等：共享拦截器已转为带中文提示的 Error
    throw new ApiError((error as Error)?.message || '暂时无法连接服务，请检查网络或稍后重试')
  }

  if (res.status === 401) {
    // 复用公共请求的会话失效处理（校验当前 token 后清理并广播 carelink:expired）
    expireSession(sessionStorage.getItem(tokenKey))
  }

  if (options.blob) {
    if (res.status >= 200 && res.status < 300) return res.data as T
    let message = '文件下载失败，请稍后重试'
    try {
      const text = await (res.data as Blob).text()
      const parsed = JSON.parse(text) as ResultEnvelope<unknown>
      if (parsed?.message) message = parsed.message
    } catch {
      /* 非 JSON 错误体，使用默认提示 */
    }
    throw new ApiError(message, { status: res.status, code: res.status })
  }

  const body = res.data as ResultEnvelope<T> | undefined
  if (!body || typeof body !== 'object' || typeof body.code !== 'number') {
    throw new ApiError(res.status >= 500 ? '服务暂时不可用，请稍后重试' : '服务返回格式异常，请稍后重试', {
      status: res.status,
      code: res.status,
    })
  }
  if (body.code === 200 || body.code === 202) {
    return body.data
  }
  throw new ApiError(body.message || '操作未成功，请稍后重试', {
    code: body.code,
    data: body.data,
    traceId: body.traceId,
    status: res.status,
  })
}

/* ------------------------------ 幂等键 ------------------------------ */

export function newIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return 'k-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 14)
}

/**
 * 幂等键管理器：同一次提交重试复用同一键；内容指纹变化或调用 clear() 后换新键。
 * 满足 04 文档：同内容返回原结果，换内容返回 409；R017/R019 同账号不得复用键。
 */
export function createIdempotencyGuard() {
  let fingerprint = ''
  let key = ''
  return {
    keyFor(nextFingerprint: string): string {
      if (!key || fingerprint !== nextFingerprint) {
        fingerprint = nextFingerprint
        key = newIdempotencyKey()
      }
      return key
    },
    clear() {
      fingerprint = ''
      key = ''
    },
  }
}

/* ------------------------------ 号别 LEVEL-01~05 ------------------------------ */

export const levelApi = {
  list: (status?: EnableStatus) => call<RegistrationLevel[]>('GET', '/registration-levels' + buildQuery({ status })),
  detail: (id: Id) => call<RegistrationLevel>('GET', `/registration-levels/${id}`),
  create: (body: LevelSave) => call<RegistrationLevel>('POST', '/registration-levels', { data: body }),
  update: (id: Id, body: LevelSave) => call<RegistrationLevel>('PUT', `/registration-levels/${id}`, { data: body }),
  changeStatus: (id: Id, status: EnableStatus) =>
    call<{ registrationLevelId: Id; status: EnableStatus }>('PATCH', `/registration-levels/${id}/status`, { data: { status } }),
}

/* ------------------------------ 诊室 S001~S004 ------------------------------ */

export const roomApi = {
  list: (filter: { departmentId?: Id; status?: EnableStatus; keyword?: string } = {}) =>
    call<ClinicRoom[]>('GET', '/scheduling/clinic-rooms' + buildQuery(filter)),
  create: (body: RoomSave) => call<ClinicRoom>('POST', '/scheduling/clinic-rooms', { data: body }),
  update: (id: Id, body: RoomSave) => call<ClinicRoom>('PUT', `/scheduling/clinic-rooms/${id}`, { data: body }),
  changeStatus: (id: Id, status: EnableStatus) =>
    call<ClinicRoom>('PATCH', `/scheduling/clinic-rooms/${id}/status`, { data: { status } }),
}

/* ------------------------------ 班次模板 S005~S008 ------------------------------ */

export const shiftApi = {
  list: (status?: EnableStatus) => call<ShiftPeriod[]>('GET', '/scheduling/shift-periods' + buildQuery({ status })),
  create: (body: ShiftSave) => call<ShiftPeriod>('POST', '/scheduling/shift-periods', { data: body }),
  update: (id: Id, body: ShiftSave) => call<ShiftPeriod>('PUT', `/scheduling/shift-periods/${id}`, { data: body }),
  changeStatus: (id: Id, status: EnableStatus) =>
    call<ShiftPeriod>('PATCH', `/scheduling/shift-periods/${id}/status`, { data: { status } }),
}

/* ------------------------------ 排班规则 S009~S014 ------------------------------ */

export const ruleApi = {
  list: (filter: { departmentId?: Id; weekCode?: string; status?: EnableStatus; keyword?: string; page?: number; size?: number } = {}) =>
    call<PageResult<ScheduleRule>>('GET', '/scheduling/rules' + buildQuery(filter)),
  detail: (id: Id) => call<ScheduleRule>('GET', `/scheduling/rules/${id}`),
  create: (body: RuleCreate, key: string) =>
    call<ScheduleRule>('POST', '/scheduling/rules', { data: body, key }),
  update: (id: Id, body: RuleUpdate) =>
    call<ScheduleRule>('PUT', `/scheduling/rules/${id}`, { data: body }),
  changeStatus: (id: Id, status: EnableStatus, version: number) =>
    call<ScheduleRule>('PATCH', `/scheduling/rules/${id}/status`, { data: { status, version } }),
  /** S014 调用公共 AI，耗时较长，单独放宽超时到 75 秒。 */
  parse: (id: Id, key: string) =>
    call<ScheduleRule>('POST', `/scheduling/rules/${id}/parse`, { key, timeout: 75000 }),
}

/* ------------------------------ 周计划 S015~S023 ------------------------------ */

export const weekPlanApi = {
  list: (filter: { departmentId?: Id; weekCode?: string; status?: WeekPlanStatus; page?: number; size?: number } = {}) =>
    call<PageResult<WeekPlan>>('GET', '/scheduling/week-plans' + buildQuery(filter)),
  detail: (id: Id) => call<WeekPlan>('GET', `/scheduling/week-plans/${id}`),
  create: (body: { departmentId: Id; weekCode: string }, key: string) =>
    call<WeekPlan>('POST', '/scheduling/week-plans', { data: body, key }),
  remove: (id: Id) => call<null>('DELETE', `/scheduling/week-plans/${id}`),
  addSchedule: (weekPlanId: Id, body: ScheduleSave) =>
    call<ScheduleView>('POST', `/scheduling/week-plans/${weekPlanId}/schedules`, { data: body }),
  generate: (weekPlanId: Id, body: GenerateRequest, key: string) =>
    call<GenerationTask>('POST', `/scheduling/week-plans/${weekPlanId}/generate`, {
      data: body,
      key,
      timeout: 30000,
    }),
  publish: (weekPlanId: Id, version: number) =>
    call<WeekPlan>('POST', `/scheduling/week-plans/${weekPlanId}/publish`, { data: { version } }),
  cancel: (weekPlanId: Id, reason: string, version: number) =>
    call<WeekPlan>('POST', `/scheduling/week-plans/${weekPlanId}/cancel`, { data: { reason, version } }),
}

/* ------------------------------ 排班与时段 S024~S029、S031、S039 ------------------------------ */

export const scheduleApi = {
  list: (filter: {
    weekPlanId?: Id
    doctorId?: Id
    departmentId?: Id
    fromDate?: string
    toDate?: string
    status?: string
    page?: number
    size?: number
  } = {}) => call<PageResult<ScheduleView>>('GET', '/scheduling/schedules' + buildQuery(filter)),
  detail: (id: Id) => call<ScheduleView>('GET', `/scheduling/schedules/${id}`),
  update: (id: Id, body: ScheduleUpdate) => call<ScheduleView>('PUT', `/scheduling/schedules/${id}`, { data: body }),
  remove: (id: Id) => call<null>('DELETE', `/scheduling/schedules/${id}`),
  slots: (id: Id) => call<SlotView[]>('GET', `/scheduling/schedules/${id}/slots`),
  changeSlotStatus: (slotId: Id, status: SlotStatus, version: number) =>
    call<SlotView>('PATCH', `/scheduling/schedule-slots/${slotId}/status`, { data: { status, version } }),
  suspend: (scheduleId: Id, reason: string, version: number) =>
    call<SuspensionResult>('POST', `/scheduling/schedules/${scheduleId}/suspend`, { data: { reason, version } }),
  task: (taskId: Id) => call<GenerationTask>('GET', `/scheduling/tasks/${taskId}`),
}

/* ------------------------------ 批量导入 S032~S038 ------------------------------ */

export const importApi = {
  /** S032 下载固定表头 xlsx 模板（二进制）。 */
  template: () => call<Blob>('GET', '/scheduling/imports/template', { blob: true, timeout: 30000 }),
  /** S033 上传 .xlsx / UTF-8 .csv（multipart + Idempotency-Key）。 */
  upload: (weekPlanId: Id, file: File, key: string) => {
    const form = new FormData()
    form.set('weekPlanId', weekPlanId)
    form.set('file', file)
    return call<ImportRecord>('POST', '/scheduling/imports', { data: form, key, timeout: 60000 })
  },
  detail: (id: Id) => call<ImportRecord>('GET', `/scheduling/imports/${id}`),
  /** S037 只校验不写排班。 */
  preview: (id: Id) => call<ImportRecord>('POST', `/scheduling/imports/${id}/preview`, { timeout: 60000 }),
  /** S038 仅 VALID 允许提交，整体替换草稿（Idempotency-Key）。 */
  commit: (id: Id, key: string) =>
    call<WeekPlan>('POST', `/scheduling/imports/${id}/commit`, { key, timeout: 60000 }),
}

/* ------------------------------ 共用查询：科室 DEPT-01、医生 DOC-01 ------------------------------ */

export const lookupApi = {
  /** DEPT-01：管理员可见全部科室（含停用），用于筛选与名称展示。 */
  departments: () => call<DepartmentView[]>('GET', '/departments'),
  /** DOC-01：按科室查询医生；outpatientOnly 仅返回具备本科室门诊资格的医生。 */
  doctors: (filter: { departmentId?: Id; outpatientOnly?: boolean; status?: string; keyword?: string; page?: number; size?: number } = {}) =>
    call<PageResult<DoctorView>>('GET', '/doctors' + buildQuery({ page: 1, size: 100, ...filter })),
}

/** 排班候选医生：该科室具备门诊资格且在职（ACTIVE）的医生。 */
export async function listOutpatientDoctors(departmentId: Id): Promise<DoctorView[]> {
  const page = await lookupApi.doctors({ departmentId, outpatientOnly: true, status: 'ACTIVE', page: 1, size: 100 })
  return page.items
}

/** 排班相关全部医生（含其他状态，仅用于解析结果里的姓名展示）。 */
export async function listDepartmentDoctors(departmentId: Id): Promise<DoctorView[]> {
  const page = await lookupApi.doctors({ departmentId, page: 1, size: 100 })
  return page.items
}
