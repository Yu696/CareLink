<script setup lang="ts">
/**
 * 周排班（P0 · /admin/scheduling）
 * 周计划（S015～S018）、手工班次增删改（S020、S026、S027）、发布复核（S022）、整周下架（S023）、
 * 时段查看（S028）、单时段停约/恢复（S029）、单班停诊（S039）。
 */
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  ApiError,
  createIdempotencyGuard,
  levelApi,
  listOutpatientDoctors,
  lookupApi,
  roomApi,
  scheduleApi,
  shiftApi,
  weekPlanApi,
} from '../api'
import type {
  ClinicRoom,
  DepartmentView,
  DoctorView,
  RegistrationLevel,
  ScheduleSave,
  ScheduleView,
  ShiftPeriod,
  SlotStatus,
  SlotView,
  WeekPlan,
} from '../types'
import {
  conflictIdsFrom,
  currentIsoWeekCode,
  errorMessage,
  formatDateWeekday,
  formatFee,
  formatMonthDay,
  formatShanghaiTime,
  hhmm,
  isIsoWeekCode,
  isoWeekDays,
  isoWeekLabel,
  planStatusMeta,
  scheduleStatusMeta,
  shiftIsoWeek,
  shiftMinutes,
  slotStatusMeta,
  sourceMeta,
  timeToMinutes,
  todayLocal,
  type WeekDayInfo,
} from '../helpers'
import SchDrawer from '../components/SchDrawer.vue'
import SchModal from '../components/SchModal.vue'
import SchSkeleton from '../components/SchSkeleton.vue'
import SchTag from '../components/SchTag.vue'
import '../scheduling.css'

const route = useRoute()
const router = useRouter()

/** 数字输入框经 v-model 后可能是 number，统一转成字符串再做校验与提交。 */
const asText = (value: unknown): string => (value === null || value === undefined ? '' : String(value))

/* ------------------------------ 页面基础数据 ------------------------------ */

const departments = ref<DepartmentView[]>([])
const deptId = ref('')
const weekCode = ref(currentIsoWeekCode())
const plan = ref<WeekPlan | null>(null)
const schedules = ref<ScheduleView[]>([])
const shifts = ref<ShiftPeriod[]>([])
const levels = ref<RegistrationLevel[]>([])
const rooms = ref<ClinicRoom[]>([])
const doctors = ref<DoctorView[]>([])
const loading = ref(false)
const loaded = ref(false)
const error = ref('')
const hasCancelledHistory = ref(false)

const actionNotice = ref<{ tone: 'success' | 'error' | 'warn' | 'info'; message: string } | null>(null)
const conflict = ref<{ message: string; ids: string[] } | null>(null)
const highlighted = ref<string[]>([])

const today = todayLocal()

const defaultDeptId = () => {
  const enabled = departments.value.find((d) => d.status === 'ENABLED')
  return (enabled ?? departments.value[0])?.departmentId ?? ''
}

const currentDeptName = computed(
  () => departments.value.find((d) => d.departmentId === deptId.value)?.departmentName ?? '未选择科室',
)
const weekDays = computed<WeekDayInfo[]>(() => isoWeekDays(weekCode.value))
const canEditPlan = computed(() => plan.value?.status === 'DRAFT')
const canCreatePlan = computed(() => !plan.value || plan.value.status === 'CANCELLED')
const isPublishedPlan = computed(() => plan.value?.status === 'PUBLISHED')
const planTag = computed(() => planStatusMeta(plan.value?.status))
const planSource = computed(() => sourceMeta(plan.value?.sourceType))

interface CalendarRow {
  id: string
  name: string
  time: string
  disabled: boolean
}

const calendarRows = computed<CalendarRow[]>(() => {
  const rows: CalendarRow[] = shifts.value.map((s) => ({
    id: s.shiftPeriodId,
    name: s.name,
    time: `${hhmm(s.startTime)}–${hhmm(s.endTime)}`,
    disabled: false,
  }))
  const seen = new Set(rows.map((r) => r.id))
  for (const item of schedules.value) {
    if (!seen.has(item.shiftPeriodId)) {
      seen.add(item.shiftPeriodId)
      rows.push({ id: item.shiftPeriodId, name: item.shiftPeriodName, time: '', disabled: true })
    }
  }
  return rows
})

function cellSchedules(date: string, shiftPeriodId: string): ScheduleView[] {
  return schedules.value.filter((s) => s.workDate === date && s.shiftPeriodId === shiftPeriodId)
}

const conflictSummary = computed(() => {
  if (!conflict.value) return []
  return conflict.value.ids.map((id) => {
    const item = schedules.value.find((s) => s.scheduleId === id)
    return item
      ? `${formatDateWeekday(item.workDate)} ${item.shiftPeriodName} · ${item.doctorName} · ${item.roomName}`
      : `班次 #${id}`
  })
})

/* ------------------------------ 加载与导航 ------------------------------ */

async function fetchSchedules(weekPlanId: string): Promise<ScheduleView[]> {
  const all: ScheduleView[] = []
  let page = 1
  for (;;) {
    const res = await scheduleApi.list({ weekPlanId, page, size: 100 })
    all.push(...res.items)
    if (all.length >= res.total || res.items.length === 0 || page >= 20) break
    page += 1
  }
  return all
}

function syncActiveSchedule() {
  if (!drawerOpen.value || !activeSchedule.value) return
  const latest = schedules.value.find((s) => s.scheduleId === activeSchedule.value?.scheduleId)
  if (latest) activeSchedule.value = latest
}

async function loadPage() {
  loading.value = true
  error.value = ''
  plan.value = null
  schedules.value = []
  try {
    const [planPage, shiftList, levelList, roomList, doctorList] = await Promise.all([
      weekPlanApi.list({ departmentId: deptId.value, weekCode: weekCode.value, page: 1, size: 20 }),
      shiftApi.list('ENABLED'),
      levelApi.list('ENABLED'),
      roomApi.list({ departmentId: deptId.value, status: 'ENABLED' }),
      listOutpatientDoctors(deptId.value),
    ])
    const items = planPage.items
    // 只自动展示进行中的周计划；已下架的历史版本不在正常页面回显，避免删除新草稿后误显示旧版本
    const active = items.find((p) => p.status === 'PUBLISHED') ?? items.find((p) => p.status === 'DRAFT') ?? null
    hasCancelledHistory.value = !active && items.some((p) => p.status === 'CANCELLED')
    shifts.value = shiftList
    levels.value = levelList
    rooms.value = roomList
    doctors.value = doctorList
    plan.value = active
    schedules.value = active ? await fetchSchedules(active.weekPlanId) : []
    loaded.value = true
    syncActiveSchedule()
  } catch (e) {
    error.value = errorMessage(e)
    loaded.value = true
  } finally {
    loading.value = false
  }
}

function syncQuery() {
  const dept = deptId.value || undefined
  const week = weekCode.value || undefined
  if (route.query.dept === dept && route.query.week === week) return
  void router.replace({ query: { ...route.query, dept, week } })
}

async function init() {
  try {
    departments.value = await lookupApi.departments()
  } catch (e) {
    error.value = errorMessage(e)
    loaded.value = true
    return
  }
  const qDept = typeof route.query.dept === 'string' ? route.query.dept : ''
  const qWeek = typeof route.query.week === 'string' ? route.query.week : ''
  deptId.value = departments.value.some((d) => d.departmentId === qDept) ? qDept : defaultDeptId()
  weekCode.value = isIsoWeekCode(qWeek) ? qWeek : currentIsoWeekCode()
  syncQuery()
  if (!deptId.value) {
    error.value = '暂无可用科室，请先在科室管理中维护启用的科室。'
    loaded.value = true
    return
  }
  await loadPage()
}

function retryInit() {
  if (!departments.value.length) void init()
  else void loadPage()
}

function resetFeedback() {
  actionNotice.value = null
  conflict.value = null
  highlighted.value = []
  drawerOpen.value = false
  activeSchedule.value = null
  slotConfirm.value = null
  suspendOpen.value = false
  deleteScheduleOpen.value = false
  deletePlanOpen.value = false
  publishOpen.value = false
  cancelOpen.value = false
  createPlanOpen.value = false
}

function changeDept(value: string) {
  if (value === deptId.value) return
  deptId.value = value
  resetFeedback()
  syncQuery()
  void loadPage()
}

function goWeek(delta: number) {
  weekCode.value = shiftIsoWeek(weekCode.value, delta)
  resetFeedback()
  syncQuery()
  void loadPage()
}

function goCurrentWeek() {
  const current = currentIsoWeekCode()
  if (current === weekCode.value) return
  weekCode.value = current
  resetFeedback()
  syncQuery()
  void loadPage()
}

watch(
  () => [route.query.dept, route.query.week] as const,
  ([rawDept, rawWeek]) => {
    if (!departments.value.length) return
    const nextDept =
      typeof rawDept === 'string' && departments.value.some((d) => d.departmentId === rawDept)
        ? rawDept
        : deptId.value || defaultDeptId()
    const nextWeek = isIsoWeekCode(rawWeek) ? rawWeek : weekCode.value || currentIsoWeekCode()
    if (nextDept === deptId.value && nextWeek === weekCode.value) return
    deptId.value = nextDept
    weekCode.value = nextWeek
    resetFeedback()
    void loadPage()
  },
)

onMounted(() => {
  void init()
})

/* ------------------------------ 新建 / 发布 / 删除 / 下架周计划 ------------------------------ */

const planGuard = createIdempotencyGuard()

const createPlanOpen = ref(false)
const createPlanBusy = ref(false)
const createPlanError = ref('')

function askCreatePlan() {
  createPlanError.value = ''
  createPlanOpen.value = true
}

async function confirmCreatePlan() {
  if (createPlanBusy.value || !deptId.value) return
  createPlanBusy.value = true
  createPlanError.value = ''
  try {
    const payload = { departmentId: deptId.value, weekCode: weekCode.value }
    await weekPlanApi.create(payload, planGuard.keyFor(JSON.stringify(payload)))
    planGuard.clear()
    createPlanOpen.value = false
    conflict.value = null
    highlighted.value = []
    actionNotice.value = null
    ElMessage.success('草稿周计划已创建')
    await loadPage()
  } catch (e) {
    createPlanError.value = errorMessage(e)
  } finally {
    createPlanBusy.value = false
  }
}

const publishOpen = ref(false)
const publishBusy = ref(false)
const publishError = ref('')

function askPublish() {
  if (!plan.value || plan.value.status !== 'DRAFT') return
  publishError.value = ''
  publishOpen.value = true
}

async function confirmPublish() {
  const current = plan.value
  if (!current || publishBusy.value) return
  publishBusy.value = true
  publishError.value = ''
  try {
    await weekPlanApi.publish(current.weekPlanId, current.version)
    publishOpen.value = false
    conflict.value = null
    highlighted.value = []
    actionNotice.value = {
      tone: 'success',
      message: '本周排班已发布，患者端可通过可约号源查询到该周班次与时段。',
    }
    ElMessage.success('本周号源已发布')
    await loadPage()
  } catch (e) {
    publishOpen.value = false
    const err = e as ApiError
    const ids = conflictIdsFrom(e)
    const message = errorMessage(e)
    const priceRelated = /价格|挂号费|号别/.test(message)
    conflict.value = ids.length || err.code === 44008 ? { message, ids } : null
    actionNotice.value = {
      tone: 'error',
      message: priceRelated ? `${message} 请重新选择受影响班次的号别、确认标准价后再发布。` : message,
    }
    await loadPage()
    if (conflict.value) {
      await nextTick()
      document.getElementById('sch-conflict-banner')?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
    }
  } finally {
    publishBusy.value = false
  }
}

async function locateConflict() {
  if (!conflict.value) return
  const ids = [...conflict.value.ids]
  highlighted.value = ids
  const target = schedules.value.find((s) => ids.includes(s.scheduleId)) ?? null
  await nextTick()
  const el = target ? document.querySelector(`[data-schedule-id="${target.scheduleId}"]`) : null
  if (el instanceof HTMLElement) {
    el.scrollIntoView({ block: 'center', behavior: 'smooth' })
    el.focus()
  }
}

const deletePlanOpen = ref(false)
const deletePlanBusy = ref(false)
const deletePlanError = ref('')

function askDeletePlan() {
  deletePlanError.value = ''
  deletePlanOpen.value = true
}

async function confirmDeletePlan() {
  const current = plan.value
  if (!current || deletePlanBusy.value) return
  deletePlanBusy.value = true
  deletePlanError.value = ''
  try {
    await weekPlanApi.remove(current.weekPlanId)
    deletePlanOpen.value = false
    conflict.value = null
    highlighted.value = []
    actionNotice.value = { tone: 'info', message: '草稿周计划已删除。' }
    ElMessage.success('草稿周计划已删除')
    await loadPage()
  } catch (e) {
    deletePlanError.value = errorMessage(e)
  } finally {
    deletePlanBusy.value = false
  }
}

const cancelOpen = ref(false)
const cancelBusy = ref(false)
const cancelError = ref('')
const cancelReason = ref('')

function askCancelPlan() {
  cancelReason.value = ''
  cancelError.value = ''
  cancelOpen.value = true
}

async function confirmCancelPlan() {
  const current = plan.value
  if (!current || cancelBusy.value) return
  const reason = cancelReason.value.trim()
  if (!reason) {
    cancelError.value = '请填写下架原因（1～255 字）'
    return
  }
  if (reason.length > 255) {
    cancelError.value = '下架原因不能超过 255 个字'
    return
  }
  cancelBusy.value = true
  cancelError.value = ''
  try {
    const updated = await weekPlanApi.cancel(current.weekPlanId, reason, current.version)
    cancelOpen.value = false
    conflict.value = null
    highlighted.value = []
    hasCancelledHistory.value = false
    actionNotice.value = { tone: 'success', message: '本周排班已整周下架，未结束的已发布班次已联动处理已有预约与候补。' }
    ElMessage.success('本周排班已下架')
    // 保持当前已下架周计划在页面上只读展示；离开后返回将显示空状态与新建入口
    plan.value = updated
    try {
      schedules.value = await fetchSchedules(updated.weekPlanId)
    } catch (fetchError) {
      error.value = errorMessage(fetchError)
    }
  } catch (e) {
    cancelError.value = errorMessage(e)
    if (e instanceof ApiError && e.code === 409) {
      cancelOpen.value = false
      await loadPage()
      actionNotice.value = { tone: 'warn', message: '周计划版本已变更，已刷新最新数据，请确认后重试。' }
    }
  } finally {
    cancelBusy.value = false
  }
}

/* ------------------------------ 班次抽屉：新增 / 编辑 / 查看 ------------------------------ */

type DrawerMode = 'add' | 'edit' | 'view'
const drawerOpen = ref(false)
const drawerMode = ref<DrawerMode>('view')
const activeSchedule = ref<ScheduleView | null>(null)

const sForm = reactive({
  workDate: '',
  shiftPeriodId: '',
  doctorId: '',
  roomId: '',
  registrationLevelId: '',
  slotDurationMinutes: '15',
  capacityPerSlot: '1',
  remark: '',
})
const sErrors = reactive<Record<string, string>>({})
const sSaving = ref(false)
const sSubmitError = ref('')

interface FormOption {
  id: string
  label: string
  disabled?: boolean
}

interface ShiftOption extends FormOption {
  startTime: string
  endTime: string
  crossDay: boolean
}

const formShiftOptions = computed<ShiftOption[]>(() => {
  const opts: ShiftOption[] = shifts.value.map((s) => ({
    id: s.shiftPeriodId,
    label: `${s.name}（${hhmm(s.startTime)}–${hhmm(s.endTime)}${s.crossDay ? '，次日' : ''}）`,
    startTime: s.startTime,
    endTime: s.endTime,
    crossDay: s.crossDay,
  }))
  const cur = drawerMode.value === 'edit' ? activeSchedule.value : null
  if (cur && !opts.some((o) => o.id === cur.shiftPeriodId)) {
    opts.push({
      id: cur.shiftPeriodId,
      label: `${cur.shiftPeriodName}（当前，已停用，需更换）`,
      disabled: true,
      startTime: formatShanghaiTime(cur.startTime),
      endTime: formatShanghaiTime(cur.endTime),
      crossDay: false,
    })
  }
  return opts
})

const formDoctorOptions = computed<FormOption[]>(() => {
  const opts: FormOption[] = doctors.value.map((d) => ({
    id: d.doctorId,
    label: `${d.doctorName ?? '未命名医生'}${d.title ? ' · ' + d.title : ''}`,
  }))
  const cur = drawerMode.value === 'edit' ? activeSchedule.value : null
  if (cur && !opts.some((o) => o.id === cur.doctorId)) {
    opts.push({ id: cur.doctorId, label: `${cur.doctorName}（当前，无本科室门诊资格，需更换）`, disabled: true })
  }
  return opts
})

const formRoomOptions = computed<FormOption[]>(() => {
  const opts: FormOption[] = rooms.value.map((r) => ({
    id: r.roomId,
    label: r.name + (r.location ? ` · ${r.location}` : ''),
  }))
  const cur = drawerMode.value === 'edit' ? activeSchedule.value : null
  if (cur && !opts.some((o) => o.id === cur.roomId)) {
    opts.push({ id: cur.roomId, label: `${cur.roomName}（当前，已停用，需更换）`, disabled: true })
  }
  return opts
})

const formLevelOptions = computed<FormOption[]>(() => {
  const opts: FormOption[] = levels.value.map((l) => ({
    id: l.registrationLevelId,
    label: `${l.registrationLevelName} · ${formatFee(l.registrationFee)}`,
  }))
  const cur = drawerMode.value === 'edit' ? activeSchedule.value : null
  if (cur && !opts.some((o) => o.id === cur.registrationLevelId)) {
    opts.push({ id: cur.registrationLevelId, label: `${cur.registrationLevelName}（已停用，需更换）`, disabled: true })
  }
  return opts
})

const selectedLevel = computed(() =>
  levels.value.find((l) => l.registrationLevelId === sForm.registrationLevelId),
)

const snapshotHint = computed(() => {
  const cur = activeSchedule.value
  if (drawerMode.value !== 'edit' || !cur || !selectedLevel.value) return ''
  if (cur.registrationLevelId !== selectedLevel.value.registrationLevelId) {
    return `保存后按所选号别当前标准价 ${formatFee(selectedLevel.value.registrationFee)} 记录价格快照。`
  }
  if (Number(cur.registrationFee) !== Number(selectedLevel.value.registrationFee)) {
    return `当前快照 ${formatFee(cur.registrationFee)} 与标准价 ${formatFee(selectedLevel.value.registrationFee)} 不一致，保存后按当前标准价重新记录。`
  }
  return `标准挂号费 ${formatFee(selectedLevel.value.registrationFee)}（发布时复核快照与标准价一致）。`
})

const missingResources = computed(() => {
  if (drawerMode.value !== 'add') return []
  const missing: string[] = []
  if (!shifts.value.length) missing.push('启用的班次模板')
  if (!doctors.value.length) missing.push('具备本科室门诊资格的医生')
  if (!rooms.value.length) missing.push('本科室启用的诊室')
  if (!levels.value.length) missing.push('启用的号别')
  return missing
})

const drawerTitle = computed(() => {
  if (drawerMode.value === 'add') return '添加班次'
  if (drawerMode.value === 'edit') return '编辑班次'
  return '班次详情'
})

const drawerSubtitle = computed(() => {
  if (drawerMode.value === 'view' && activeSchedule.value) {
    const s = activeSchedule.value
    return `${s.doctorName} · ${formatDateWeekday(s.workDate)} · ${s.shiftPeriodName}`
  }
  if (drawerMode.value === 'edit' && activeSchedule.value) {
    const s = activeSchedule.value
    return `${currentDeptName.value} · 草稿班次 · ${formatDateWeekday(s.workDate)} ${s.shiftPeriodName}`
  }
  const date = sForm.workDate ? formatDateWeekday(sForm.workDate) : plan.value ? formatDateWeekday(plan.value.startDate) : ''
  return `${currentDeptName.value} · ${date}`
})

function resetErrors(target: Record<string, string>) {
  for (const key of Object.keys(target)) delete target[key]
}

function openAdd(workDate: string, shiftPeriodId: string) {
  if (!canEditPlan.value) return
  drawerMode.value = 'add'
  activeSchedule.value = null
  slots.value = []
  sForm.workDate = workDate || plan.value?.startDate || ''
  sForm.shiftPeriodId = shiftPeriodId || shifts.value[0]?.shiftPeriodId || ''
  sForm.doctorId = doctors.value[0]?.doctorId ?? ''
  sForm.roomId = rooms.value[0]?.roomId ?? ''
  sForm.registrationLevelId = levels.value[0]?.registrationLevelId ?? ''
  sForm.slotDurationMinutes = '15'
  sForm.capacityPerSlot = '1'
  sForm.remark = ''
  resetErrors(sErrors)
  sSubmitError.value = ''
  highlighted.value = []
  drawerOpen.value = true
}

function openAddFromHeader() {
  if (!plan.value || !canEditPlan.value) return
  const inWeek = weekDays.value.some((d) => d.date === today) ? today : plan.value.startDate
  openAdd(inWeek, shifts.value[0]?.shiftPeriodId ?? '')
}

function openEdit(row: ScheduleView) {
  drawerMode.value = 'edit'
  activeSchedule.value = row
  slots.value = []
  sForm.workDate = row.workDate
  sForm.shiftPeriodId = row.shiftPeriodId
  sForm.doctorId = row.doctorId
  sForm.roomId = row.roomId
  sForm.registrationLevelId = row.registrationLevelId
  sForm.slotDurationMinutes = String(row.slotDurationMinutes)
  sForm.capacityPerSlot = String(row.capacityPerSlot)
  sForm.remark = row.remark ?? ''
  resetErrors(sErrors)
  sSubmitError.value = ''
  highlighted.value = []
  drawerOpen.value = true
}

function openCard(row: ScheduleView) {
  if (row.status === 'DRAFT' && canEditPlan.value) {
    openEdit(row)
    return
  }
  drawerMode.value = 'view'
  activeSchedule.value = row
  slots.value = []
  slotsError.value = ''
  slotsLoading.value = false
  highlighted.value = []
  drawerOpen.value = true
  void loadSlots(row.scheduleId)
}

function shiftOptionMinutes(shift: ShiftOption): number {
  const start = timeToMinutes(shift.startTime)
  let end = timeToMinutes(shift.endTime)
  if (shift.crossDay) end += 1440
  return end - start
}

function validateScheduleForm(): boolean {
  resetErrors(sErrors)
  if (!sForm.workDate) {
    sErrors.workDate = '请选择出诊日期'
  } else if (
    plan.value &&
    (sForm.workDate < plan.value.startDate || sForm.workDate > plan.value.endDate)
  ) {
    sErrors.workDate = `出诊日期须在 ${formatMonthDay(plan.value.startDate)} 至 ${formatMonthDay(plan.value.endDate)} 之间`
  }
  if (!sForm.shiftPeriodId) {
    sErrors.shiftPeriodId = '请选择班次模板'
  } else if (!formShiftOptions.value.some((o) => o.id === sForm.shiftPeriodId && !o.disabled)) {
    sErrors.shiftPeriodId = '请选择一个启用中的班次模板'
  }
  if (!sForm.doctorId) {
    sErrors.doctorId = '请选择出诊医生'
  } else if (!formDoctorOptions.value.some((o) => o.id === sForm.doctorId && !o.disabled)) {
    sErrors.doctorId = '请选择具备本科室门诊资格的医生'
  }
  if (!sForm.roomId) {
    sErrors.roomId = '请选择诊室'
  } else if (!formRoomOptions.value.some((o) => o.id === sForm.roomId && !o.disabled)) {
    sErrors.roomId = '请选择本科室启用中的诊室'
  }
  if (!sForm.registrationLevelId) {
    sErrors.registrationLevelId = '请选择号别'
  } else if (!levels.value.some((l) => l.registrationLevelId === sForm.registrationLevelId)) {
    sErrors.registrationLevelId = '请选择一个启用中的号别'
  }
  const durationText = asText(sForm.slotDurationMinutes).trim()
  const duration = Number(durationText)
  if (!durationText || !/^\d+$/.test(durationText) || !Number.isInteger(duration) || duration <= 0) {
    sErrors.slotDurationMinutes = '时段时长须为正整数（分钟）'
  } else {
    const shift = formShiftOptions.value.find((o) => o.id === sForm.shiftPeriodId)
    if (shift && !shift.disabled) {
      const total = shiftOptionMinutes(shift)
      if (total > 0 && total % duration !== 0) {
        sErrors.slotDurationMinutes = `班次总时长 ${total} 分钟，须能被时段时长整除`
      }
    }
  }
  const capacityText = asText(sForm.capacityPerSlot).trim()
  const capacity = Number(capacityText)
  if (!capacityText || !/^\d+$/.test(capacityText) || !Number.isInteger(capacity) || capacity <= 0) {
    sErrors.capacityPerSlot = '每时段容量须为正整数'
  }
  if (asText(sForm.remark).trim().length > 500) sErrors.remark = '备注不能超过 500 个字符'
  return Object.keys(sErrors).length === 0
}

async function saveSchedule() {
  if (!plan.value || sSaving.value || !validateScheduleForm()) return
  sSaving.value = true
  sSubmitError.value = ''
  try {
    const body: ScheduleSave = {
      doctorId: sForm.doctorId,
      roomId: sForm.roomId,
      shiftPeriodId: sForm.shiftPeriodId,
      workDate: sForm.workDate,
      registrationLevelId: sForm.registrationLevelId,
      slotDurationMinutes: Number(asText(sForm.slotDurationMinutes).trim()),
      capacityPerSlot: Number(asText(sForm.capacityPerSlot).trim()),
      remark: asText(sForm.remark).trim() || undefined,
    }
    if (drawerMode.value === 'add') {
      await weekPlanApi.addSchedule(plan.value.weekPlanId, body)
      ElMessage.success('班次已加入草稿')
    } else if (activeSchedule.value) {
      await scheduleApi.update(activeSchedule.value.scheduleId, {
        ...body,
        version: activeSchedule.value.version,
      })
      ElMessage.success('班次已保存')
    }
    drawerOpen.value = false
    actionNotice.value = null
    conflict.value = null
    highlighted.value = []
    await loadPage()
  } catch (e) {
    const message = errorMessage(e)
    if (e instanceof ApiError && e.code === 409) {
      sSubmitError.value = `${message}。请关闭抽屉刷新最新数据后再试。`
    } else if (e instanceof ApiError && e.code === 44008) {
      const ids = conflictIdsFrom(e)
      const conflictItem = ids.length ? schedules.value.find((s) => ids.includes(s.scheduleId)) : null
      sSubmitError.value = conflictItem
        ? `${message}（冲突班次：${formatDateWeekday(conflictItem.workDate)} ${conflictItem.shiftPeriodName}）`
        : message
    } else {
      sSubmitError.value = message
    }
  } finally {
    sSaving.value = false
  }
}

/* ------------------------------ 删除草稿班次 ------------------------------ */

const deleteScheduleOpen = ref(false)
const deleteScheduleBusy = ref(false)
const deleteScheduleError = ref('')

function askDeleteSchedule() {
  deleteScheduleError.value = ''
  deleteScheduleOpen.value = true
}

async function confirmDeleteSchedule() {
  const target = activeSchedule.value
  if (!target || deleteScheduleBusy.value) return
  deleteScheduleBusy.value = true
  deleteScheduleError.value = ''
  try {
    await scheduleApi.remove(target.scheduleId)
    deleteScheduleOpen.value = false
    drawerOpen.value = false
    conflict.value = null
    highlighted.value = []
    ElMessage.success('班次已从草稿删除')
    await loadPage()
  } catch (e) {
    deleteScheduleError.value = errorMessage(e)
  } finally {
    deleteScheduleBusy.value = false
  }
}

/* ------------------------------ 查看模式：时段与停约/恢复 ------------------------------ */

const slots = ref<SlotView[]>([])
const slotsLoading = ref(false)
const slotsError = ref('')

async function loadSlots(scheduleId: string) {
  slotsLoading.value = true
  slotsError.value = ''
  try {
    slots.value = await scheduleApi.slots(scheduleId)
  } catch (e) {
    slotsError.value = errorMessage(e)
  } finally {
    slotsLoading.value = false
  }
}

function refreshSlots() {
  if (activeSchedule.value) void loadSlots(activeSchedule.value.scheduleId)
}

const canOperateSlots = computed(
  () => activeSchedule.value?.status === 'PUBLISHED' && plan.value?.status === 'PUBLISHED',
)

const slotConfirm = ref<{ slot: SlotView; target: SlotStatus } | null>(null)
const slotBusy = ref(false)
const slotError = ref('')

const slotConfirmCopy = computed(() => {
  const current = slotConfirm.value
  if (!current) {
    return { title: '', body: '', confirm: '确认' }
  }
  const time = `${formatShanghaiTime(current.slot.startTime)}–${formatShanghaiTime(current.slot.endTime)}`
  if (current.target === 'STOPPED') {
    const booked = current.slot.bookedCount > 0 ? `该时段已有 ${current.slot.bookedCount} 个已约挂号，` : ''
    return {
      title: `停止 ${time} 新预约`,
      body: `${booked}停约只停止新占用，保留已有预约与预留，可随时恢复开放。是否继续？`,
      confirm: '确认停约',
    }
  }
  return {
    title: `恢复 ${time} 开放预约`,
    body: '恢复后该时段将重新接受预约；如仍有余量且尚未开始，系统会尝试通知候补。是否继续？',
    confirm: '确认恢复',
  }
})

function askSlotToggle(slot: SlotView) {
  if (slot.status !== 'OPEN' && slot.status !== 'STOPPED') return
  if (!canOperateSlots.value) return
  slotError.value = ''
  slotConfirm.value = { slot, target: slot.status === 'OPEN' ? 'STOPPED' : 'OPEN' }
}

async function confirmSlotToggle() {
  const current = slotConfirm.value
  if (!current || slotBusy.value) return
  slotBusy.value = true
  slotError.value = ''
  try {
    const updated = await scheduleApi.changeSlotStatus(
      current.slot.slotId,
      current.target,
      current.slot.version,
    )
    slots.value = slots.value.map((s) => (s.slotId === updated.slotId ? updated : s))
    slotConfirm.value = null
    ElMessage.success(current.target === 'STOPPED' ? '已停止该时段新约' : '已恢复该时段开放')
    await loadPage()
  } catch (e) {
    slotError.value = errorMessage(e)
    if (e instanceof ApiError && e.code === 409) {
      slotConfirm.value = null
      actionNotice.value = { tone: 'warn', message: '时段版本已变更，已刷新最新数据，请确认后重试。' }
      await loadPage()
      refreshSlots()
    }
  } finally {
    slotBusy.value = false
  }
}

/* ------------------------------ 单班停诊 S039 ------------------------------ */

const suspendOpen = ref(false)
const suspendBusy = ref(false)
const suspendError = ref('')
const suspendReason = ref('')
const suspendTarget = ref<ScheduleView | null>(null)

function askSuspend() {
  const target = activeSchedule.value
  if (!target || target.status !== 'PUBLISHED') return
  suspendTarget.value = target
  suspendReason.value = ''
  suspendError.value = ''
  suspendOpen.value = true
}

async function confirmSuspend() {
  const target = suspendTarget.value
  if (!target || suspendBusy.value) return
  const reason = suspendReason.value.trim()
  if (!reason) {
    suspendError.value = '请填写停诊原因（1～255 字）'
    return
  }
  if (reason.length > 255) {
    suspendError.value = '停诊原因不能超过 255 个字'
    return
  }
  suspendBusy.value = true
  suspendError.value = ''
  try {
    const result = await scheduleApi.suspend(target.scheduleId, reason, target.version)
    suspendOpen.value = false
    drawerOpen.value = false
    actionNotice.value = {
      tone: 'success',
      message: `已停诊 ${formatDateWeekday(target.workDate)} ${target.shiftPeriodName} · ${target.doctorName}，联动处理 ${result.affectedOrderCount} 条预约/候补。`,
    }
    ElMessage.success('班次已停诊')
    await loadPage()
  } catch (e) {
    suspendError.value = errorMessage(e)
    if (e instanceof ApiError && e.code === 409) {
      suspendOpen.value = false
      drawerOpen.value = false
      actionNotice.value = { tone: 'warn', message: '班次版本已变更，已刷新最新数据，请确认后重试。' }
      await loadPage()
    }
  } finally {
    suspendBusy.value = false
  }
}

/* 模板用到的辅助函数 */
function cardClass(item: ScheduleView) {
  const planCancelled = plan.value?.status === 'CANCELLED'
  return {
    'is-suspended': item.status === 'SUSPENDED' && !planCancelled,
    'is-closed': planCancelled || item.status === 'CANCELLED' || item.status === 'FINISHED',
    'is-conflict': highlighted.value.includes(item.scheduleId),
  }
}

function showCardStatus(item: ScheduleView): boolean {
  if (plan.value?.status === 'CANCELLED') return true
  return item.status !== 'DRAFT' && item.status !== 'PUBLISHED'
}

function cardStatusLabel(item: ScheduleView): string {
  if (plan.value?.status === 'CANCELLED') return item.status === 'DRAFT' ? '草稿' : '已取消'
  return scheduleStatusMeta(item.status).label
}

function shiftDurationText(item: ScheduleView): string {
  const option = shifts.value.find((s) => s.shiftPeriodId === item.shiftPeriodId)
  if (!option) return ''
  return shiftMinutes(option) + ' 分钟'
}
</script>

<template>
  <div class="sch-page">
    <div class="sch-head">
      <div class="sch-head-main">
        <h1>周排班</h1>
        <p class="sch-head-sub">按科室与 ISO 周维护医生出诊计划；草稿仅管理端可见，发布后患者端可查询该周号源。</p>
      </div>
      <div class="sch-actions">
        <template v-if="canEditPlan">
          <RouterLink
            class="sch-btn"
            :to="{ path: '/admin/scheduling/rules', query: { dept: deptId, week: weekCode } }"
          >
            AI 生成
          </RouterLink>
          <RouterLink
            class="sch-btn"
            :to="{ path: '/admin/scheduling/imports', query: { dept: deptId, week: weekCode } }"
          >
            导入排班
          </RouterLink>
          <button type="button" class="sch-btn-primary" @click="openAddFromHeader">添加班次</button>
        </template>
        <template v-else-if="canCreatePlan">
          <RouterLink
            class="sch-btn"
            :to="{ path: '/admin/scheduling/rules', query: { dept: deptId, week: weekCode } }"
          >
            AI 生成
          </RouterLink>
          <RouterLink
            class="sch-btn"
            :to="{ path: '/admin/scheduling/imports', query: { dept: deptId, week: weekCode } }"
          >
            导入排班
          </RouterLink>
        </template>
      </div>
    </div>

    <section class="sch-card">
      <!-- 科室与周次切换 -->
      <div class="sch-weekbar">
        <div class="sch-weeknav">
          <label class="sch-field sch-dept-filter" for="sch-week-dept">
            <span class="sch-label">排班科室</span>
            <select
              id="sch-week-dept"
              class="sch-select"
              :value="deptId"
              :disabled="loading"
              @change="changeDept(($event.target as HTMLSelectElement).value)"
            >
              <option v-for="d in departments" :key="d.departmentId" :value="d.departmentId">
                {{ d.departmentName }}{{ d.status === 'ENABLED' ? '' : '（已停用）' }}
              </option>
            </select>
          </label>
          <button type="button" class="sch-btn" :disabled="loading" @click="goWeek(-1)">上一周</button>
          <button type="button" class="sch-btn" :disabled="loading" @click="goCurrentWeek">本周</button>
          <button type="button" class="sch-btn" :disabled="loading" @click="goWeek(1)">下一周</button>
          <div class="sch-weeklabel" aria-live="polite">{{ isoWeekLabel(weekCode) }}</div>
        </div>
        <div v-if="plan" class="sch-actions">
          <SchTag :label="planTag.label" :tone="planTag.tone" />
          <SchTag :label="planSource.label" :tone="planSource.tone" />
          <span class="sch-muted">第 {{ plan.revision }} 版 · 数据版本 v{{ plan.version }}</span>
        </div>
      </div>

      <template v-if="plan">
        <div class="sch-weekbar">
          <div class="sch-stats" aria-label="号源汇总">
            <div class="sch-stat"><span>班次</span><strong>{{ plan.scheduleCount }}</strong></div>
            <div class="sch-stat"><span>总号源</span><strong>{{ plan.totalCapacity }}</strong></div>
            <div class="sch-stat"><span>已约</span><strong>{{ plan.bookedCount }}</strong></div>
            <div class="sch-stat"><span>预留</span><strong>{{ plan.heldCount }}</strong></div>
            <div class="sch-stat" :title="plan.status === 'PUBLISHED' ? '按发布时段物理余量汇总（停约/停诊时段仍计入容量）' : ''">
              <span>余量</span><strong>{{ plan.status === 'CANCELLED' ? '—' : plan.remainingCount }}</strong>
            </div>
          </div>
          <div class="sch-actions">
            <template v-if="plan.status === 'DRAFT'">
              <button type="button" class="sch-btn-danger sch-btn-sm" @click="askDeletePlan">删除草稿</button>
              <button
                type="button"
                class="sch-btn-primary"
                :disabled="loading || plan.scheduleCount === 0"
                :title="plan.scheduleCount === 0 ? '周计划下没有可发布的排班' : ''"
                @click="askPublish"
              >
                发布本周
              </button>
            </template>
            <template v-else-if="plan.status === 'PUBLISHED'">
              <button type="button" class="sch-btn-danger sch-btn-sm" @click="askCancelPlan">整周下架</button>
            </template>
            <template v-else>
              <button type="button" class="sch-btn-primary" @click="askCreatePlan">新建周计划</button>
            </template>
          </div>
        </div>
        <p v-if="plan.status === 'DRAFT' && plan.scheduleCount === 0" class="sch-hint">
          草稿中还没有班次。点击单元格“＋ 添加”或右上角“添加班次”手工排班，也可通过 AI 生成或导入排班补充。
        </p>
        <div v-if="plan.status === 'CANCELLED'" class="sch-alert sch-alert-warn" role="status">
          <div>该周计划已下架，仅可查看。如需重新排班，请点击“新建周计划”创建新的草稿（版本号顺延）。</div>
        </div>
      </template>

      <div v-if="actionNotice" class="sch-alert" :class="'sch-alert-' + actionNotice.tone" role="alert">
        <div>{{ actionNotice.message }}</div>
        <button type="button" class="sch-alert-close" aria-label="关闭提示" @click="actionNotice = null">×</button>
      </div>

      <div v-if="conflict" id="sch-conflict-banner" class="sch-alert sch-alert-error" role="alert">
        <div>
          <div><strong>待处理冲突：</strong>{{ conflict.message }}</div>
          <div v-if="conflictSummary.length" class="sch-conflict-list">
            <span v-for="item in conflictSummary" :key="item" class="sch-conflict-chip">{{ item }}</span>
          </div>
          <div v-if="conflict.ids.length" class="sch-conflict-actions">
            <button type="button" class="sch-btn sch-btn-sm" @click="locateConflict">定位到冲突班次</button>
          </div>
        </div>
        <button type="button" class="sch-alert-close" aria-label="关闭冲突提示" @click="conflict = null; highlighted = []">×</button>
      </div>

      <div v-if="error && !loading" class="sch-alert sch-alert-error" role="alert">
        <div>{{ error }}</div>
        <button type="button" class="sch-btn sch-btn-sm" @click="retryInit">重试</button>
      </div>

      <!-- 首次进入时先等待科室和目标周初始化，避免用空科室创建草稿。 -->
      <SchSkeleton v-if="!loaded || loading" :rows="6" />

      <template v-else-if="!error">
        <div v-if="!plan" class="sch-empty">
          <strong>本周还没有进行中的周计划</strong>
          <span v-if="hasCancelledHistory">{{ currentDeptName }} · {{ isoWeekLabel(weekCode) }} 存在已下架的历史版本（不再自动展示）。新建后为草稿，可手工添加、AI 生成或导入排班。</span>
          <span v-else>{{ currentDeptName }} · {{ isoWeekLabel(weekCode) }} 尚未创建周计划。新建后为草稿，可手工添加、AI 生成或导入排班。</span>
          <div class="sch-empty-actions">
            <button type="button" class="sch-btn-primary" @click="askCreatePlan">新建周计划</button>
            <RouterLink
              class="sch-btn"
              :to="{ path: '/admin/scheduling/rules', query: { dept: deptId, week: weekCode } }"
            >
              AI 生成
            </RouterLink>
            <RouterLink
              class="sch-btn"
              :to="{ path: '/admin/scheduling/imports', query: { dept: deptId, week: weekCode } }"
            >
              导入排班
            </RouterLink>
          </div>
        </div>

        <template v-else>
          <div v-if="!calendarRows.length" class="sch-hint">
            暂无启用的班次模板，日历无法按班次分行。请先到
            <RouterLink to="/admin/scheduling/settings?tab=shifts">排班基础设置</RouterLink>
            维护并启用班次模板。
          </div>
          <div v-else class="sch-calendar-scroll">
            <div
              class="sch-calendar"
              :style="{ gridTemplateColumns: '78px repeat(7, minmax(118px, 1fr))' }"
              role="table"
              :aria-label="`${currentDeptName} ${weekCode} 周排班日历`"
            >
              <div class="sch-cal-cap" role="columnheader">班次</div>
              <div
                v-for="day in weekDays"
                :key="day.date"
                class="sch-cal-cap"
                :class="{ 'is-today': day.date === today }"
                role="columnheader"
              >
                <span>{{ day.weekday }}</span>
                <strong>{{ day.month }}/{{ day.day }}</strong>
              </div>
              <template v-for="row in calendarRows" :key="row.id">
                <div class="sch-cal-cap sch-cal-rowhead" role="rowheader">
                  <span>{{ row.name }}</span>
                  <small v-if="row.time">{{ row.time }}</small>
                  <small v-if="row.disabled">已停用</small>
                </div>
                <div
                  v-for="day in weekDays"
                  :key="row.id + '-' + day.date"
                  class="sch-cal-cell"
                  role="cell"
                >
                  <button
                    v-for="item in cellSchedules(day.date, row.id)"
                    :key="item.scheduleId"
                    type="button"
                    class="sch-card-btn"
                    :class="cardClass(item)"
                    :data-schedule-id="item.scheduleId"
                    :aria-label="`${item.doctorName} ${formatDateWeekday(item.workDate)} ${item.shiftPeriodName} ${item.roomName} ${formatFee(item.registrationFee)}`"
                    @click="openCard(item)"
                  >
                    <strong>{{ item.doctorName }}</strong>
                    <span class="sch-card-meta">{{ item.roomName }} · {{ formatFee(item.registrationFee) }}</span>
                    <span class="sch-card-meta">
                      {{ item.registrationLevelName }} ·
                      {{ item.status === 'PUBLISHED' && plan.status === 'PUBLISHED' ? '余 ' + item.remainingCount + '/' + item.totalCapacity : item.totalCapacity + ' 号' }}
                    </span>
                    <span v-if="showCardStatus(item)" class="sch-card-status">{{ cardStatusLabel(item) }}</span>
                    <span v-if="highlighted.includes(item.scheduleId)" class="sch-card-status">冲突</span>
                  </button>
                  <button
                    v-if="canEditPlan"
                    type="button"
                    class="sch-add-btn"
                    :aria-label="`添加 ${formatDateWeekday(day.date)} ${row.name} 班次`"
                    @click="openAdd(day.date, row.id)"
                  >
                    <span aria-hidden="true">＋</span><span>添加</span>
                  </button>
                </div>
              </template>
            </div>
          </div>
          <p class="sch-hint">
            <template v-if="canEditPlan">点击班次编辑，点击“＋ 添加”新增。草稿仅在管理端可见，发布前会复核门诊资格、时间冲突与号别价格。</template>
            <template v-else-if="plan.status === 'PUBLISHED'">点击班次查看详情、预约时段与余量，可执行停约、恢复或单班停诊。已有预约的时段停约只停止新约。</template>
            <template v-else>当前周计划已下架，班次与时段仅供查看。</template>
          </p>
        </template>
      </template>
    </section>

    <!-- 班次抽屉：新增/编辑 -->
    <SchDrawer
      :open="drawerOpen && drawerMode !== 'view'"
      :title="drawerTitle"
      :subtitle="drawerSubtitle"
      width="500px"
      :busy="sSaving"
      @close="drawerOpen = false"
    >
      <div v-if="missingResources.length" class="sch-alert sch-alert-warn" role="alert">
        <div>
          尚缺少：{{ missingResources.join('、') }}。请先到
          <RouterLink to="/admin/scheduling/settings">排班基础设置</RouterLink>
          或医护档案维护后再添加班次。
        </div>
      </div>
      <form id="sch-schedule-form" class="sch-form-grid" novalidate @submit.prevent="saveSchedule">
        <label class="sch-field" for="sch-sf-date">
          <span class="sch-label sch-field-required">出诊日期</span>
          <input
            id="sch-sf-date"
            v-model="sForm.workDate"
            type="date"
            :min="plan?.startDate"
            :max="plan?.endDate"
            :aria-invalid="!!sErrors.workDate"
          />
          <span v-if="sErrors.workDate" class="sch-field-error">{{ sErrors.workDate }}</span>
          <span v-else-if="plan" class="sch-field-hint">
            班次须落在本周计划内：{{ formatMonthDay(plan.startDate) }} 至 {{ formatMonthDay(plan.endDate) }}
          </span>
        </label>
        <label class="sch-field" for="sch-sf-shift">
          <span class="sch-label sch-field-required">班次模板</span>
          <select id="sch-sf-shift" v-model="sForm.shiftPeriodId" :aria-invalid="!!sErrors.shiftPeriodId">
            <option value="" disabled>请选择班次</option>
            <option
              v-for="o in formShiftOptions"
              :key="o.id"
              :value="o.id"
              :disabled="o.disabled"
            >
              {{ o.label }}
            </option>
          </select>
          <span v-if="sErrors.shiftPeriodId" class="sch-field-error">{{ sErrors.shiftPeriodId }}</span>
        </label>
        <label class="sch-field" for="sch-sf-doctor">
          <span class="sch-label sch-field-required">出诊医生</span>
          <select id="sch-sf-doctor" v-model="sForm.doctorId" :aria-invalid="!!sErrors.doctorId">
            <option value="" disabled>请选择医生</option>
            <option
              v-for="o in formDoctorOptions"
              :key="o.id"
              :value="o.id"
              :disabled="o.disabled"
            >
              {{ o.label }}
            </option>
          </select>
          <span v-if="sErrors.doctorId" class="sch-field-error">{{ sErrors.doctorId }}</span>
          <span v-else class="sch-field-hint">仅显示具备「{{ currentDeptName }}」门诊资格的在职医生。</span>
        </label>
        <label class="sch-field" for="sch-sf-room">
          <span class="sch-label sch-field-required">诊室</span>
          <select id="sch-sf-room" v-model="sForm.roomId" :aria-invalid="!!sErrors.roomId">
            <option value="" disabled>请选择诊室</option>
            <option
              v-for="o in formRoomOptions"
              :key="o.id"
              :value="o.id"
              :disabled="o.disabled"
            >
              {{ o.label }}
            </option>
          </select>
          <span v-if="sErrors.roomId" class="sch-field-error">{{ sErrors.roomId }}</span>
          <span v-else class="sch-field-hint">{{ currentDeptName }} 下启用的诊室。</span>
        </label>
        <label class="sch-field sch-span-2" for="sch-sf-level">
          <span class="sch-label sch-field-required">号别</span>
          <select
            id="sch-sf-level"
            v-model="sForm.registrationLevelId"
            :aria-invalid="!!sErrors.registrationLevelId"
          >
            <option value="" disabled>请选择号别</option>
            <option
              v-for="o in formLevelOptions"
              :key="o.id"
              :value="o.id"
              :disabled="o.disabled"
            >
              {{ o.label }}
            </option>
          </select>
          <span v-if="sErrors.registrationLevelId" class="sch-field-error">{{ sErrors.registrationLevelId }}</span>
          <span v-else-if="snapshotHint" class="sch-field-hint">{{ snapshotHint }}</span>
        </label>
        <label class="sch-field" for="sch-sf-duration">
          <span class="sch-label sch-field-required">时段时长（分钟）</span>
          <input
            id="sch-sf-duration"
            v-model="sForm.slotDurationMinutes"
            type="number"
            min="1"
            step="1"
            inputmode="numeric"
            :aria-invalid="!!sErrors.slotDurationMinutes"
          />
          <span v-if="sErrors.slotDurationMinutes" class="sch-field-error">{{ sErrors.slotDurationMinutes }}</span>
          <span v-else class="sch-field-hint">按该时长切分班次，须能整除班次总时长（默认 15）。</span>
        </label>
        <label class="sch-field" for="sch-sf-capacity">
          <span class="sch-label sch-field-required">每时段容量（人）</span>
          <input
            id="sch-sf-capacity"
            v-model="sForm.capacityPerSlot"
            type="number"
            min="1"
            step="1"
            inputmode="numeric"
            :aria-invalid="!!sErrors.capacityPerSlot"
          />
          <span v-if="sErrors.capacityPerSlot" class="sch-field-error">{{ sErrors.capacityPerSlot }}</span>
          <span v-else class="sch-field-hint">总号源 = 时段数 × 每时段容量（默认 1）。</span>
        </label>
        <label class="sch-field sch-span-2" for="sch-sf-remark">
          <span class="sch-label">备注</span>
          <textarea
            id="sch-sf-remark"
            v-model="sForm.remark"
            rows="2"
            maxlength="500"
            placeholder="选填，最多 500 字"
            :aria-invalid="!!sErrors.remark"
          ></textarea>
          <span v-if="sErrors.remark" class="sch-field-error">{{ sErrors.remark }}</span>
        </label>
      </form>
      <div v-if="sSubmitError" class="sch-alert sch-alert-error" role="alert">
        <div>{{ sSubmitError }}</div>
      </div>
      <template #footer>
        <button
          v-if="drawerMode === 'edit'"
          type="button"
          class="sch-btn-danger sch-btn-footer-left"
          :disabled="sSaving"
          @click="askDeleteSchedule"
        >
          删除班次
        </button>
        <button type="button" class="sch-btn" :disabled="sSaving" @click="drawerOpen = false">取消</button>
        <button
          type="submit"
          form="sch-schedule-form"
          class="sch-btn-primary"
          :disabled="sSaving || missingResources.length > 0"
        >
          <span v-if="sSaving" class="sch-spinner" aria-hidden="true"></span>
          {{ sSaving ? '保存中…' : drawerMode === 'add' ? '添加班次' : '保存修改' }}
        </button>
      </template>
    </SchDrawer>

    <!-- 班次抽屉：查看详情与时段 -->
    <SchDrawer
      :open="drawerOpen && drawerMode === 'view' && !!activeSchedule"
      :title="drawerTitle"
      :subtitle="drawerSubtitle"
      width="540px"
      @close="drawerOpen = false"
    >
      <template v-if="activeSchedule">
        <div class="sch-actions">
          <SchTag
            :label="scheduleStatusMeta(activeSchedule.status).label"
            :tone="scheduleStatusMeta(activeSchedule.status).tone"
          />
          <span class="sch-muted">班次 #{{ activeSchedule.scheduleId }} · 数据版本 v{{ activeSchedule.version }}</span>
        </div>
        <div v-if="plan?.status === 'CANCELLED'" class="sch-alert sch-alert-warn" role="status">
          <div>所属周计划已下架，该班次不再开放预约。</div>
        </div>
        <div v-else-if="activeSchedule.status === 'SUSPENDED'" class="sch-alert sch-alert-error" role="status">
          <div>该班次已停诊，所属时段已关闭，不能再预约。</div>
        </div>
        <div v-else-if="activeSchedule.status === 'CANCELLED'" class="sch-alert sch-alert-warn" role="status">
          <div>该班次已随周计划取消，时段不再开放预约。</div>
        </div>
        <div v-else-if="activeSchedule.status === 'FINISHED'" class="sch-alert sch-alert-info" role="status">
          <div>该班次已结束，仅保留记录供查询。</div>
        </div>

        <dl class="sch-detail-list">
          <div><dt>科室</dt><dd>{{ activeSchedule.departmentName }}</dd></div>
          <div><dt>出诊医生</dt><dd>{{ activeSchedule.doctorName }}</dd></div>
          <div><dt>诊室</dt><dd>{{ activeSchedule.roomName }}</dd></div>
          <div><dt>出诊日期</dt><dd>{{ formatDateWeekday(activeSchedule.workDate) }}</dd></div>
          <div>
            <dt>班次与时间</dt>
            <dd>
              {{ activeSchedule.shiftPeriodName }} ·
              {{ formatShanghaiTime(activeSchedule.startTime) }}–{{ formatShanghaiTime(activeSchedule.endTime) }}<span v-if="shiftDurationText(activeSchedule)" class="sch-muted">（{{ shiftDurationText(activeSchedule) }}）</span>
            </dd>
          </div>
          <div>
            <dt>号别与价格快照</dt>
            <dd>{{ activeSchedule.registrationLevelName }} · {{ formatFee(activeSchedule.registrationFee) }}</dd>
          </div>
          <div><dt>时段时长</dt><dd>{{ activeSchedule.slotDurationMinutes }} 分钟</dd></div>
          <div><dt>每时段容量</dt><dd>{{ activeSchedule.capacityPerSlot }} 人</dd></div>
          <div><dt>总号源</dt><dd>{{ activeSchedule.totalCapacity }}</dd></div>
          <div><dt>已约 / 预留</dt><dd>{{ activeSchedule.bookedCount }} / {{ activeSchedule.heldCount }}</dd></div>
          <div>
            <dt>剩余号源</dt>
            <dd>
              <template v-if="activeSchedule.status === 'PUBLISHED' && plan?.status === 'PUBLISHED'">{{ activeSchedule.remainingCount }}</template>
              <template v-else>—（当前不可预约）</template>
            </dd>
          </div>
          <div v-if="activeSchedule.remark" class="sch-detail-wide"><dt>备注</dt><dd>{{ activeSchedule.remark }}</dd></div>
        </dl>

        <hr class="sch-divider" />

        <div class="sch-card-head">
          <div class="sch-card-title">
            <h3>预约时段</h3>
            <p class="sch-muted">时段余量 = 容量 − 已约 − 预留；停约只停止新预约。</p>
          </div>
          <div class="sch-card-tools">
            <button
              type="button"
              class="sch-btn sch-btn-sm"
              :disabled="slotsLoading"
              @click="refreshSlots"
            >
              {{ slotsLoading ? '加载中…' : '刷新时段' }}
            </button>
          </div>
        </div>

        <div v-if="!canOperateSlots && activeSchedule.status === 'PUBLISHED'" class="sch-hint">
          所属周计划未处于已发布状态，时段仅供查看。
        </div>
        <div v-else-if="activeSchedule.status !== 'PUBLISHED'" class="sch-hint">
          仅已发布且未停诊的班次可以停约或恢复时段。
        </div>

        <div v-if="slotsError" class="sch-alert sch-alert-error" role="alert">
          <div>{{ slotsError }}</div>
          <button type="button" class="sch-btn sch-btn-sm" @click="refreshSlots">重试</button>
        </div>
        <SchSkeleton v-else-if="slotsLoading" :rows="4" />
        <div v-else-if="!slots.length" class="sch-empty">
          <strong>暂无时段</strong>
          <span>该班次下没有可显示的预约时段。</span>
        </div>
        <div v-else class="sch-slot-list">
          <div v-for="slot in slots" :key="slot.slotId" class="sch-slot-row">
            <div class="sch-slot-time">
              {{ formatShanghaiTime(slot.startTime) }}–{{ formatShanghaiTime(slot.endTime) }}
            </div>
            <div class="sch-slot-meta">
              <SchTag :label="slotStatusMeta(slot.status).label" :tone="slotStatusMeta(slot.status).tone" />
              <span class="sch-muted">
                余 {{ slot.remainingCount }} / {{ slot.capacity }} · 已约 {{ slot.bookedCount }} · 预留 {{ slot.heldCount }}
              </span>
            </div>
            <button
              v-if="canOperateSlots && (slot.status === 'OPEN' || slot.status === 'STOPPED')"
              type="button"
              class="sch-btn sch-btn-sm"
              @click="askSlotToggle(slot)"
            >
              {{ slot.status === 'OPEN' ? '停约' : '恢复' }}
            </button>
          </div>
        </div>
      </template>
      <template #footer>
        <button type="button" class="sch-btn" @click="drawerOpen = false">关闭</button>
        <button
          v-if="activeSchedule?.status === 'PUBLISHED' && isPublishedPlan"
          type="button"
          class="sch-btn-danger"
          @click="askSuspend"
        >
          停诊该班次
        </button>
      </template>
    </SchDrawer>

    <!-- 新建周计划 -->
    <SchModal
      :open="createPlanOpen"
      title="新建周计划"
      confirm-text="新建草稿"
      :busy="createPlanBusy"
      :error="createPlanError"
      @confirm="confirmCreatePlan"
      @close="createPlanOpen = false"
    >
      <p>将为以下科室与周次创建一个新的草稿周计划：</p>
      <dl class="sch-detail-list">
        <div><dt>科室</dt><dd>{{ currentDeptName }}</dd></div>
        <div><dt>周次</dt><dd>{{ weekCode }}</dd></div>
        <div><dt>日期范围</dt><dd>{{ weekDays[0]?.date }} 至 {{ weekDays[6]?.date }}</dd></div>
      </dl>
      <p class="sch-hint">新建后为草稿状态，仅管理端可见；可手工添加、AI 生成或批量导入班次，发布后患者端才能查询。</p>
    </SchModal>

    <!-- 发布确认 -->
    <SchModal
      :open="publishOpen"
      title="发布本周排班"
      confirm-text="确认发布"
      :busy="publishBusy"
      :error="publishError"
      @confirm="confirmPublish"
      @close="publishOpen = false"
    >
      <template v-if="plan">
        <dl class="sch-detail-list">
          <div><dt>科室</dt><dd>{{ currentDeptName }}</dd></div>
          <div><dt>周次</dt><dd>{{ weekCode }}</dd></div>
          <div><dt>日期范围</dt><dd>{{ plan.startDate }} 至 {{ plan.endDate }}</dd></div>
          <div><dt>班次数</dt><dd>{{ plan.scheduleCount }} 个</dd></div>
          <div><dt>总号源</dt><dd>{{ plan.totalCapacity }} 个</dd></div>
          <div><dt>数据版本</dt><dd>v{{ plan.version }}</dd></div>
        </dl>
        <p class="sch-hint">
          发布前将复核医生门诊资格、时间与诊室冲突以及号别标准价；发布后患者端可立即查询该周号源。若标准价已变化，需重新确认班次号别后再发布。
        </p>
      </template>
    </SchModal>

    <!-- 删除草稿周计划 -->
    <SchModal
      :open="deletePlanOpen"
      title="删除草稿周计划"
      tone="danger"
      confirm-text="确认删除"
      :busy="deletePlanBusy"
      :error="deletePlanError"
      @confirm="confirmDeletePlan"
      @close="deletePlanOpen = false"
    >
      <p>
        将删除 <strong>{{ currentDeptName }} · {{ weekCode }}</strong> 的草稿周计划，以及其中的
        {{ plan?.scheduleCount ?? 0 }} 个草稿班次和全部时段，操作不可恢复。
      </p>
      <p class="sch-muted">已关联排班任务或导入记录的草稿不允许删除。</p>
    </SchModal>

    <!-- 整周下架 -->
    <SchModal
      :open="cancelOpen"
      title="整周下架"
      tone="danger"
      confirm-text="确认下架"
      :busy="cancelBusy"
      :error="cancelError"
      @confirm="confirmCancelPlan"
      @close="cancelOpen = false"
    >
      <p>
        将下架 <strong>{{ currentDeptName }} · {{ weekCode }}</strong> 本周排班。未结束的已发布班次会被取消，并由预约模块联动处理已有预约与候补（关闭未支付缴费单、退款等），操作不可恢复。
      </p>
      <label class="sch-field" for="sch-cancel-reason">
        <span class="sch-label sch-field-required">下架原因（1～255 字）</span>
        <textarea
          id="sch-cancel-reason"
          v-model="cancelReason"
          rows="3"
          maxlength="255"
          placeholder="如：科室临时调整出诊安排"
        ></textarea>
        <span class="sch-field-hint">{{ cancelReason.length }} / 255</span>
      </label>
    </SchModal>

    <!-- 删除草稿班次 -->
    <SchModal
      :open="deleteScheduleOpen"
      title="删除草稿班次"
      tone="danger"
      confirm-text="删除班次"
      :busy="deleteScheduleBusy"
      :error="deleteScheduleError"
      @confirm="confirmDeleteSchedule"
      @close="deleteScheduleOpen = false"
    >
      <p v-if="activeSchedule">
        将从草稿中删除 <strong>{{ formatDateWeekday(activeSchedule.workDate) }} {{ activeSchedule.shiftPeriodName }} ·
        {{ activeSchedule.doctorName }}（{{ activeSchedule.roomName }}）</strong> 及其全部时段，操作不可恢复。
      </p>
    </SchModal>

    <!-- 单班停诊 -->
    <SchModal
      :open="suspendOpen"
      title="停诊该班次"
      tone="danger"
      confirm-text="确认停诊"
      :busy="suspendBusy"
      :error="suspendError"
      @confirm="confirmSuspend"
      @close="suspendOpen = false"
    >
      <template v-if="suspendTarget">
        <p>
          将停诊 <strong>{{ formatDateWeekday(suspendTarget.workDate) }} {{ suspendTarget.shiftPeriodName }} ·
          {{ suspendTarget.doctorName }}（{{ suspendTarget.roomName }}）</strong>。该班次全部时段会关闭，并由预约模块联动处理已有预约与候补（关闭未支付缴费单、按规则退款等），操作不可恢复。
        </p>
        <label class="sch-field" for="sch-suspend-reason">
          <span class="sch-label sch-field-required">停诊原因（1～255 字）</span>
          <textarea
            id="sch-suspend-reason"
            v-model="suspendReason"
            rows="3"
            maxlength="255"
            placeholder="如：医生临时请假"
          ></textarea>
          <span class="sch-field-hint">{{ suspendReason.length }} / 255</span>
        </label>
      </template>
    </SchModal>

    <!-- 单时段停约/恢复 -->
    <SchModal
      :open="!!slotConfirm"
      :title="slotConfirmCopy.title"
      :confirm-text="slotConfirmCopy.confirm"
      :tone="slotConfirm?.target === 'STOPPED' ? 'danger' : 'default'"
      :busy="slotBusy"
      :error="slotError"
      @confirm="confirmSlotToggle"
      @close="slotConfirm = null"
    >
      <p>{{ slotConfirmCopy.body }}</p>
    </SchModal>
  </div>
</template>

<style scoped>
.sch-dept-filter { min-width: 170px; }
.sch-weekbar { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
.sch-weeknav { display: flex; align-items: flex-end; gap: 8px; flex-wrap: wrap; }
.sch-weeknav .sch-btn { align-self: flex-end; }
.sch-weeklabel { font-weight: 650; font-size: 15px; align-self: center; padding-bottom: 8px; white-space: nowrap; }
.sch-conflict-list { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 6px; }
.sch-conflict-chip { background: #fff; border: 1px solid #efc4bf; border-radius: 6px; padding: 2px 8px; font-size: 12px; }
.sch-conflict-actions { margin-top: 8px; }
.sch-calendar-scroll { width: 100%; overflow-x: auto; }
.sch-calendar {
  display: grid;
  min-width: 860px;
  gap: 1px;
  background: #d9e6e4;
  border: 1px solid #d9e6e4;
  border-radius: 10px;
  overflow: hidden;
}
.sch-cal-cell {
  background: #fff;
  padding: 8px;
  min-height: 118px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  align-content: start;
  min-width: 0;
}
.sch-cal-cap {
  background: #f3f8f8;
  color: #4e7171;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 1px;
  padding: 10px 4px;
  font-size: 12px;
  text-align: center;
}
.sch-cal-cap strong { font-size: 14px; color: #2c5150; font-weight: 650; }
.sch-cal-cap.is-today { background: #e4f6f1; color: var(--sch-brand); }
.sch-cal-cap.is-today strong { color: var(--sch-brand); }
.sch-cal-rowhead { gap: 2px; font-weight: 600; color: #2c5150; font-size: 13px; }
.sch-cal-rowhead small { font-weight: 400; font-size: 11px; line-height: 1.3; }
.sch-card-btn {
  display: grid;
  gap: 2px;
  width: 100%;
  text-align: left;
  border: 0;
  border-left: 3px solid #32ad91;
  background: #def5ed;
  color: #0c6e5c;
  border-radius: 7px;
  padding: 8px 8px 8px 9px;
  font: inherit;
  cursor: pointer;
  line-height: 1.45;
  min-width: 0;
}
.sch-card-btn strong { font-size: 13px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.sch-card-meta { font-size: 12px; opacity: 0.9; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.sch-card-status { justify-self: start; font-size: 11px; font-weight: 600; background: rgba(255, 255, 255, 0.7); border-radius: 4px; padding: 0 5px; line-height: 18px; }
.sch-card-btn:hover { filter: brightness(0.97); }
.sch-card-btn.is-suspended { border-left-color: #d77067; background: #fdecea; color: #8c2119; }
.sch-card-btn.is-closed { border-left-color: #b7c6c5; background: #eef2f3; color: #556a6c; }
.sch-card-btn.is-conflict { outline: 3px solid #d77067; outline-offset: 1px; }
.sch-add-btn {
  border: 1px dashed #c7dbd8;
  background: #fff;
  color: #5c7c79;
  border-radius: 7px;
  padding: 7px;
  font: inherit;
  font-size: 12px;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  margin-top: auto;
  min-height: 34px;
}
.sch-add-btn:hover { border-color: #49ae9e; color: var(--sch-brand); background: #effbf7; }
.sch-card-btn:focus-visible,
.sch-add-btn:focus-visible { outline: 3px solid #40b8a766; outline-offset: 2px; }
.sch-slot-list { display: grid; gap: 8px; }
.sch-slot-row {
  display: grid;
  grid-template-columns: 96px minmax(0, 1fr) auto;
  gap: 8px 10px;
  align-items: center;
  padding: 10px 12px;
  border: 1px solid var(--sch-line);
  border-radius: 9px;
  background: #fbfdfd;
}
.sch-slot-time { font-weight: 650; font-variant-numeric: tabular-nums; }
.sch-slot-meta { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 8px; min-width: 0; }
.sch-btn-footer-left { margin-right: auto; }
@media (max-width: 480px) {
  .sch-slot-row { grid-template-columns: minmax(0, 1fr) auto; }
  .sch-slot-meta { grid-column: 1 / -1; }
}
@media (max-width: 620px) {
  .sch-weeknav .sch-btn { flex: 1 1 auto; }
  .sch-weeklabel { width: 100%; padding-bottom: 0; }
}
</style>
