/**
 * 医生排班模块前端类型（余组前端分工 · 杨）。
 * 字段与 backend/carelink-yu .../schedule/dto、medicalstaff 视图保持一致；
 * 后端 Long ID 统一序列化为字符串，前端一律按字符串处理。
 */

export type Id = string
export type EnableStatus = 'ENABLED' | 'DISABLED'

export interface PageResult<T> {
  items: T[]
  page: number
  size: number
  total: number
}

/* ------------------------------ 号别 LEVEL-01~05 ------------------------------ */

export interface RegistrationLevel {
  registrationLevelId: Id
  levelCode: string
  registrationLevelName: string
  registrationFee: number
  description: string | null
  sortOrder: number | null
  status: EnableStatus
}

export interface LevelSave {
  levelCode: string
  registrationLevelName: string
  registrationFee: number
  description?: string
  sortOrder?: number
}

/* ------------------------------ 诊室 S001~S004 ------------------------------ */

export interface ClinicRoom {
  roomId: Id
  departmentId: Id
  code: string
  name: string
  location: string | null
  sortOrder: number | null
  status: EnableStatus
  remark: string | null
}

export interface RoomSave {
  departmentId: Id
  code: string
  name: string
  location?: string
  sortOrder?: number
  remark?: string
}

/* ------------------------------ 班次模板 S005~S008 ------------------------------ */

export interface ShiftPeriod {
  shiftPeriodId: Id
  code: string
  name: string
  /** LocalTime，形如 "08:00:00" 或 "08:00" */
  startTime: string
  endTime: string
  crossDay: boolean
  sortOrder: number | null
  status: EnableStatus
  remark: string | null
}

export interface ShiftSave {
  code: string
  name: string
  startTime: string
  endTime: string
  crossDay?: boolean
  sortOrder?: number
  remark?: string
}

/* ------------------------------ 排班规则 S009~S014 ------------------------------ */

export type RuleParseStatus = 'PENDING' | 'SUCCESS' | 'FAILED'

export interface ParsedRequirement {
  date: string
  shiftPeriodId: Id
  doctorCount: number
  roomIds: Id[]
  eligibleDoctorIds: Id[]
}

export interface ParsedFixedAssignment {
  date: string
  doctorId: Id
  shiftPeriodId: Id
  roomId: Id
}

export interface ParsedDoctorConstraint {
  doctorId: Id
  unavailableDates?: string[]
  maxShiftsPerWeek?: number
  maxShiftsPerDay?: number
  maxConsecutiveDays?: number
}

export interface ParsedGenerationDefaults {
  maxShiftsPerWeek: number
  maxShiftsPerDay: number
  maxConsecutiveDays: number
  slotDurationMinutes: number
  capacityPerSlot: number
  balance: boolean
}

/** S014 解析成功后落库的结构化结果。 */
export interface ParsedRule {
  schemaVersion?: string
  requirements: ParsedRequirement[]
  fixedAssignments: ParsedFixedAssignment[]
  doctorConstraints: ParsedDoctorConstraint[]
  generationDefaults: ParsedGenerationDefaults
}

export interface ScheduleRule {
  ruleId: Id
  name: string
  departmentId: Id
  weekCode: string
  contentText: string
  parseStatus: RuleParseStatus
  parseMessage: string | null
  parsedRule: ParsedRule | null
  status: EnableStatus
  version: number
}

export interface RuleCreate {
  name: string
  departmentId: Id
  weekCode: string
  contentText: string
}

export interface RuleUpdate {
  name: string
  contentText: string
  version: number
}

/* ------------------------------ 周计划 S015~S023 ------------------------------ */

export type WeekPlanStatus = 'DRAFT' | 'PUBLISHED' | 'CANCELLED'
export type WeekPlanSourceType = 'MANUAL' | 'RULE' | 'IMPORT'

export interface WeekPlan {
  weekPlanId: Id
  departmentId: Id
  weekCode: string
  revision: number
  startDate: string
  endDate: string
  status: WeekPlanStatus
  sourceType: WeekPlanSourceType
  version: number
  scheduleCount: number
  totalCapacity: number
  bookedCount: number
  heldCount: number
  remainingCount: number
}

/* ------------------------------ 排班 S024~S029、S039 ------------------------------ */

export type ScheduleStatus = 'DRAFT' | 'PUBLISHED' | 'SUSPENDED' | 'CANCELLED' | 'FINISHED'

export interface ScheduleView {
  scheduleId: Id
  weekPlanId: Id
  departmentId: Id
  departmentName: string
  doctorId: Id
  doctorName: string
  roomId: Id
  roomName: string
  shiftPeriodId: Id
  shiftPeriodName: string
  workDate: string
  /** Instant（UTC ISO 字符串） */
  startTime: string
  endTime: string
  registrationLevelId: Id
  registrationLevelName: string
  registrationFee: number
  slotDurationMinutes: number
  capacityPerSlot: number
  status: ScheduleStatus
  version: number
  totalCapacity: number
  bookedCount: number
  heldCount: number
  remainingCount: number
  remark: string | null
}

export interface ScheduleSave {
  doctorId: Id
  roomId: Id
  shiftPeriodId: Id
  workDate: string
  registrationLevelId: Id
  slotDurationMinutes?: number
  capacityPerSlot?: number
  remark?: string
}

export interface ScheduleUpdate extends ScheduleSave {
  version: number
}

export type SlotStatus = 'OPEN' | 'STOPPED' | 'CANCELLED'

export interface SlotView {
  slotId: Id
  scheduleId: Id
  startTime: string
  endTime: string
  capacity: number
  bookedCount: number
  heldCount: number
  remainingCount: number
  status: SlotStatus
  version: number
}

export interface SuspensionResult {
  suspensionId: Id
  scheduleId: Id
  affectedOrderCount: number
}

/* ------------------------------ 智能排班任务 S021、S031 ------------------------------ */

export type ScheduleTaskStatus = 'PENDING' | 'RUNNING' | 'SUCCESS' | 'FAILED'

export interface GenerationTaskSummary {
  scheduleCount?: number
  slotCount?: number
  totalCapacity?: number
  registrationLevelId?: Id
  registrationFee?: number
}

export interface GenerationTask {
  taskId: Id
  weekPlanId: Id
  status: ScheduleTaskStatus
  errorMessage: string | null
  resultSummary: GenerationTaskSummary | null
}

export interface GenerateRequest {
  ruleId: Id
  registrationLevelId: Id
  version: number
}

/* ------------------------------ 批量导入 S032~S038 ------------------------------ */

export type ImportStatus = 'UPLOADED' | 'PARSING' | 'VALID' | 'INVALID' | 'COMMITTED' | 'FAILED'

export interface ImportRowError {
  rowNumber: number
  column: string
  message: string
}

export interface ImportRecord {
  importId: Id
  weekPlanId: Id
  fileName: string
  status: ImportStatus
  totalRows: number
  successRows: number
  failedRows: number
  errors: ImportRowError[]
}

/* ------------------------------ 复用刘的科室、医生查询 ------------------------------ */

export interface DepartmentView {
  departmentId: Id
  departmentCode: string
  departmentName: string
  parentId: Id | null
  status: string
}

export interface DoctorDepartmentRef {
  departmentId: Id
  departmentName: string
  isPrimary: boolean | null
  outpatientEnabled: boolean | null
}

export interface DoctorView {
  doctorId: Id
  doctorName: string | null
  title?: string | null
  specialty?: string | null
  status?: string | null
  departments?: DoctorDepartmentRef[]
}
