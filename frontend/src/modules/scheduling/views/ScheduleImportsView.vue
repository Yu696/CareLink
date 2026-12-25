<script setup lang="ts">
/**
 * 排班批量导入（P1 · /admin/scheduling/imports）
 * 模板下载（S032）、上传（S033）、记录查询（S035）、校验预览（S037）、确认导入（S038）。
 * 支持 .xlsx / UTF-8 .csv，≤10 MB、≤5000 行；确认后整体替换草稿周计划的班次与时段。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  ApiError,
  createIdempotencyGuard,
  importApi,
  lookupApi,
  weekPlanApi,
} from '../api'
import type { DepartmentView, ImportRecord, WeekPlan } from '../types'
import {
  currentIsoWeekCode,
  errorMessage,
  formatFileSize,
  importStatusMeta,
  isIsoWeekCode,
  isoWeekLabel,
  planStatusMeta,
  shiftIsoWeek,
} from '../helpers'
import SchSkeleton from '../components/SchSkeleton.vue'
import SchModal from '../components/SchModal.vue'
import SchTag from '../components/SchTag.vue'
import '../scheduling.css'

const route = useRoute()
const router = useRouter()

const MAX_BYTES = 10 * 1024 * 1024
const TEMPLATE_HEADERS = ['医生工号', '出诊日期', '班次编码', '诊室编码', '号别编码', '时段时长', '每时段容量', '备注']

/* ------------------------------ 科室与目标周计划 ------------------------------ */

const departments = ref<DepartmentView[]>([])
const deptId = ref('')
const weekCode = ref(currentIsoWeekCode())
const initError = ref('')

const planState = reactive<{ loading: boolean; plan: WeekPlan | null; error: string }>({
  loading: false,
  plan: null,
  error: '',
})

const defaultDeptId = () => {
  const enabled = departments.value.find((d) => d.status === 'ENABLED')
  return (enabled ?? departments.value[0])?.departmentId ?? ''
}

const currentDeptName = computed(
  () => departments.value.find((d) => d.departmentId === deptId.value)?.departmentName ?? '未选择科室',
)
const draftPlan = computed(() => (planState.plan?.status === 'DRAFT' ? planState.plan : null))
const publishedPlan = computed(() => (planState.plan?.status === 'PUBLISHED' ? planState.plan : null))
const canCreateDraft = computed(() => !planState.plan || planState.plan.status === 'CANCELLED')
const planTag = computed(() => planStatusMeta(planState.plan?.status))

async function loadPlanInfo() {
  const dept = deptId.value
  const week = weekCode.value
  if (!dept || !week) return
  planState.loading = true
  planState.error = ''
  planState.plan = null
  try {
    const res = await weekPlanApi.list({ departmentId: dept, weekCode: week, page: 1, size: 20 })
    if (dept !== deptId.value || week !== weekCode.value) return
    planState.plan =
      res.items.find((p) => p.status === 'PUBLISHED') ??
      res.items.find((p) => p.status === 'DRAFT') ??
      res.items.find((p) => p.status === 'CANCELLED') ??
      null
  } catch (e) {
    if (dept === deptId.value && week === weekCode.value) planState.error = errorMessage(e)
  } finally {
    if (dept === deptId.value && week === weekCode.value) planState.loading = false
  }
}

/* ------------------------------ 新建草稿周计划 ------------------------------ */

const createGuard = createIdempotencyGuard()
const creatingPlan = ref(false)
const createPlanError = ref('')

async function createDraftPlan() {
  if (creatingPlan.value || !deptId.value || !canCreateDraft.value) return
  creatingPlan.value = true
  createPlanError.value = ''
  try {
    const payload = { departmentId: deptId.value, weekCode: weekCode.value }
    await weekPlanApi.create(payload, createGuard.keyFor(JSON.stringify(payload)))
    createGuard.clear()
    ElMessage.success('草稿周计划已创建，可继续上传导入文件')
    await loadPlanInfo()
  } catch (e) {
    createPlanError.value = errorMessage(e)
  } finally {
    creatingPlan.value = false
  }
}

/* ------------------------------ 导入记录与文件 ------------------------------ */

const record = ref<ImportRecord | null>(null)
const recordLoading = ref(false)
const recordError = ref('')
const recordTag = computed(() => (record.value ? importStatusMeta(record.value.status) : null))
const importedPlan = ref<WeekPlan | null>(null)

const fileInput = ref<HTMLInputElement | null>(null)
const chosenFile = ref<File | null>(null)
const fileError = ref('')

const uploadGuard = createIdempotencyGuard()
const commitGuard = createIdempotencyGuard()

const downloading = ref(false)
const templateError = ref('')
const uploading = ref(false)
const uploadError = ref('')
const previewing = ref(false)
const previewError = ref('')
const commitOpen = ref(false)
const committing = ref(false)
const commitError = ref('')

function syncQuery() {
  const query = {
    ...route.query,
    dept: deptId.value || undefined,
    week: weekCode.value || undefined,
    importId: record.value?.importId || undefined,
  }
  if (
    route.query.dept === query.dept &&
    route.query.week === query.week &&
    route.query.importId === query.importId
  ) {
    return
  }
  void router.replace({ query })
}

function clearRecordFeedback() {
  recordError.value = ''
  uploadError.value = ''
  previewError.value = ''
  commitError.value = ''
}

function resetWorkState() {
  record.value = null
  recordLoading.value = false
  importedPlan.value = null
  chosenFile.value = null
  fileError.value = ''
  clearRecordFeedback()
  templateError.value = ''
  createPlanError.value = ''
  uploadGuard.clear()
  commitGuard.clear()
  createGuard.clear()
  if (fileInput.value) fileInput.value.value = ''
}

const importStoreKey = (weekPlanId: string) => `carelink.sch.import.${weekPlanId}`

function rememberImport(rec: ImportRecord) {
  try {
    sessionStorage.setItem(importStoreKey(rec.weekPlanId), rec.importId)
  } catch {
    /* 隐私模式等场景忽略 */
  }
}

function forgetImport(weekPlanId: string) {
  try {
    sessionStorage.removeItem(importStoreKey(weekPlanId))
  } catch {
    /* ignore */
  }
}

async function restoreRecord(importId: string, quiet = false) {
  recordLoading.value = true
  recordError.value = ''
  try {
    const rec = await importApi.detail(importId)
    const qDept = typeof route.query.dept === 'string' ? route.query.dept : ''
    const qWeek = isIsoWeekCode(route.query.week) ? route.query.week : ''
    if (!qDept || !qWeek) {
      // 仅有 importId 时反查所属周计划的科室与周次
      try {
        const owner = await weekPlanApi.detail(rec.weekPlanId)
        if (departments.value.some((d) => d.departmentId === owner.departmentId)) {
          deptId.value = owner.departmentId
        }
        weekCode.value = owner.weekCode
      } catch {
        /* 保留当前选择 */
      }
    }
    record.value = rec
  } catch (e) {
    if (!quiet) recordError.value = errorMessage(e)
  } finally {
    recordLoading.value = false
  }
}

async function init() {
  try {
    departments.value = await lookupApi.departments()
  } catch (e) {
    initError.value = errorMessage(e)
    return
  }
  const qDept = typeof route.query.dept === 'string' ? route.query.dept : ''
  const qWeek = isIsoWeekCode(route.query.week) ? route.query.week : ''
  deptId.value = departments.value.some((d) => d.departmentId === qDept) ? qDept : defaultDeptId()
  weekCode.value = qWeek || currentIsoWeekCode()
  const qImport = typeof route.query.importId === 'string' ? route.query.importId : ''
  if (qImport) await restoreRecord(qImport)
  if (!deptId.value) {
    initError.value = '暂无可用科室，请先在科室管理中维护启用的科室。'
    return
  }
  syncQuery()
  await loadPlanInfo()
  // 恢复的导入记录不属于当前选中的周计划时，清除该记录
  if (record.value && planState.plan && record.value.weekPlanId !== planState.plan.weekPlanId) {
    record.value = null
    syncQuery()
  }
  // 从周排班“导入排班”返回时 URL 不带 importId：按目标周计划恢复最近一次本次会话的导入记录
  if (!record.value && !qImport && draftPlan.value) {
    let remembered = ''
    try {
      remembered = sessionStorage.getItem(importStoreKey(draftPlan.value.weekPlanId)) || ''
    } catch {
      remembered = ''
    }
    if (remembered) {
      await restoreRecord(remembered, true)
      if (record.value) syncQuery()
      else forgetImport(draftPlan.value.weekPlanId)
    }
  }
}

function changeDept(value: string) {
  if (value === deptId.value) return
  deptId.value = value
  resetWorkState()
  syncQuery()
  void loadPlanInfo()
}

function goWeek(delta: number) {
  weekCode.value = shiftIsoWeek(weekCode.value, delta)
  resetWorkState()
  syncQuery()
  void loadPlanInfo()
}

function goCurrentWeek() {
  const current = currentIsoWeekCode()
  if (current === weekCode.value) return
  weekCode.value = current
  resetWorkState()
  syncQuery()
  void loadPlanInfo()
}

const weekLink = computed(() => ({
  path: '/admin/scheduling',
  query: { dept: deptId.value, week: weekCode.value },
}))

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
    resetWorkState()
    syncQuery()
    void loadPlanInfo()
  },
)

onMounted(() => {
  void init()
})

/* ------------------------------ S032 模板下载 ------------------------------ */

async function downloadTemplate() {
  if (downloading.value) return
  downloading.value = true
  templateError.value = ''
  try {
    const blob = await importApi.template()
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = 'schedule-import-template.xlsx'
    document.body.appendChild(link)
    link.click()
    link.remove()
    setTimeout(() => URL.revokeObjectURL(url), 3000)
  } catch (e) {
    templateError.value = errorMessage(e)
  } finally {
    downloading.value = false
  }
}

/* ------------------------------ S033 上传文件 ------------------------------ */

function onFileChange(event: Event) {
  const target = event.target as HTMLInputElement
  const file = target.files?.[0] ?? null
  fileError.value = ''
  uploadError.value = ''
  if (!file) {
    chosenFile.value = null
    return
  }
  const lower = file.name.toLowerCase()
  if (!lower.endsWith('.xlsx') && !lower.endsWith('.csv')) {
    fileError.value = '仅支持 .xlsx 或 UTF-8 .csv 文件，请重新选择'
    chosenFile.value = null
    target.value = ''
    return
  }
  if (file.size === 0) {
    fileError.value = '文件为空，请重新选择'
    chosenFile.value = null
    target.value = ''
    return
  }
  if (file.size > MAX_BYTES) {
    fileError.value = '文件大小不能超过 10 MB，请精简后重新选择'
    chosenFile.value = null
    target.value = ''
    return
  }
  chosenFile.value = file
  uploadGuard.clear()
  importedPlan.value = null
  commitError.value = ''
  previewError.value = ''
}

async function uploadFile() {
  const file = chosenFile.value
  const plan = draftPlan.value
  if (uploading.value) return
  if (!plan) {
    uploadError.value = '请先准备草稿状态的周计划（第 1 步），已发布或未创建的周次不能上传。'
    return
  }
  if (!file) {
    uploadError.value = '请先选择要上传的 .xlsx 或 .csv 文件'
    return
  }
  uploading.value = true
  uploadError.value = ''
  previewError.value = ''
  commitError.value = ''
  importedPlan.value = null
  try {
    const fingerprint = JSON.stringify({
      planId: plan.weekPlanId,
      name: file.name,
      size: file.size,
      lastModified: file.lastModified,
    })
    const rec = await importApi.upload(plan.weekPlanId, file, uploadGuard.keyFor(fingerprint))
    uploadGuard.clear()
    record.value = rec
    recordError.value = ''
    rememberImport(rec)
    syncQuery()
    ElMessage.success('文件已上传，请点击“校验预览”检查逐行结果')
  } catch (e) {
    uploadError.value = errorMessage(e)
  } finally {
    uploading.value = false
  }
}

/* ------------------------------ S037 校验预览 ------------------------------ */

async function previewImport() {
  const rec = record.value
  if (!rec || previewing.value) return
  if (rec.status === 'COMMITTED') {
    previewError.value = '已提交的导入记录不能重复预览'
    return
  }
  previewing.value = true
  previewError.value = ''
  commitError.value = ''
  try {
    record.value = await importApi.preview(rec.importId)
    if (record.value.status === 'VALID') ElMessage.success('校验通过，可确认导入')
    else ElMessage.warning('校验未通过，请按错误行修正文件后重新上传')
  } catch (e) {
    previewError.value = errorMessage(e)
    // 刷新记录状态，避免页面与后端不一致
    try {
      record.value = await importApi.detail(rec.importId)
    } catch {
      /* 保留原记录 */
    }
  } finally {
    previewing.value = false
  }
}

/* ------------------------------ S038 确认导入 ------------------------------ */

function askCommit() {
  if (record.value?.status !== 'VALID') return
  commitError.value = ''
  commitOpen.value = true
}

async function confirmCommit() {
  const rec = record.value
  if (!rec || committing.value) return
  committing.value = true
  commitError.value = ''
  try {
    const plan = await importApi.commit(rec.importId, commitGuard.keyFor(JSON.stringify({ importId: rec.importId })))
    commitGuard.clear()
    commitOpen.value = false
    importedPlan.value = plan
    record.value = { ...rec, status: 'COMMITTED' }
    ElMessage.success('导入完成，目标周计划草稿已整体替换')
    await loadPlanInfo()
    try {
      record.value = await importApi.detail(rec.importId)
    } catch {
      /* 保留本地已提交状态 */
    }
  } catch (e) {
    commitOpen.value = false
    const err = e as ApiError
    commitError.value = errorMessage(e)
    if (err.code === 44009 || err.code === 409 || err.code === 422) {
      try {
        record.value = await importApi.detail(rec.importId)
      } catch {
        /* 保留原记录 */
      }
      await loadPlanInfo()
    }
  } finally {
    committing.value = false
  }
}

const uploadDisabledReason = computed(() => {
  if (publishedPlan.value) return '该周计划已发布，已发布周计划不能导入，请先整周下架后新建草稿。'
  if (!draftPlan.value) return '请先在“1 选择目标草稿周计划”中准备草稿状态的周计划。'
  if (!chosenFile.value) return '请先选择 .xlsx 或 .csv 文件。'
  return ''
})
</script>

<template>
  <div class="sch-page">
    <div class="sch-head">
      <div class="sch-head-main">
        <h1>批量导入</h1>
        <p class="sch-head-sub">下载固定表头模板，上传 xlsx 或 UTF-8 csv，校验预览通过后整体替换草稿周计划。</p>
      </div>
      <div class="sch-actions">
        <RouterLink class="sch-btn" :to="weekLink">返回周排班</RouterLink>
      </div>
    </div>

    <div v-if="initError" class="sch-alert sch-alert-error" role="alert">
      <div>{{ initError }}</div>
      <button type="button" class="sch-btn sch-btn-sm" @click="init">重试</button>
    </div>

    <!-- 步骤 1：目标草稿周计划 -->
    <section class="sch-card" aria-label="选择目标草稿周计划">
      <div class="sch-card-head">
        <div class="sch-card-title">
          <div class="sch-step-title"><span class="sch-step-no">1</span><h2>选择目标草稿周计划</h2></div>
          <p class="sch-muted">导入只写入草稿周计划；已发布的周计划不能导入，需先在周排班中下架后新建草稿。</p>
        </div>
      </div>

      <div class="sch-weekbar">
        <div class="sch-weeknav">
          <label class="sch-field sch-dept-filter" for="sch-import-dept">
            <span class="sch-label">科室</span>
            <select
              id="sch-import-dept"
              class="sch-select"
              :value="deptId"
              :disabled="planState.loading"
              @change="changeDept(($event.target as HTMLSelectElement).value)"
            >
              <option v-for="d in departments" :key="d.departmentId" :value="d.departmentId">
                {{ d.departmentName }}{{ d.status === 'ENABLED' ? '' : '（已停用）' }}
              </option>
            </select>
          </label>
          <button type="button" class="sch-btn" :disabled="planState.loading" @click="goWeek(-1)">上一周</button>
          <button type="button" class="sch-btn" :disabled="planState.loading" @click="goCurrentWeek">本周</button>
          <button type="button" class="sch-btn" :disabled="planState.loading" @click="goWeek(1)">下一周</button>
          <div class="sch-weeklabel" aria-live="polite">{{ isoWeekLabel(weekCode) }}</div>
        </div>
      </div>

      <SchSkeleton v-if="planState.loading" :rows="2" />
      <div v-else-if="planState.error" class="sch-alert sch-alert-error" role="alert">
        <div>目标周计划加载失败：{{ planState.error }}</div>
        <button type="button" class="sch-btn sch-btn-sm" @click="loadPlanInfo">重试</button>
      </div>
      <template v-else-if="draftPlan">
        <div class="sch-plan-line">
          <SchTag :label="planTag.label" :tone="planTag.tone" />
          <strong>{{ currentDeptName }} · {{ draftPlan.weekCode }}</strong>
          <span class="sch-muted">
            草稿周计划 #{{ draftPlan.weekPlanId }} · 现有 {{ draftPlan.scheduleCount }} 个班次 · 版本 v{{ draftPlan.version }}
          </span>
        </div>
        <p class="sch-hint">已选中可导入的草稿周计划。确认导入时会整体替换其中现有的 {{ draftPlan.scheduleCount }} 个班次与时段。</p>
      </template>
      <template v-else-if="publishedPlan">
        <div class="sch-alert sch-alert-warn" role="status">
          <div>
            <strong>{{ currentDeptName }} · {{ publishedPlan.weekCode }} 已发布</strong>（{{ publishedPlan.scheduleCount }} 个班次），
            已发布的周计划不能导入。请选择其他周次，或先在周排班中整周下架后新建草稿。
          </div>
          <RouterLink class="sch-btn sch-btn-sm" :to="weekLink">去周排班</RouterLink>
        </div>
      </template>
      <template v-else>
        <div class="sch-alert" :class="planState.plan?.status === 'CANCELLED' ? 'sch-alert-warn' : 'sch-alert-info'" role="status">
          <div>
            <template v-if="planState.plan?.status === 'CANCELLED'">
              该周计划已下架（原第 {{ planState.plan.revision }} 版）。新建草稿后即可上传导入文件，版本号会顺延。
            </template>
            <template v-else>
              {{ currentDeptName }} · {{ weekCode }} 还没有周计划。可在周排班中手工添加或 AI 生成草稿，也可以先新建一个草稿周计划，再上传导入文件。
            </template>
          </div>
        </div>
        <div class="sch-actions">
          <button type="button" class="sch-btn-primary" :disabled="creatingPlan" @click="createDraftPlan">
            <span v-if="creatingPlan" class="sch-spinner" aria-hidden="true"></span>
            {{ creatingPlan ? '创建中…' : '新建草稿周计划' }}
          </button>
        </div>
        <div v-if="createPlanError" class="sch-alert sch-alert-error" role="alert">
          <div>{{ createPlanError }}</div>
          <button type="button" class="sch-btn sch-btn-sm" @click="createDraftPlan">重试</button>
        </div>
      </template>
    </section>

    <!-- 步骤 2：下载模板与上传文件 -->
    <section class="sch-card" aria-label="下载模板与上传文件">
      <div class="sch-card-head">
        <div class="sch-card-title">
          <div class="sch-step-title"><span class="sch-step-no">2</span><h2>下载模板与上传文件</h2></div>
          <p class="sch-muted">支持 .xlsx 或 UTF-8 .csv，文件 ≤ 10 MB、数据 ≤ 5000 行；上传不会写入排班，需先校验预览。</p>
        </div>
        <div class="sch-card-tools">
          <button type="button" class="sch-btn" :disabled="downloading" @click="downloadTemplate">
            <span v-if="downloading" class="sch-spinner" aria-hidden="true"></span>
            {{ downloading ? '正在下载…' : '下载导入模板（.xlsx）' }}
          </button>
        </div>
      </div>

      <div v-if="templateError" class="sch-alert sch-alert-error" role="alert">
        <div>模板下载失败：{{ templateError }}</div>
        <button type="button" class="sch-btn sch-btn-sm" @click="downloadTemplate">重试</button>
      </div>

      <div class="sch-hint">
        模板列顺序：{{ TEMPLATE_HEADERS.join('、') }}。前五列必填；出诊日期格式 YYYY-MM-DD；时段时长与每时段容量可留空（默认 15 分钟 / 1 人）；备注可留空。
      </div>

      <label class="sch-field" for="sch-import-file">
        <span class="sch-label">选择导入文件</span>
        <input
          id="sch-import-file"
          ref="fileInput"
          class="sch-file-input"
          type="file"
          accept=".xlsx,.csv"
          :disabled="uploading || !!publishedPlan"
          :aria-invalid="!!fileError"
          @change="onFileChange"
        />
        <span v-if="fileError" class="sch-field-error">{{ fileError }}</span>
        <span v-else-if="chosenFile" class="sch-field-hint">
          已选择：{{ chosenFile.name }}（{{ formatFileSize(chosenFile.size) }}）
        </span>
        <span v-else class="sch-field-hint">仅可选择单个 .xlsx 或 UTF-8 .csv 文件，最大 10 MB。</span>
      </label>

      <div v-if="uploadError" class="sch-alert sch-alert-error" role="alert">
        <div>{{ uploadError }}</div>
        <button type="button" class="sch-alert-close" aria-label="关闭提示" @click="uploadError = ''">×</button>
      </div>

      <div class="sch-actions">
        <button type="button" class="sch-btn-primary" :disabled="uploading || !!uploadDisabledReason" @click="uploadFile">
          <span v-if="uploading" class="sch-spinner" aria-hidden="true"></span>
          {{ uploading ? '正在上传…' : '上传文件' }}
        </button>
        <span v-if="uploadDisabledReason" class="sch-muted">{{ uploadDisabledReason }}</span>
      </div>
    </section>

    <!-- 步骤 3：校验预览与确认导入 -->
    <section class="sch-card" aria-label="校验预览与确认导入">
      <div class="sch-card-head">
        <div class="sch-card-title">
          <div class="sch-step-title"><span class="sch-step-no">3</span><h2>校验预览与确认导入</h2></div>
          <p class="sch-muted">先逐行校验、修正错误，再确认导入；确认后整体替换目标草稿周计划。</p>
        </div>
      </div>

      <div v-if="recordLoading" class="sch-inline-status" role="status">
        <span class="sch-spinner" aria-hidden="true"></span> 正在加载导入记录…
      </div>

      <div v-else-if="recordError" class="sch-alert sch-alert-error" role="alert">
        <div>导入记录加载失败：{{ recordError }}</div>
        <button
          v-if="typeof route.query.importId === 'string'"
          type="button"
          class="sch-btn sch-btn-sm"
          @click="restoreRecord(route.query.importId)"
        >
          重试
        </button>
      </div>

      <div v-else-if="!record" class="sch-empty">
        <strong>还没有导入记录</strong>
        <span>完成第 1、2 步并上传文件后，这里会显示逐行校验结果与确认导入入口。</span>
      </div>

      <template v-else>
        <div class="sch-plan-line">
          <SchTag v-if="recordTag" :label="recordTag.label" :tone="recordTag.tone" />
          <strong>{{ record.fileName }}</strong>
          <span class="sch-muted">导入记录 #{{ record.importId }} · 目标周计划 #{{ record.weekPlanId }}</span>
        </div>

        <div v-if="record.status !== 'UPLOADED' && record.status !== 'PARSING'" class="sch-stats" aria-label="校验统计">
          <div class="sch-stat"><span>数据总行数</span><strong>{{ record.totalRows }}</strong></div>
          <div class="sch-stat"><span>校验通过</span><strong>{{ record.successRows }}</strong></div>
          <div class="sch-stat"><span>校验失败</span><strong>{{ record.failedRows }}</strong></div>
        </div>

        <div v-if="record.status === 'UPLOADED' || record.status === 'PARSING'" class="sch-hint">
          文件已上传，尚未校验。点击“校验预览”逐行检查，不会写入排班。
        </div>
        <div v-else-if="record.status === 'VALID'" class="sch-alert sch-alert-success" role="status">
          <div>校验通过，可确认导入。确认后将整体替换目标草稿周计划中的班次与时段。</div>
        </div>
        <div v-else-if="record.status === 'INVALID'" class="sch-alert sch-alert-warn" role="status">
          <div>校验未通过，请按下方错误行修正文件后重新上传。</div>
        </div>
        <div v-else-if="record.status === 'FAILED'" class="sch-alert sch-alert-error" role="alert">
          <div>本次导入处理失败，请检查文件格式后重新上传。</div>
        </div>
        <div v-else-if="record.status === 'COMMITTED'" class="sch-alert sch-alert-success" role="status">
          <div>
            <div><strong>导入完成：</strong>目标草稿周计划已整体替换。</div>
            <div v-if="importedPlan">
              共 {{ importedPlan.scheduleCount }} 个班次 · 总号源 {{ importedPlan.totalCapacity }} · 数据版本 v{{ importedPlan.version }}
            </div>
          </div>
        </div>

        <div v-if="previewError" class="sch-alert sch-alert-error" role="alert">
          <div>{{ previewError }}</div>
          <button type="button" class="sch-alert-close" aria-label="关闭提示" @click="previewError = ''">×</button>
        </div>
        <div v-if="commitError" class="sch-alert sch-alert-error" role="alert">
          <div>{{ commitError }}</div>
          <button type="button" class="sch-alert-close" aria-label="关闭提示" @click="commitError = ''">×</button>
        </div>

        <div v-if="record.errors.length" class="sch-error-list">
          <h3>逐行错误（{{ record.errors.length }}）</h3>
          <div class="sch-table-wrap">
            <table class="sch-table">
              <thead>
                <tr>
                  <th scope="col">行号</th>
                  <th scope="col">列</th>
                  <th scope="col">错误信息</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(item, index) in record.errors" :key="index">
                  <td class="sch-num">第 {{ item.rowNumber }} 行</td>
                  <td>{{ item.column || '—' }}</td>
                  <td class="sch-wrap">{{ item.message }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>

        <div v-if="record.status !== 'COMMITTED'" class="sch-actions">
          <button
            type="button"
            class="sch-btn"
            :disabled="previewing"
            @click="previewImport"
          >
            <span v-if="previewing" class="sch-spinner" aria-hidden="true"></span>
            {{ previewing ? '校验中…' : record.status === 'UPLOADED' ? '校验预览' : '重新校验' }}
          </button>
          <button
            v-if="record.status === 'VALID'"
            type="button"
            class="sch-btn-primary"
            :disabled="previewing"
            @click="askCommit"
          >
            确认导入
          </button>
        </div>

        <div v-if="record.status === 'COMMITTED'" class="sch-actions">
          <RouterLink class="sch-btn-primary" :to="weekLink">查看周排班</RouterLink>
        </div>
      </template>
    </section>

    <!-- 确认导入 -->
    <SchModal
      :open="commitOpen"
      title="确认导入并替换草稿"
      confirm-text="确认导入"
      :busy="committing"
      @confirm="confirmCommit"
      @close="commitOpen = false"
    >
      <template v-if="record">
        <p>
          将把 <strong>{{ record.fileName }}</strong> 中校验通过的 {{ record.successRows }} 行数据写入
          <strong>{{ currentDeptName }} · {{ weekCode }}</strong> 的草稿周计划，并整体替换其中现有的
          {{ draftPlan?.scheduleCount ?? 0 }} 个班次与时段。
        </p>
        <p class="sch-hint">替换后可在周排班中查看与调整草稿，确认无误后再发布。是否继续？</p>
      </template>
    </SchModal>
  </div>
</template>

<style scoped>
.sch-step-title { display: flex; align-items: center; gap: 10px; }
.sch-step-no {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: 50%;
  background: #e4f6f1;
  color: var(--sch-brand);
  font-size: 13px;
  font-weight: 700;
  flex: none;
}
.sch-dept-filter { min-width: 170px; }
.sch-weekbar { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
.sch-weeknav { display: flex; align-items: flex-end; gap: 8px; flex-wrap: wrap; }
.sch-weeknav .sch-btn { align-self: flex-end; }
.sch-weeklabel { font-weight: 650; font-size: 15px; align-self: center; padding-bottom: 8px; white-space: nowrap; }
.sch-plan-line { display: flex; align-items: center; gap: 8px 12px; flex-wrap: wrap; }
.sch-file-input { padding: 8px 10px; background: #fbfdfd; }
.sch-inline-status { display: flex; align-items: center; gap: 8px; color: var(--sch-muted); }
.sch-error-list { display: grid; gap: 10px; }
@media (max-width: 620px) {
  .sch-weeknav .sch-btn { flex: 1 1 auto; }
  .sch-weeklabel { width: 100%; padding-bottom: 0; }
}
</style>
