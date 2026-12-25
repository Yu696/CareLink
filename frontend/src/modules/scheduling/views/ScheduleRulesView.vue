<script setup lang="ts">
/**
 * 排班规则与 AI 生成（P1 · /admin/scheduling/rules）
 * 规则维护（S009～S013）、AI 解析（S014）、目标草稿生成（S017 / S021）与任务轮询（S031）。
 * 页面并列显示规则原文与解析结果；解析失败显示 parseMessage。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  ApiError,
  createIdempotencyGuard,
  levelApi,
  listDepartmentDoctors,
  lookupApi,
  roomApi,
  ruleApi,
  scheduleApi,
  shiftApi,
  weekPlanApi,
} from '../api'
import type {
  ClinicRoom,
  DepartmentView,
  DoctorView,
  EnableStatus,
  GenerationTask,
  RegistrationLevel,
  ScheduleRule,
  ShiftPeriod,
  WeekPlan,
} from '../types'
import {
  currentIsoWeekCode,
  errorMessage,
  formatFee,
  formatMonthDay,
  isIsoWeekCode,
  parseStatusMeta,
  taskStatusMeta,
  enableMeta,
} from '../helpers'
import SchDrawer from '../components/SchDrawer.vue'
import SchModal from '../components/SchModal.vue'
import SchSkeleton from '../components/SchSkeleton.vue'
import SchTag from '../components/SchTag.vue'
import '../scheduling.css'

const route = useRoute()

const PAGE_SIZE = 8
const wait = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms))

function resetErrors(target: Record<string, string>) {
  for (const key of Object.keys(target)) delete target[key]
}

/* ------------------------------ 基础字典（科室 / 诊室 / 班次 / 号别） ------------------------------ */

const departments = ref<DepartmentView[]>([])
const allRooms = ref<ClinicRoom[]>([])
const allShifts = ref<ShiftPeriod[]>([])
const allLevels = ref<RegistrationLevel[]>([])
const lookupsError = ref('')

const enabledLevels = computed(() => allLevels.value.filter((l) => l.status === 'ENABLED'))

async function loadLookups() {
  lookupsError.value = ''
  try {
    const [deptList, roomList, shiftList, levelList] = await Promise.all([
      lookupApi.departments(),
      roomApi.list(),
      shiftApi.list(),
      levelApi.list(),
    ])
    departments.value = deptList
    allRooms.value = roomList
    allShifts.value = shiftList
    allLevels.value = levelList
    ensureLevelId()
    const qDept = typeof route.query.dept === 'string' ? route.query.dept : ''
    if (filterDept.value && !deptList.some((d) => d.departmentId === filterDept.value)) {
      filterDept.value = ''
    }
    if (qDept && deptList.some((d) => d.departmentId === qDept)) filterDept.value = qDept
  } catch (e) {
    lookupsError.value = errorMessage(e)
  }
}

const deptName = (id: string) =>
  departments.value.find((d) => d.departmentId === id)?.departmentName ?? `科室 ${id}`
const roomName = (id: string) =>
  allRooms.value.find((r) => r.roomId === id)?.name ?? `诊室 ${id}`
const shiftName = (id: string) =>
  allShifts.value.find((s) => s.shiftPeriodId === id)?.name ?? `班次 ${id}`

/* ------------------------------ 规则列表（S009） ------------------------------ */

const rules = ref<ScheduleRule[]>([])
const total = ref(0)
const page = ref(1)
const listLoading = ref(false)
const listError = ref('')

const filterDept = ref(typeof route.query.dept === 'string' ? route.query.dept : '')
const filterWeek = ref(isIsoWeekCode(route.query.week) ? route.query.week : '')
const filterStatus = ref<'' | EnableStatus>('')
const keyword = ref('')

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / PAGE_SIZE)))

async function loadRules() {
  listLoading.value = true
  listError.value = ''
  try {
    const res = await ruleApi.list({
      departmentId: filterDept.value || undefined,
      weekCode: filterWeek.value.trim() || undefined,
      status: filterStatus.value || undefined,
      keyword: keyword.value.trim() || undefined,
      page: page.value,
      size: PAGE_SIZE,
    })
    rules.value = res.items
    total.value = res.total
    if (page.value > totalPages.value) {
      page.value = totalPages.value
      return loadRules()
    }
    const stillVisible = current.value && res.items.some((r) => r.ruleId === current.value?.ruleId)
    if (!stillVisible) {
      if (res.items.length) await selectRule(res.items[0].ruleId)
      else clearSelection()
    }
  } catch (e) {
    listError.value = errorMessage(e)
  } finally {
    listLoading.value = false
  }
}

function search() {
  page.value = 1
  void loadRules()
}

function clearFilters() {
  filterDept.value = ''
  filterWeek.value = ''
  filterStatus.value = ''
  keyword.value = ''
  page.value = 1
  void loadRules()
}

function goPage(next: number) {
  if (next < 1 || next > totalPages.value) return
  page.value = next
  void loadRules()
}

/* ------------------------------ 规则详情与解析结果 ------------------------------ */

const current = ref<ScheduleRule | null>(null)
const detailLoading = ref(false)
const detailError = ref('')
const doctorList = ref<DoctorView[]>([])

const doctorMap = computed(
  () => new Map(doctorList.value.map((d) => [d.doctorId, d.doctorName ?? `医生 ${d.doctorId}`])),
)
const doctorName = (id: string) => doctorMap.value.get(id) ?? `医生 ${id}`

const parsed = computed(() => current.value?.parsedRule ?? null)
const currentParseTag = computed(() => parseStatusMeta(current.value?.parseStatus))
const currentEnableTag = computed(() => enableMeta(current.value?.status))

function clearSelection() {
  stopPolling()
  current.value = null
  task.value = null
  genError.value = ''
  parseError.value = ''
  planInfo.value = { loading: false, plan: null, error: '' }
  doctorList.value = []
}

async function selectRule(ruleId: string, forceResetTask = false) {
  if (forceResetTask || current.value?.ruleId !== ruleId) {
    stopPolling()
    task.value = null
    taskContext.value = null
    genError.value = ''
    parseError.value = ''
    if (forceResetTask) parseError.value = ''
  }
  detailError.value = ''
  const fromList = rules.value.find((r) => r.ruleId === ruleId)
  if (fromList) current.value = fromList
  detailLoading.value = true
  try {
    const detail = await ruleApi.detail(ruleId)
    if (current.value?.ruleId !== ruleId) return
    current.value = detail
  } catch (e) {
    detailError.value = errorMessage(e)
  } finally {
    detailLoading.value = false
  }
  ensureLevelId()
  await Promise.all([loadRuleDoctors(ruleId), loadPlanInfo(ruleId)])
}

async function loadRuleDoctors(ruleId: string) {
  const rule = current.value
  if (!rule || rule.ruleId !== ruleId) return
  try {
    const list = await listDepartmentDoctors(rule.departmentId)
    if (current.value?.ruleId === ruleId) doctorList.value = list
  } catch {
    if (current.value?.ruleId === ruleId) doctorList.value = []
  }
}

/* ------------------------------ 目标周计划检查 ------------------------------ */

const planInfo = ref<{ loading: boolean; plan: WeekPlan | null; error: string }>({
  loading: false,
  plan: null,
  error: '',
})

async function loadPlanInfo(ruleId?: string) {
  const rule = current.value
  if (!rule || (ruleId && rule.ruleId !== ruleId)) return
  planInfo.value = { loading: true, plan: null, error: '' }
  try {
    const res = await weekPlanApi.list({
      departmentId: rule.departmentId,
      weekCode: rule.weekCode,
      page: 1,
      size: 20,
    })
    if (current.value?.ruleId !== rule.ruleId) return
    const active =
      res.items.find((p) => p.status === 'PUBLISHED') ??
      res.items.find((p) => p.status === 'DRAFT') ??
      res.items.find((p) => p.status === 'CANCELLED') ??
      null
    planInfo.value = { loading: false, plan: active, error: '' }
  } catch (e) {
    if (current.value?.ruleId === rule.ruleId) {
      planInfo.value = { loading: false, plan: null, error: errorMessage(e) }
    }
  }
}

const targetPlanText = computed(() => {
  if (planInfo.value.loading) return ''
  if (planInfo.value.error) return ''
  const plan = planInfo.value.plan
  if (!plan) return '将自动创建该周的新草稿周计划并写入生成的排班。'
  if (plan.status === 'PUBLISHED') {
    return `该科室该周已存在已发布周计划（${plan.scheduleCount} 个班次），不能生成草稿。请先整周下架或选择其他周次。`
  }
  if (plan.status === 'DRAFT') {
    return `将写入现有草稿周计划（当前 ${plan.scheduleCount} 个班次，v${plan.version}）；生成成功后将整体替换当前草稿。`
  }
  return '原周计划已下架，将自动创建新的草稿周计划（版本号顺延）并写入生成的排班。'
})

/* ------------------------------ 解析 S014 ------------------------------ */

const parseGuard = createIdempotencyGuard()
const parsing = ref(false)
const parseError = ref('')

async function parseRule() {
  const rule = current.value
  if (!rule || parsing.value) return
  if (rule.status !== 'ENABLED') {
    parseError.value = '已停用的规则不能执行解析，请先启用后再解析。'
    return
  }
  parsing.value = true
  parseError.value = ''
  genError.value = ''
  // 规则版本已变化或即将重新解析：清除上一次生成任务，避免展示过期结果
  stopPolling()
  task.value = null
  taskContext.value = null
  const ruleId = rule.ruleId
  try {
    const key = parseGuard.keyFor(`${rule.ruleId}:${rule.version}`)
    const updated = await ruleApi.parse(rule.ruleId, key)
    parseGuard.clear()
    if (current.value?.ruleId === ruleId) current.value = updated
    rules.value = rules.value.map((r) => (r.ruleId === updated.ruleId ? updated : r))
    if (updated.parseStatus === 'SUCCESS') ElMessage.success('规则解析成功，可继续生成草稿')
    else ElMessage.warning('规则解析未通过校验，请查看解析结果中的失败原因')
    await loadPlanInfo(ruleId)
  } catch (e) {
    parseError.value = errorMessage(e)
    // 后端解析失败时仍会落库 parseStatus / parseMessage，刷新详情展示失败原因
    try {
      const refreshed = await ruleApi.detail(ruleId)
      if (current.value?.ruleId === ruleId) current.value = refreshed
      rules.value = rules.value.map((r) => (r.ruleId === refreshed.ruleId ? refreshed : r))
    } catch {
      /* 保留原规则状态 */
    }
  } finally {
    parsing.value = false
  }
}

/* ------------------------------ 规则新增 / 编辑抽屉 ------------------------------ */

const ruleDrawer = ref(false)
const ruleEditing = ref<ScheduleRule | null>(null)
const ruleForm = reactive({ name: '', departmentId: '', weekCode: '', contentText: '' })
const ruleErrors = reactive<Record<string, string>>({})
const ruleSaving = ref(false)
const ruleSubmitError = ref('')
const ruleGuard = createIdempotencyGuard()

function openRuleCreate() {
  ruleEditing.value = null
  ruleForm.name = ''
  ruleForm.departmentId =
    filterDept.value || departments.value.find((d) => d.status === 'ENABLED')?.departmentId || ''
  const queryWeek = typeof route.query.week === 'string' && isIsoWeekCode(route.query.week) ? route.query.week : ''
  ruleForm.weekCode = isIsoWeekCode(filterWeek.value.trim())
    ? filterWeek.value.trim()
    : queryWeek || currentIsoWeekCode()
  ruleForm.contentText = ''
  resetErrors(ruleErrors)
  ruleSubmitError.value = ''
  ruleGuard.clear()
  ruleDrawer.value = true
}

function openRuleEdit(row: ScheduleRule) {
  ruleEditing.value = row
  ruleForm.name = row.name
  ruleForm.departmentId = row.departmentId
  ruleForm.weekCode = row.weekCode
  ruleForm.contentText = row.contentText
  resetErrors(ruleErrors)
  ruleSubmitError.value = ''
  ruleDrawer.value = true
}

function validateRuleForm(): boolean {
  resetErrors(ruleErrors)
  const name = ruleForm.name.trim()
  if (!name) ruleErrors.name = '请输入规则名称'
  else if (name.length > 100) ruleErrors.name = '规则名称不能超过 100 个字符'
  if (!ruleEditing.value) {
    if (!ruleForm.departmentId) ruleErrors.departmentId = '请选择科室'
    const week = ruleForm.weekCode.trim()
    if (!week) ruleErrors.weekCode = '请输入 ISO 周次，如 2027-W08'
    else if (!isIsoWeekCode(week)) ruleErrors.weekCode = '周次格式须为 ISO 周，如 2027-W08'
  }
  if (!ruleForm.contentText.trim()) ruleErrors.contentText = '请输入排班规则原文'
  return Object.keys(ruleErrors).length === 0
}

async function saveRule() {
  if (ruleSaving.value || !validateRuleForm()) return
  ruleSaving.value = true
  ruleSubmitError.value = ''
  try {
    if (ruleEditing.value) {
      const updated = await ruleApi.update(ruleEditing.value.ruleId, {
        name: ruleForm.name.trim(),
        contentText: ruleForm.contentText.trim(),
        version: ruleEditing.value.version,
      })
      ruleDrawer.value = false
      ElMessage.success(
        updated.parseStatus === 'PENDING'
          ? '规则已保存；原文变化已清除旧解析结果，请重新解析'
          : '规则已保存',
      )
      await loadRules()
      await selectRule(updated.ruleId, true)
    } else {
      const payload = {
        name: ruleForm.name.trim(),
        departmentId: ruleForm.departmentId,
        weekCode: ruleForm.weekCode.trim(),
        contentText: ruleForm.contentText.trim(),
      }
      const created = await ruleApi.create(payload, ruleGuard.keyFor(JSON.stringify(payload)))
      ruleGuard.clear()
      ruleDrawer.value = false
      ElMessage.success('规则已新增，请解析后再生成草稿')
      page.value = 1
      await loadRules()
      if (!rules.value.some((r) => r.ruleId === created.ruleId)) {
        // 新规则不在当前筛选范围时放宽筛选，确保可立即查看与解析
        filterDept.value = ''
        filterWeek.value = ''
        filterStatus.value = ''
        keyword.value = ''
        await loadRules()
      }
      await selectRule(created.ruleId)
    }
  } catch (e) {
    ruleSubmitError.value = errorMessage(e)
  } finally {
    ruleSaving.value = false
  }
}

/* ------------------------------ 规则启停 S013 ------------------------------ */

const ruleToggleOpen = ref(false)
const ruleToggleBusy = ref(false)
const ruleToggleError = ref('')
const ruleToggleTarget = ref<ScheduleRule | null>(null)

const ruleToggleCopy = computed(() => {
  const rule = ruleToggleTarget.value
  if (!rule) return { enabling: true, title: '', body: '', confirm: '确认' }
  const enabling = rule.status !== 'ENABLED'
  return {
    enabling,
    title: `${enabling ? '启用' : '停用'}规则「${rule.name}」`,
    body: enabling
      ? '启用后，该规则可执行解析并用于生成草稿周计划。'
      : '停用后，该规则不能再解析或用于生成排班；已生成的草稿不受影响。',
    confirm: enabling ? '确认启用' : '确认停用',
  }
})

function askRuleToggle(row: ScheduleRule) {
  ruleToggleTarget.value = row
  ruleToggleError.value = ''
  ruleToggleOpen.value = true
}

async function confirmRuleToggle() {
  const target = ruleToggleTarget.value
  if (!target || ruleToggleBusy.value) return
  const next: EnableStatus = target.status === 'ENABLED' ? 'DISABLED' : 'ENABLED'
  ruleToggleBusy.value = true
  ruleToggleError.value = ''
  try {
    const updated = await ruleApi.changeStatus(target.ruleId, next, target.version)
    ruleToggleTarget.value = null
    ruleToggleOpen.value = false
    ElMessage.success(next === 'ENABLED' ? '规则已启用' : '规则已停用')
    rules.value = rules.value.map((r) => (r.ruleId === updated.ruleId ? updated : r))
    if (current.value?.ruleId === updated.ruleId) current.value = updated
    await loadRules()
  } catch (e) {
    ruleToggleError.value = errorMessage(e)
  } finally {
    ruleToggleBusy.value = false
  }
}

/* ------------------------------ 生成草稿 S017 / S021 / S031 ------------------------------ */

const levelId = ref('')
const generating = ref(false)
const genError = ref('')
const task = ref<GenerationTask | null>(null)
const taskContext = ref<{ deptId: string; weekCode: string } | null>(null)
const generateOpen = ref(false)
const generateGuard = createIdempotencyGuard()
const planGuard = createIdempotencyGuard()
let pollToken = 0

function ensureLevelId() {
  if (!enabledLevels.value.some((l) => l.registrationLevelId === levelId.value)) {
    levelId.value = enabledLevels.value[0]?.registrationLevelId ?? ''
  }
}

watch(enabledLevels, () => ensureLevelId())

function stopPolling() {
  pollToken += 1
}

const taskTag = computed(() => taskStatusMeta(task.value?.status))

const canGenerate = computed(() => {
  const rule = current.value
  if (!rule) return false
  if (rule.status !== 'ENABLED' || rule.parseStatus !== 'SUCCESS' || !rule.parsedRule) return false
  if (generating.value || parsing.value) return false
  if (planInfo.value.loading || planInfo.value.error) return false
  if (planInfo.value.plan?.status === 'PUBLISHED') return false
  if (!enabledLevels.value.some((l) => l.registrationLevelId === levelId.value)) return false
  return true
})

function validateGenerateReady(): boolean {
  const rule = current.value
  if (!rule) return false
  if (rule.status !== 'ENABLED') {
    genError.value = '规则已停用，不能生成排班草稿。'
    return false
  }
  if (rule.parseStatus !== 'SUCCESS' || !rule.parsedRule) {
    genError.value = '请先成功解析规则后再生成草稿。'
    return false
  }
  if (planInfo.value.error) {
    genError.value = '目标周计划检查失败：' + planInfo.value.error
    return false
  }
  if (planInfo.value.loading) {
    genError.value = '正在检查目标周计划，请稍候重试。'
    return false
  }
  if (planInfo.value.plan?.status === 'PUBLISHED') {
    genError.value = '该科室该周已存在已发布周计划，不能生成草稿。请先整周下架或选择其他周次。'
    return false
  }
  if (!enabledLevels.value.some((l) => l.registrationLevelId === levelId.value)) {
    genError.value = '请选择启用中的号别。'
    return false
  }
  return true
}

function askGenerate() {
  genError.value = ''
  if (!validateGenerateReady()) return
  const plan = planInfo.value.plan
  if (plan && plan.status === 'DRAFT' && plan.scheduleCount > 0) {
    generateOpen.value = true
    return
  }
  void runGenerate()
}

function confirmGenerateOverwrite() {
  generateOpen.value = false
  void runGenerate()
}

async function pollTask(taskId: string) {
  const myToken = ++pollToken
  for (let i = 0; i < 60; i += 1) {
    if (pollToken !== myToken) return
    try {
      const latest = await scheduleApi.task(taskId)
      if (pollToken !== myToken) return
      task.value = latest
      if (latest.status === 'SUCCESS') {
        ElMessage.success('排班草稿已生成')
        return
      }
      if (latest.status === 'FAILED') {
        genError.value = latest.errorMessage || '排班生成失败，请调整规则或号别后重试。'
        return
      }
    } catch (e) {
      if (pollToken !== myToken) return
      genError.value = '查询生成任务状态失败：' + errorMessage(e)
      return
    }
    await wait(1000)
  }
  if (pollToken === myToken) {
    genError.value = '任务仍在处理中，请稍候重新点击生成按钮或刷新查看。'
  }
}

async function runGenerate() {
  const rule = current.value
  if (!rule || generating.value) return
  if (!validateGenerateReady()) return
  generating.value = true
  genError.value = ''
  parseError.value = ''
  stopPolling()
  task.value = null
  taskContext.value = { deptId: rule.departmentId, weekCode: rule.weekCode }
  const ruleId = rule.ruleId
  try {
    let plan = planInfo.value.plan && planInfo.value.plan.status === 'DRAFT' ? planInfo.value.plan : null
    if (!plan) {
      const payload = { departmentId: rule.departmentId, weekCode: rule.weekCode }
      plan = await weekPlanApi.create(payload, planGuard.keyFor(JSON.stringify(payload)))
      planGuard.clear()
    }
    const body = { ruleId: rule.ruleId, registrationLevelId: levelId.value, version: plan.version }
    const fingerprint = JSON.stringify({ planId: plan.weekPlanId, ...body })
    const created = await weekPlanApi.generate(plan.weekPlanId, body, generateGuard.keyFor(fingerprint))
    generateGuard.clear()
    if (current.value?.ruleId !== ruleId) return
    task.value = created
    if (created.status === 'SUCCESS') {
      ElMessage.success('排班草稿已生成')
    } else if (created.status === 'FAILED') {
      genError.value = created.errorMessage || '排班生成失败，请调整规则或号别后重试。'
    } else {
      await pollTask(created.taskId)
    }
  } catch (e) {
    const err = e as ApiError
    genError.value = errorMessage(e)
    if (err.code === 409 && /运行中|进行中/.test(err.message)) {
      genError.value = '该周计划已有生成任务在运行中，请稍后刷新目标周计划状态后再试。'
    }
  } finally {
    generating.value = false
    await loadPlanInfo(ruleId)
  }
}

const taskSummary = computed(() => task.value?.resultSummary ?? null)

function goWeekQuery() {
  const ctx = taskContext.value
  return ctx ? { path: '/admin/scheduling', query: { dept: ctx.deptId, week: ctx.weekCode } } : '/admin/scheduling'
}

const backWeekQuery = computed(() => {
  const query: Record<string, string> = {}
  if (typeof route.query.dept === 'string' && route.query.dept) query.dept = route.query.dept
  if (typeof route.query.week === 'string' && route.query.week) query.week = route.query.week
  return { path: '/admin/scheduling', query }
})

onMounted(async () => {
  await loadLookups()
  filterDept.value = typeof route.query.dept === 'string' ? route.query.dept : ''
  filterWeek.value = isIsoWeekCode(route.query.week) ? route.query.week : ''
  ensureLevelId()
  await loadRules()
})

onBeforeUnmount(() => stopPolling())
</script>

<template>
  <div class="sch-page">
    <div class="sch-head">
      <div class="sch-head-main">
        <h1>排班规则</h1>
        <p class="sch-head-sub">编写自然语言排班规则，调用公共 AI 解析为结构化需求，再生成可预览的周计划草稿。</p>
      </div>
      <div class="sch-actions">
        <RouterLink class="sch-btn" :to="backWeekQuery">返回周排班</RouterLink>
      </div>
    </div>

    <section class="sch-card">
      <form class="sch-toolbar" @submit.prevent="search">
        <label class="sch-field sch-filter" for="sch-rule-filter-dept">
          <span class="sch-label">科室</span>
          <select id="sch-rule-filter-dept" v-model="filterDept" class="sch-select" @change="search">
            <option value="">全部科室</option>
            <option v-for="d in departments" :key="d.departmentId" :value="d.departmentId">
              {{ d.departmentName }}{{ d.status === 'ENABLED' ? '' : '（已停用）' }}
            </option>
          </select>
        </label>
        <label class="sch-field sch-filter" for="sch-rule-filter-week">
          <span class="sch-label">周次</span>
          <input id="sch-rule-filter-week" v-model="filterWeek" placeholder="如 2027-W08" maxlength="8" />
        </label>
        <label class="sch-field sch-filter" for="sch-rule-filter-status">
          <span class="sch-label">状态</span>
          <select id="sch-rule-filter-status" v-model="filterStatus" class="sch-select" @change="search">
            <option value="">全部状态</option>
            <option value="ENABLED">启用</option>
            <option value="DISABLED">停用</option>
          </select>
        </label>
        <label class="sch-field sch-grow sch-filter" for="sch-rule-filter-keyword">
          <span class="sch-label">关键词</span>
          <input id="sch-rule-filter-keyword" v-model="keyword" placeholder="按规则名称或原文搜索" maxlength="100" />
        </label>
        <button type="submit" class="sch-btn" :disabled="listLoading">查询</button>
        <button type="button" class="sch-btn-text" :disabled="listLoading" @click="clearFilters">清空</button>
        <button type="button" class="sch-btn-primary" @click="openRuleCreate">新增规则</button>
      </form>

      <div v-if="lookupsError" class="sch-alert sch-alert-error" role="alert">
        <div>科室、诊室、班次或号别数据加载失败：{{ lookupsError }}</div>
        <button type="button" class="sch-btn sch-btn-sm" @click="loadLookups">重试</button>
      </div>
      <div v-if="listError" class="sch-alert sch-alert-error" role="alert">
        <div>{{ listError }}</div>
        <button type="button" class="sch-btn sch-btn-sm" @click="loadRules">重试</button>
      </div>

      <SchSkeleton v-if="listLoading" :rows="4" />
      <div v-else-if="!rules.length" class="sch-empty">
        <strong>暂无排班规则</strong>
        <span>
          {{ filterDept || filterWeek || filterStatus || keyword ? '没有符合条件的规则，试试调整筛选条件。' : '先新增一条自然语言排班规则，解析成功后即可生成周计划草稿。' }}
        </span>
        <div class="sch-empty-actions">
          <button type="button" class="sch-btn-primary" @click="openRuleCreate">新增规则</button>
        </div>
      </div>
      <template v-else>
        <div class="sch-table-wrap">
          <table class="sch-table">
            <thead>
              <tr>
                <th scope="col">规则名称</th>
                <th scope="col">科室</th>
                <th scope="col">周次</th>
                <th scope="col">解析状态</th>
                <th scope="col">状态</th>
                <th scope="col">版本</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="row in rules"
                :key="row.ruleId"
                :class="{ 'is-selected': current?.ruleId === row.ruleId }"
              >
                <td class="sch-wrap"><strong>{{ row.name }}</strong></td>
                <td>{{ deptName(row.departmentId) }}</td>
                <td>{{ row.weekCode }}</td>
                <td>
                  <SchTag
                    :label="parseStatusMeta(row.parseStatus).label"
                    :tone="parseStatusMeta(row.parseStatus).tone"
                  />
                </td>
                <td>
                  <SchTag :label="enableMeta(row.status).label" :tone="enableMeta(row.status).tone" />
                </td>
                <td class="sch-num">v{{ row.version }}</td>
                <td>
                  <div class="sch-ops">
                    <button type="button" class="sch-btn sch-btn-sm" @click="selectRule(row.ruleId)">查看</button>
                    <button type="button" class="sch-btn sch-btn-sm" @click="openRuleEdit(row)">编辑</button>
                    <button type="button" class="sch-btn sch-btn-sm" @click="askRuleToggle(row)">
                      {{ row.status === 'ENABLED' ? '停用' : '启用' }}
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="sch-pager">
          <small>共 {{ total }} 条规则 · 第 {{ page }} / {{ totalPages }} 页</small>
          <div class="sch-actions">
            <button type="button" class="sch-btn sch-btn-sm" :disabled="page <= 1 || listLoading" @click="goPage(page - 1)">
              上一页
            </button>
            <button
              type="button"
              class="sch-btn sch-btn-sm"
              :disabled="page >= totalPages || listLoading"
              @click="goPage(page + 1)"
            >
              下一页
            </button>
          </div>
        </div>
      </template>
    </section>

    <div v-if="current" class="sch-rule-grid">
      <!-- 左：规则原文 -->
      <section class="sch-card" aria-label="规则原文">
        <div class="sch-card-head">
          <div class="sch-card-title">
            <h2>规则原文</h2>
            <p class="sch-muted">{{ deptName(current.departmentId) }} · {{ current.weekCode }} · 版本号 v{{ current.version }}</p>
          </div>
          <div class="sch-card-tools">
            <SchTag :label="currentParseTag.label" :tone="currentParseTag.tone" />
            <SchTag :label="currentEnableTag.label" :tone="currentEnableTag.tone" />
          </div>
        </div>
        <h3>{{ current.name }}</h3>
        <div class="sch-rule-text">{{ current.contentText }}</div>
        <small v-if="detailLoading" role="status">正在刷新规则详情…</small>
        <div v-if="detailError" class="sch-alert sch-alert-error" role="alert">
          <div>规则详情刷新失败：{{ detailError }}，当前显示列表中已加载的内容。</div>
          <button type="button" class="sch-btn sch-btn-sm" @click="selectRule(current.ruleId)">重试</button>
        </div>
        <div v-if="parseError" class="sch-alert sch-alert-error" role="alert">
          <div>{{ parseError }}</div>
          <button type="button" class="sch-alert-close" aria-label="关闭提示" @click="parseError = ''">×</button>
        </div>
        <div class="sch-actions">
          <button type="button" class="sch-btn" :disabled="parsing || generating" @click="openRuleEdit(current)">编辑规则</button>
          <button
            type="button"
            class="sch-btn-primary"
            :disabled="parsing || generating || current.status !== 'ENABLED'"
            @click="parseRule"
          >
            <span v-if="parsing" class="sch-spinner" aria-hidden="true"></span>
            {{ parsing ? '正在解析…' : current.parseStatus === 'SUCCESS' ? '重新解析规则' : '解析排班规则' }}
          </button>
          <button type="button" class="sch-btn-text" :disabled="parsing || generating" @click="askRuleToggle(current)">
            {{ current.status === 'ENABLED' ? '停用规则' : '启用规则' }}
          </button>
        </div>
        <p class="sch-hint">
          解析会调用公共 AI（AI-002），原文中的医生姓名、诊室与班次编码会自动脱敏为代号后再调用；解析失败原因会显示在右侧解析结果中。
          <template v-if="current.status !== 'ENABLED'"> 当前规则已停用，启用后才能解析。</template>
        </p>
      </section>

      <!-- 右：解析结果与生成 -->
      <section class="sch-card" aria-label="解析结果">
        <div class="sch-card-head">
          <div class="sch-card-title">
            <h2>解析结果</h2>
            <p class="sch-muted">核对结构化需求后再生成草稿；草稿生成后仍可在周排班中逐班调整。</p>
          </div>
        </div>

        <div v-if="current.parseStatus === 'PENDING'" class="sch-empty">
          <strong>尚未解析</strong>
          <span>核对左侧规则原文后，点击“解析排班规则”调用 AI 生成结构化结果。</span>
        </div>

        <div v-else-if="current.parseStatus === 'FAILED'" class="sch-alert sch-alert-error" role="alert">
          <div>
            <div><strong>解析失败：</strong>{{ current.parseMessage || 'AI 输出未通过校验，请调整规则原文后重试。' }}</div>
            <div class="sch-rule-tip">可检查原文中的日期范围、班次名称、医生姓名与诊室名称是否与院内配置一致，修改后重新解析。</div>
          </div>
        </div>

        <div v-else-if="current.parseStatus === 'SUCCESS' && !parsed" class="sch-alert sch-alert-warn" role="status">
          <div>解析状态为成功但未返回结构化结果，请点击“重新解析规则”。</div>
        </div>

        <template v-else-if="parsed">
          <div v-if="parsed.generationDefaults" class="sch-result-block">
            <h3>生成默认值</h3>
            <dl class="sch-detail-list">
              <div><dt>每时段时长</dt><dd>{{ parsed.generationDefaults.slotDurationMinutes }} 分钟</dd></div>
              <div><dt>每时段容量</dt><dd>{{ parsed.generationDefaults.capacityPerSlot }} 人</dd></div>
              <div><dt>每周最多班次</dt><dd>{{ parsed.generationDefaults.maxShiftsPerWeek }} 班/人</dd></div>
              <div><dt>每日最多班次</dt><dd>{{ parsed.generationDefaults.maxShiftsPerDay }} 班/人</dd></div>
              <div><dt>连续出诊上限</dt><dd>{{ parsed.generationDefaults.maxConsecutiveDays }} 天</dd></div>
              <div><dt>均衡分配</dt><dd>{{ parsed.generationDefaults.balance ? '是' : '否' }}</dd></div>
            </dl>
          </div>

          <div class="sch-result-block">
            <h3>排班需求（{{ parsed.requirements.length }}）</h3>
            <div v-if="!parsed.requirements.length" class="sch-muted">未解析出排班需求。</div>
            <div v-else class="sch-table-wrap">
              <table class="sch-table">
                <thead>
                  <tr>
                    <th scope="col">日期</th>
                    <th scope="col">班次</th>
                    <th scope="col">需医生数</th>
                    <th scope="col">候选诊室</th>
                    <th scope="col">候选医生</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(req, index) in parsed.requirements" :key="index">
                    <td>{{ formatMonthDay(req.date) }}</td>
                    <td>{{ shiftName(req.shiftPeriodId) }}</td>
                    <td class="sch-num">{{ req.doctorCount }}</td>
                    <td class="sch-wrap">{{ req.roomIds.map(roomName).join('、') || '—' }}</td>
                    <td class="sch-wrap">{{ req.eligibleDoctorIds.map(doctorName).join('、') || '—' }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>

          <div class="sch-result-block">
            <h3>固定安排（{{ parsed.fixedAssignments.length }}）</h3>
            <div v-if="!parsed.fixedAssignments.length" class="sch-muted">无固定安排。</div>
            <div v-else class="sch-table-wrap">
              <table class="sch-table">
                <thead>
                  <tr>
                    <th scope="col">日期</th>
                    <th scope="col">班次</th>
                    <th scope="col">医生</th>
                    <th scope="col">诊室</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(item, index) in parsed.fixedAssignments" :key="index">
                    <td>{{ formatMonthDay(item.date) }}</td>
                    <td>{{ shiftName(item.shiftPeriodId) }}</td>
                    <td>{{ doctorName(item.doctorId) }}</td>
                    <td>{{ roomName(item.roomId) }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>

          <div class="sch-result-block">
            <h3>医生约束（{{ parsed.doctorConstraints.length }}）</h3>
            <div v-if="!parsed.doctorConstraints.length" class="sch-muted">未设置单独医生约束。</div>
            <div v-else class="sch-table-wrap">
              <table class="sch-table">
                <thead>
                  <tr>
                    <th scope="col">医生</th>
                    <th scope="col">不可用日期</th>
                    <th scope="col">每周上限</th>
                    <th scope="col">每日上限</th>
                    <th scope="col">连续上限</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(item, index) in parsed.doctorConstraints" :key="index">
                    <td>{{ doctorName(item.doctorId) }}</td>
                    <td class="sch-wrap">{{ (item.unavailableDates || []).map(formatMonthDay).join('、') || '—' }}</td>
                    <td class="sch-num">{{ item.maxShiftsPerWeek ?? '默认' }}</td>
                    <td class="sch-num">{{ item.maxShiftsPerDay ?? '默认' }}</td>
                    <td class="sch-num">{{ item.maxConsecutiveDays ?? '默认' }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>

          <hr class="sch-divider" />

          <div class="sch-gen-block">
            <h3>生成并预览草稿</h3>
            <div v-if="planInfo.loading" class="sch-muted sch-inline-status" role="status">
              <span class="sch-spinner" aria-hidden="true"></span> 正在检查目标周计划…
            </div>
            <div v-else-if="planInfo.error" class="sch-alert sch-alert-error" role="alert">
              <div>检查目标周计划失败：{{ planInfo.error }}</div>
              <button type="button" class="sch-btn sch-btn-sm" @click="loadPlanInfo()">重试</button>
            </div>
            <div
              v-else
              class="sch-alert"
              :class="planInfo.plan?.status === 'PUBLISHED' ? 'sch-alert-warn' : 'sch-alert-info'"
              role="status"
            >
              <div>{{ targetPlanText }}</div>
            </div>

            <label class="sch-field" for="sch-gen-level">
              <span class="sch-label sch-field-required">本次生成的默认号别</span>
              <select id="sch-gen-level" v-model="levelId" :disabled="generating || !enabledLevels.length">
                <option value="" disabled>{{ enabledLevels.length ? '请选择号别' : '暂无启用号别' }}</option>
                <option v-for="l in enabledLevels" :key="l.registrationLevelId" :value="l.registrationLevelId">
                  {{ l.registrationLevelName }} · {{ formatFee(l.registrationFee) }}
                </option>
              </select>
              <span v-if="!enabledLevels.length" class="sch-field-error">暂无启用号别，请先到排班基础设置维护。</span>
              <span v-else class="sch-field-hint">本次生成的全部班次默认使用该号别，草稿生成后可逐班修改。</span>
            </label>

            <div v-if="genError" class="sch-alert sch-alert-error" role="alert">
              <div>{{ genError }}</div>
              <button type="button" class="sch-alert-close" aria-label="关闭提示" @click="genError = ''">×</button>
            </div>

            <div v-if="task" class="sch-task-box">
              <div class="sch-card-head">
                <div class="sch-card-tools">
                  <strong>生成任务</strong>
                  <SchTag :label="taskTag.label" :tone="taskTag.tone" />
                  <span class="sch-muted">任务 #{{ task.taskId }}</span>
                </div>
              </div>
              <div v-if="task.status === 'PENDING' || task.status === 'RUNNING'" class="sch-inline-status" role="status">
                <span class="sch-spinner" aria-hidden="true"></span>
                已受理，正在生成排班草稿并轮询任务状态…
              </div>
              <div v-else-if="task.status === 'SUCCESS'" class="sch-alert sch-alert-success" role="status">
                <div>
                  <div><strong>生成完成：</strong>已整体替换目标周计划草稿。</div>
                  <div v-if="taskSummary">
                    共 {{ taskSummary.scheduleCount ?? 0 }} 个班次 · {{ taskSummary.slotCount ?? 0 }} 个时段 ·
                    总号源 {{ taskSummary.totalCapacity ?? 0 }}
                    <template v-if="taskSummary.registrationFee != null">
                      · 挂号费 {{ formatFee(taskSummary.registrationFee) }}
                    </template>
                  </div>
                </div>
              </div>
              <div v-else class="sch-alert sch-alert-error" role="alert">
                <div>{{ task.errorMessage || '排班生成失败，请调整规则或号别后重试。' }}</div>
              </div>
            </div>

            <div class="sch-actions">
              <template v-if="task?.status === 'SUCCESS'">
                <RouterLink class="sch-btn-primary" :to="goWeekQuery()">查看周排班</RouterLink>
                <button type="button" class="sch-btn" :disabled="!canGenerate" @click="askGenerate">重新生成</button>
              </template>
              <button v-else type="button" class="sch-btn-primary" :disabled="!canGenerate" @click="askGenerate">
                <span v-if="generating" class="sch-spinner" aria-hidden="true"></span>
                {{ generating ? '正在生成…' : '生成并预览草稿' }}
              </button>
            </div>
            <p v-if="!canGenerate && !generating && planInfo.plan?.status !== 'PUBLISHED'" class="sch-muted">
              <template v-if="current.status !== 'ENABLED'">规则已停用，启用后才能生成。</template>
              <template v-else-if="planInfo.loading">正在检查目标周计划…</template>
              <template v-else-if="!enabledLevels.length">请先维护启用中的号别。</template>
            </p>
          </div>
        </template>
      </section>
    </div>

    <div v-else-if="!listLoading && rules.length" class="sch-card">
      <div class="sch-empty">
        <strong>请选择一条规则</strong>
        <span>在上方列表中点击“查看”，即可并列查看规则原文与解析结果。</span>
      </div>
    </div>

    <!-- 规则编辑抽屉 -->
    <SchDrawer
      :open="ruleDrawer"
      :title="ruleEditing ? '编辑规则' : '新增排班规则'"
      :subtitle="ruleEditing ? '修改原文会清除旧解析结果并重置为待解析' : '规则须对应具体科室与 ISO 周次；同科室同周不可重名'"
      width="520px"
      :busy="ruleSaving"
      @close="ruleDrawer = false"
    >
      <form id="sch-rule-form" class="sch-form-grid" novalidate @submit.prevent="saveRule">
        <label class="sch-field sch-span-2" for="sch-rule-name">
          <span class="sch-label sch-field-required">规则名称</span>
          <input
            id="sch-rule-name"
            v-model="ruleForm.name"
            maxlength="100"
            autocomplete="off"
            placeholder="如 内科 2027-W08 工作日排班规则"
            :aria-invalid="!!ruleErrors.name"
          />
          <span v-if="ruleErrors.name" class="sch-field-error">{{ ruleErrors.name }}</span>
        </label>
        <label class="sch-field" for="sch-rule-dept">
          <span class="sch-label sch-field-required">科室</span>
          <select
            id="sch-rule-dept"
            v-model="ruleForm.departmentId"
            :disabled="!!ruleEditing"
            :aria-invalid="!!ruleErrors.departmentId"
          >
            <option value="" disabled>请选择科室</option>
            <option v-for="d in departments" :key="d.departmentId" :value="d.departmentId">
              {{ d.departmentName }}{{ d.status === 'ENABLED' ? '' : '（已停用）' }}
            </option>
          </select>
          <span v-if="ruleErrors.departmentId" class="sch-field-error">{{ ruleErrors.departmentId }}</span>
          <span v-else-if="ruleEditing" class="sch-field-hint">科室与周次创建后不可修改。</span>
        </label>
        <label class="sch-field" for="sch-rule-week">
          <span class="sch-label sch-field-required">周次（ISO 周）</span>
          <input
            id="sch-rule-week"
            v-model="ruleForm.weekCode"
            :disabled="!!ruleEditing"
            maxlength="8"
            autocomplete="off"
            placeholder="如 2027-W08"
            :aria-invalid="!!ruleErrors.weekCode"
          />
          <span v-if="ruleErrors.weekCode" class="sch-field-error">{{ ruleErrors.weekCode }}</span>
          <span v-else class="sch-field-hint">格式 YYYY-Www，如 2027-W08（周一至周日）。</span>
        </label>
        <label class="sch-field sch-span-2" for="sch-rule-content">
          <span class="sch-label sch-field-required">规则原文</span>
          <textarea
            id="sch-rule-content"
            v-model="ruleForm.contentText"
            rows="9"
            maxlength="10000"
            placeholder="如：周一至周五每天上午安排一名内科医生出诊，王医生与李医生轮班，每人每周不超过 5 班，每时段 15 分钟、容量 1 人。"
            :aria-invalid="!!ruleErrors.contentText"
          ></textarea>
          <span v-if="ruleErrors.contentText" class="sch-field-error">{{ ruleErrors.contentText }}</span>
          <span v-else class="sch-field-hint">
            {{ ruleForm.contentText.length }} / 10000 · 请写明日期、班次、医生姓名、诊室与人数要求；修改原文后需重新解析。
          </span>
        </label>
      </form>
      <div v-if="ruleSubmitError" class="sch-alert sch-alert-error" role="alert">
        <div>{{ ruleSubmitError }}</div>
      </div>
      <template #footer>
        <button type="button" class="sch-btn" :disabled="ruleSaving" @click="ruleDrawer = false">取消</button>
        <button type="submit" form="sch-rule-form" class="sch-btn-primary" :disabled="ruleSaving">
          <span v-if="ruleSaving" class="sch-spinner" aria-hidden="true"></span>
          {{ ruleSaving ? '保存中…' : '保存规则' }}
        </button>
      </template>
    </SchDrawer>

    <!-- 规则启停确认 -->
    <SchModal
      :open="ruleToggleOpen"
      :title="ruleToggleCopy.title"
      :confirm-text="ruleToggleCopy.confirm"
      :busy="ruleToggleBusy"
      :error="ruleToggleError"
      @confirm="confirmRuleToggle"
      @close="ruleToggleOpen = false"
    >
      <p>{{ ruleToggleCopy.body }}</p>
    </SchModal>

    <!-- 覆盖现有草稿确认 -->
    <SchModal
      :open="generateOpen"
      title="替换现有草稿"
      confirm-text="替换并生成"
      :busy="generating"
      @confirm="confirmGenerateOverwrite"
      @close="generateOpen = false"
    >
      <p>
        目标周计划 <strong>{{ current ? deptName(current.departmentId) : '' }} · {{ current?.weekCode }}</strong>
        的草稿中已有 {{ planInfo.plan?.scheduleCount ?? 0 }} 个班次。生成成功后将整体替换当前草稿，是否继续？
      </p>
    </SchModal>
  </div>
</template>

<style scoped>
.sch-filter { min-width: 140px; }
.sch-toolbar .sch-btn-primary { margin-left: auto; }
.sch-pager { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
.sch-rule-grid {
  display: grid;
  grid-template-columns: minmax(0, 0.9fr) minmax(0, 1.15fr);
  gap: 20px;
  align-items: start;
}
.sch-rule-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  background: #f6faf9;
  border: 1px solid var(--sch-line);
  border-radius: 10px;
  padding: 14px 16px;
  line-height: 1.75;
  font-size: 14px;
  min-height: 96px;
}
.sch-rule-tip { margin-top: 6px; }
.sch-result-block { display: grid; gap: 10px; }
.sch-gen-block { display: grid; gap: 12px; }
.sch-inline-status { display: flex; align-items: center; gap: 8px; color: var(--sch-muted); }
.sch-task-box {
  display: grid;
  gap: 10px;
  padding: 14px 16px;
  border: 1px solid var(--sch-line);
  border-radius: 10px;
  background: #fbfdfd;
}
@media (max-width: 1050px) {
  .sch-rule-grid { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 620px) {
  .sch-toolbar .sch-btn-primary { margin-left: 0; width: 100%; }
}
</style>
