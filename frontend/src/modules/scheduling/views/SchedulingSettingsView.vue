<script setup lang="ts">
/**
 * 排班基础设置（P0 · /admin/scheduling/settings）
 * 号别与价格（LEVEL-01～05）、诊室（S001～S004）、班次模板（S005～S008）三个页签，列表 + 编辑抽屉。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ApiError, levelApi, lookupApi, roomApi, shiftApi } from '../api'
import type { ClinicRoom, DepartmentView, EnableStatus, RegistrationLevel, ShiftPeriod } from '../types'
import { enableMeta, errorMessage, formatFee, hhmm } from '../helpers'
import SchDrawer from '../components/SchDrawer.vue'
import SchModal from '../components/SchModal.vue'
import SchSkeleton from '../components/SchSkeleton.vue'
import SchTag from '../components/SchTag.vue'
import '../scheduling.css'

const route = useRoute()
const router = useRouter()

const tabs = [
  { key: 'levels', label: '号别与价格' },
  { key: 'rooms', label: '诊室' },
  { key: 'shifts', label: '班次模板' },
] as const
type TabKey = (typeof tabs)[number]['key']

const tab = computed<TabKey>({
  get() {
    const value = String(route.query.tab ?? '')
    return value === 'rooms' || value === 'shifts' ? value : 'levels'
  },
  set(value: TabKey) {
    void router.replace({ query: { ...route.query, tab: value === 'levels' ? undefined : value } })
  },
})

function resetErrors(target: Record<string, string>) {
  for (const key of Object.keys(target)) delete target[key]
}

/** 数字输入框经 v-model 后可能是 number，统一转成字符串再做校验与提交。 */
const asText = (value: unknown): string => (value === null || value === undefined ? '' : String(value))

/* ------------------------------ 科室下拉（复用刘的 DEPT-01） ------------------------------ */

const departments = ref<DepartmentView[]>([])
const departmentsError = ref('')

async function loadDepartments() {
  departmentsError.value = ''
  try {
    departments.value = await lookupApi.departments()
  } catch (e) {
    departmentsError.value = errorMessage(e)
  }
}

function departmentName(id: string): string {
  return departments.value.find((d) => d.departmentId === id)?.departmentName ?? `科室 ${id}`
}

/* ------------------------------ 号别 LEVEL-01～05 ------------------------------ */

const levels = ref<RegistrationLevel[]>([])
const levelStatus = ref<'' | EnableStatus>('')
const levelLoading = ref(false)
const levelError = ref('')

async function loadLevels() {
  levelLoading.value = true
  levelError.value = ''
  try {
    levels.value = await levelApi.list(levelStatus.value || undefined)
  } catch (e) {
    levelError.value = errorMessage(e)
  } finally {
    levelLoading.value = false
  }
}
watch(levelStatus, () => void loadLevels())

const levelDrawer = ref(false)
const levelEditing = ref<RegistrationLevel | null>(null)
const levelForm = reactive({ levelCode: '', name: '', fee: '', sortOrder: '0', description: '' })
const levelErrors = reactive<Record<string, string>>({})
const levelSaving = ref(false)
const levelSubmitError = ref('')

function openLevel(row?: RegistrationLevel) {
  levelEditing.value = row ?? null
  levelForm.levelCode = row?.levelCode ?? ''
  levelForm.name = row?.registrationLevelName ?? ''
  levelForm.fee = row ? String(row.registrationFee) : ''
  levelForm.sortOrder = row?.sortOrder != null ? String(row.sortOrder) : '0'
  levelForm.description = row?.description ?? ''
  resetErrors(levelErrors)
  levelSubmitError.value = ''
  levelDrawer.value = true
}

function validateLevel(): boolean {
  resetErrors(levelErrors)
  const code = levelForm.levelCode.trim()
  if (!code) levelErrors.levelCode = '请输入号别编码'
  else if (code.length > 32) levelErrors.levelCode = '号别编码不能超过 32 个字符'
  const name = levelForm.name.trim()
  if (!name) levelErrors.name = '请输入号别名称'
  else if (name.length > 50) levelErrors.name = '号别名称不能超过 50 个字符'
  const feeText = asText(levelForm.fee).trim()
  const fee = Number(feeText)
  if (!feeText || !Number.isFinite(fee)) levelErrors.fee = '请输入标准挂号费'
  else if (fee <= 0) levelErrors.fee = '标准挂号费必须大于 0'
  else if (!/^\d+(\.\d{1,2})?$/.test(feeText)) levelErrors.fee = '金额最多保留两位小数'
  const sortText = asText(levelForm.sortOrder).trim()
  if (sortText && !/^-?\d+$/.test(sortText)) levelErrors.sortOrder = '排序须为整数'
  if (levelForm.description.trim().length > 255) levelErrors.description = '说明不能超过 255 个字符'
  return Object.keys(levelErrors).length === 0
}

async function saveLevel() {
  if (levelSaving.value || !validateLevel()) return
  levelSaving.value = true
  levelSubmitError.value = ''
  try {
    const sortText = asText(levelForm.sortOrder).trim()
    const body = {
      levelCode: levelForm.levelCode.trim(),
      registrationLevelName: levelForm.name.trim(),
      registrationFee: Number(asText(levelForm.fee).trim()),
      description: levelForm.description.trim() || undefined,
      sortOrder: sortText === '' ? 0 : Number(sortText),
    }
    if (levelEditing.value) await levelApi.update(levelEditing.value.registrationLevelId, body)
    else await levelApi.create(body)
    const created = !levelEditing.value
    levelDrawer.value = false
    ElMessage.success(created ? '号别已新增' : '号别已更新')
    await loadLevels()
  } catch (e) {
    levelSubmitError.value =
      e instanceof ApiError && e.code === 45005 ? '号别编码已存在，请更换后重试' : errorMessage(e)
  } finally {
    levelSaving.value = false
  }
}

/* ------------------------------ 诊室 S001～S004 ------------------------------ */

const rooms = ref<ClinicRoom[]>([])
const roomDept = ref('')
const roomStatus = ref<'' | EnableStatus>('')
const roomKeyword = ref('')
const roomLoading = ref(false)
const roomError = ref('')

async function loadRooms() {
  roomLoading.value = true
  roomError.value = ''
  try {
    rooms.value = await roomApi.list({
      departmentId: roomDept.value || undefined,
      status: roomStatus.value || undefined,
      keyword: roomKeyword.value.trim() || undefined,
    })
  } catch (e) {
    roomError.value = errorMessage(e)
  } finally {
    roomLoading.value = false
  }
}
watch([roomDept, roomStatus], () => void loadRooms())

const roomDrawer = ref(false)
const roomEditing = ref<ClinicRoom | null>(null)
const roomForm = reactive({ departmentId: '', code: '', name: '', location: '', sortOrder: '0', remark: '' })
const roomErrors = reactive<Record<string, string>>({})
const roomSaving = ref(false)
const roomSubmitError = ref('')

const roomDeptOptions = computed(() =>
  departments.value.filter(
    (d) => d.status === 'ENABLED' || d.departmentId === roomEditing.value?.departmentId,
  ),
)

function openRoom(row?: ClinicRoom) {
  roomEditing.value = row ?? null
  roomForm.departmentId = row?.departmentId ?? roomDept.value ?? ''
  roomForm.code = row?.code ?? ''
  roomForm.name = row?.name ?? ''
  roomForm.location = row?.location ?? ''
  roomForm.sortOrder = row?.sortOrder != null ? String(row.sortOrder) : '0'
  roomForm.remark = row?.remark ?? ''
  resetErrors(roomErrors)
  roomSubmitError.value = ''
  roomDrawer.value = true
}

function validateRoom(): boolean {
  resetErrors(roomErrors)
  if (!roomForm.departmentId) roomErrors.departmentId = '请选择所属科室'
  const code = roomForm.code.trim()
  if (!code) roomErrors.code = '请输入诊室编码'
  else if (code.length > 32) roomErrors.code = '诊室编码不能超过 32 个字符'
  const name = roomForm.name.trim()
  if (!name) roomErrors.name = '请输入诊室名称'
  else if (name.length > 100) roomErrors.name = '诊室名称不能超过 100 个字符'
  if (roomForm.location.trim().length > 200) roomErrors.location = '位置不能超过 200 个字符'
  const sortText = asText(roomForm.sortOrder).trim()
  if (sortText && !/^-?\d+$/.test(sortText)) roomErrors.sortOrder = '排序须为整数'
  if (roomForm.remark.trim().length > 500) roomErrors.remark = '备注不能超过 500 个字符'
  return Object.keys(roomErrors).length === 0
}

async function saveRoom() {
  if (roomSaving.value || !validateRoom()) return
  roomSaving.value = true
  roomSubmitError.value = ''
  try {
    const sortText = asText(roomForm.sortOrder).trim()
    const body = {
      departmentId: roomForm.departmentId,
      code: roomForm.code.trim(),
      name: roomForm.name.trim(),
      location: roomForm.location.trim() || undefined,
      sortOrder: sortText === '' ? 0 : Number(sortText),
      remark: roomForm.remark.trim() || undefined,
    }
    if (roomEditing.value) await roomApi.update(roomEditing.value.roomId, body)
    else await roomApi.create(body)
    const created = !roomEditing.value
    roomDrawer.value = false
    ElMessage.success(created ? '诊室已新增' : '诊室已更新')
    await loadRooms()
  } catch (e) {
    roomSubmitError.value = errorMessage(e)
  } finally {
    roomSaving.value = false
  }
}

/* ------------------------------ 班次模板 S005～S008 ------------------------------ */

const shifts = ref<ShiftPeriod[]>([])
const shiftStatus = ref<'' | EnableStatus>('')
const shiftLoading = ref(false)
const shiftError = ref('')

async function loadShifts() {
  shiftLoading.value = true
  shiftError.value = ''
  try {
    shifts.value = await shiftApi.list(shiftStatus.value || undefined)
  } catch (e) {
    shiftError.value = errorMessage(e)
  } finally {
    shiftLoading.value = false
  }
}
watch(shiftStatus, () => void loadShifts())

const shiftDrawer = ref(false)
const shiftEditing = ref<ShiftPeriod | null>(null)
const shiftForm = reactive({
  code: '',
  name: '',
  startTime: '08:00',
  endTime: '12:00',
  crossDay: false,
  sortOrder: '0',
  remark: '',
})
const shiftErrors = reactive<Record<string, string>>({})
const shiftSaving = ref(false)
const shiftSubmitError = ref('')

function openShift(row?: ShiftPeriod) {
  shiftEditing.value = row ?? null
  shiftForm.code = row?.code ?? ''
  shiftForm.name = row?.name ?? ''
  shiftForm.startTime = row ? hhmm(row.startTime) : '08:00'
  shiftForm.endTime = row ? hhmm(row.endTime) : '12:00'
  shiftForm.crossDay = row?.crossDay ?? false
  shiftForm.sortOrder = row?.sortOrder != null ? String(row.sortOrder) : '0'
  shiftForm.remark = row?.remark ?? ''
  resetErrors(shiftErrors)
  shiftSubmitError.value = ''
  shiftDrawer.value = true
}

function validateShift(): boolean {
  resetErrors(shiftErrors)
  const code = shiftForm.code.trim()
  if (!code) shiftErrors.code = '请输入班次编码'
  else if (code.length > 32) shiftErrors.code = '班次编码不能超过 32 个字符'
  const name = shiftForm.name.trim()
  if (!name) shiftErrors.name = '请输入班次名称'
  else if (name.length > 100) shiftErrors.name = '班次名称不能超过 100 个字符'
  if (!shiftForm.startTime) shiftErrors.startTime = '请选择开始时间'
  if (!shiftForm.endTime) shiftErrors.endTime = '请选择结束时间'
  if (shiftForm.startTime && shiftForm.endTime && !shiftForm.crossDay && shiftForm.endTime <= shiftForm.startTime) {
    shiftErrors.endTime = '非跨日班次的结束时间必须晚于开始时间'
  }
  const sortText = asText(shiftForm.sortOrder).trim()
  if (sortText && !/^-?\d+$/.test(sortText)) shiftErrors.sortOrder = '排序须为整数'
  if (shiftForm.remark.trim().length > 500) shiftErrors.remark = '备注不能超过 500 个字符'
  return Object.keys(shiftErrors).length === 0
}

async function saveShift() {
  if (shiftSaving.value || !validateShift()) return
  shiftSaving.value = true
  shiftSubmitError.value = ''
  try {
    const sortText = asText(shiftForm.sortOrder).trim()
    const body = {
      code: shiftForm.code.trim(),
      name: shiftForm.name.trim(),
      startTime: shiftForm.startTime,
      endTime: shiftForm.endTime,
      crossDay: shiftForm.crossDay,
      sortOrder: sortText === '' ? 0 : Number(sortText),
      remark: shiftForm.remark.trim() || undefined,
    }
    if (shiftEditing.value) await shiftApi.update(shiftEditing.value.shiftPeriodId, body)
    else await shiftApi.create(body)
    const created = !shiftEditing.value
    shiftDrawer.value = false
    ElMessage.success(created ? '班次模板已新增' : '班次模板已更新')
    await loadShifts()
  } catch (e) {
    shiftSubmitError.value = errorMessage(e)
  } finally {
    shiftSaving.value = false
  }
}

/* ------------------------------ 启停确认 ------------------------------ */

type ToggleTarget =
  | { kind: 'level'; row: RegistrationLevel }
  | { kind: 'room'; row: ClinicRoom }
  | { kind: 'shift'; row: ShiftPeriod }

const toggleTarget = ref<ToggleTarget | null>(null)
const toggleBusy = ref(false)
const toggleError = ref('')

const toggleCopy = computed(() => {
  const target = toggleTarget.value
  if (!target) return { title: '', body: '', confirm: '确认', next: 'ENABLED' as EnableStatus }
  const next: EnableStatus = target.row.status === 'ENABLED' ? 'DISABLED' : 'ENABLED'
  const enabling = next === 'ENABLED'
  if (target.kind === 'level') {
    const row = target.row
    return {
      next,
      title: `${enabling ? '启用' : '停用'}号别「${row.registrationLevelName}」`,
      body: enabling
        ? '启用后，该号别可在手工排班、智能生成与批量导入中使用，标准价按当前配置取价。'
        : '停用后，新排班、智能生成与批量导入都不能再使用该号别；已发布班次与历史订单不受影响。',
      confirm: enabling ? '确认启用' : '确认停用',
    }
  }
  if (target.kind === 'room') {
    const row = target.row
    return {
      next,
      title: `${enabling ? '启用' : '停用'}诊室「${row.name}」`,
      body: enabling
        ? '启用后，新建或修改草稿排班时可以选择该诊室。'
        : '停用后，新建或修改草稿排班时不能再选择该诊室；已发布班次不受影响。',
      confirm: enabling ? '确认启用' : '确认停用',
    }
  }
  const row = target.row
  return {
    next,
    title: `${enabling ? '启用' : '停用'}班次「${row.name}」`,
    body: enabling
      ? '启用后，周排班的班次行与新增班次下拉会重新出现该班次模板。'
      : '停用后，新建或修改草稿排班时不能再选择该班次模板；已发布班次仍按快照展示。',
    confirm: enabling ? '确认启用' : '确认停用',
  }
})

function askToggle(target: ToggleTarget) {
  toggleError.value = ''
  toggleTarget.value = target
}

async function confirmToggle() {
  const target = toggleTarget.value
  if (!target || toggleBusy.value) return
  toggleBusy.value = true
  toggleError.value = ''
  const next: EnableStatus = target.row.status === 'ENABLED' ? 'DISABLED' : 'ENABLED'
  try {
    if (target.kind === 'level') {
      await levelApi.changeStatus(target.row.registrationLevelId, next)
      await loadLevels()
    } else if (target.kind === 'room') {
      await roomApi.changeStatus(target.row.roomId, next)
      await loadRooms()
    } else {
      await shiftApi.changeStatus(target.row.shiftPeriodId, next)
      await loadShifts()
    }
    toggleTarget.value = null
    ElMessage.success(next === 'ENABLED' ? '已启用' : '已停用')
  } catch (e) {
    toggleError.value = errorMessage(e)
  } finally {
    toggleBusy.value = false
  }
}

onMounted(() => {
  void loadDepartments()
  void loadLevels()
  void loadRooms()
  void loadShifts()
})
</script>

<template>
  <div class="sch-page">
    <div class="sch-head">
      <div class="sch-head-main">
        <h1>排班基础设置</h1>
        <p class="sch-head-sub">维护号别与标准挂号费、诊室和班次模板；周排班、智能生成和批量导入都引用这里的数据。</p>
      </div>
    </div>

    <div class="sch-card">
      <div class="sch-tabs" role="tablist" aria-label="排班基础设置分类">
        <button
          v-for="item in tabs"
          :key="item.key"
          type="button"
          role="tab"
          class="sch-tab"
          :aria-selected="tab === item.key"
          :aria-controls="'sch-panel-' + item.key"
          @click="tab = item.key"
        >
          {{ item.label }}
        </button>
      </div>

      <!-- 号别与价格 -->
      <section v-if="tab === 'levels'" id="sch-panel-levels" role="tabpanel" class="sch-panel" aria-label="号别与价格">
        <div class="sch-toolbar">
          <label class="sch-field sch-filter" for="sch-level-status">
            <span class="sch-label">状态</span>
            <select id="sch-level-status" v-model="levelStatus" class="sch-select">
              <option value="">全部状态</option>
              <option value="ENABLED">启用</option>
              <option value="DISABLED">停用</option>
            </select>
          </label>
          <p class="sch-muted sch-toolbar-note">标准价用于排班时记录价格快照；调整标准价不改动已发布班次与历史订单。</p>
          <button type="button" class="sch-btn-primary" @click="openLevel()">新增号别</button>
        </div>

        <div v-if="levelError" class="sch-alert sch-alert-error" role="alert">
          <div>{{ levelError }}</div>
          <button type="button" class="sch-alert-close" aria-label="关闭提示" @click="levelError = ''">×</button>
        </div>
        <SchSkeleton v-if="levelLoading" :rows="4" />
        <div v-else-if="!levels.length" class="sch-empty">
          <strong>暂无号别</strong>
          <span>{{ levelStatus ? '当前筛选条件下没有号别，切换状态后再看看。' : '先配置号别和标准挂号费，排班时才能选择号别并记录价格快照。' }}</span>
          <div class="sch-empty-actions">
            <button type="button" class="sch-btn-primary" @click="openLevel()">新增号别</button>
          </div>
        </div>
        <div v-else class="sch-table-wrap">
          <table class="sch-table">
            <thead>
              <tr>
                <th scope="col">排序</th>
                <th scope="col">号别编码</th>
                <th scope="col">号别名称</th>
                <th scope="col">标准挂号费</th>
                <th scope="col">说明</th>
                <th scope="col">状态</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in levels" :key="row.registrationLevelId">
                <td class="sch-num">{{ row.sortOrder ?? 0 }}</td>
                <td>{{ row.levelCode }}</td>
                <td>{{ row.registrationLevelName }}</td>
                <td class="sch-num">{{ formatFee(row.registrationFee) }}</td>
                <td class="sch-wrap">{{ row.description || '—' }}</td>
                <td><SchTag :label="enableMeta(row.status).label" :tone="enableMeta(row.status).tone" /></td>
                <td>
                  <div class="sch-ops">
                    <button type="button" class="sch-btn sch-btn-sm" @click="openLevel(row)">编辑</button>
                    <button type="button" class="sch-btn sch-btn-sm" @click="askToggle({ kind: 'level', row })">
                      {{ row.status === 'ENABLED' ? '停用' : '启用' }}
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <!-- 诊室 -->
      <section v-else-if="tab === 'rooms'" id="sch-panel-rooms" role="tabpanel" class="sch-panel" aria-label="诊室">
        <div v-if="departmentsError" class="sch-alert sch-alert-error" role="alert">
          <div>科室列表加载失败：{{ departmentsError }}</div>
          <button type="button" class="sch-btn sch-btn-sm" @click="loadDepartments">重试</button>
        </div>
        <form class="sch-toolbar" @submit.prevent="loadRooms">
          <label class="sch-field sch-filter" for="sch-room-dept">
            <span class="sch-label">所属科室</span>
            <select id="sch-room-dept" v-model="roomDept" class="sch-select">
              <option value="">全部科室</option>
              <option v-for="d in departments" :key="d.departmentId" :value="d.departmentId">
                {{ d.departmentName }}{{ d.status === 'ENABLED' ? '' : '（已停用）' }}
              </option>
            </select>
          </label>
          <label class="sch-field sch-filter" for="sch-room-status">
            <span class="sch-label">状态</span>
            <select id="sch-room-status" v-model="roomStatus" class="sch-select">
              <option value="">全部状态</option>
              <option value="ENABLED">启用</option>
              <option value="DISABLED">停用</option>
            </select>
          </label>
          <label class="sch-field sch-grow sch-filter" for="sch-room-keyword">
            <span class="sch-label">关键词</span>
            <input id="sch-room-keyword" v-model="roomKeyword" placeholder="按诊室名称或编码搜索" maxlength="64" />
          </label>
          <button type="submit" class="sch-btn" :disabled="roomLoading">查询</button>
          <button type="button" class="sch-btn-primary" @click="openRoom()">新增诊室</button>
        </form>

        <div v-if="roomError" class="sch-alert sch-alert-error" role="alert">
          <div>{{ roomError }}</div>
          <button type="button" class="sch-alert-close" aria-label="关闭提示" @click="roomError = ''">×</button>
        </div>
        <SchSkeleton v-if="roomLoading" :rows="4" />
        <div v-else-if="!rooms.length" class="sch-empty">
          <strong>暂无诊室</strong>
          <span>{{ roomKeyword || roomDept || roomStatus ? '没有符合条件的诊室，试试调整筛选条件。' : '为科室添加诊室后，手工排班才能选择出诊地点。' }}</span>
          <div class="sch-empty-actions">
            <button type="button" class="sch-btn-primary" @click="openRoom()">新增诊室</button>
          </div>
        </div>
        <div v-else class="sch-table-wrap">
          <table class="sch-table">
            <thead>
              <tr>
                <th scope="col">所属科室</th>
                <th scope="col">诊室编码</th>
                <th scope="col">诊室名称</th>
                <th scope="col">位置</th>
                <th scope="col">排序</th>
                <th scope="col">状态</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in rooms" :key="row.roomId">
                <td>{{ departmentName(row.departmentId) }}</td>
                <td>{{ row.code }}</td>
                <td>{{ row.name }}</td>
                <td class="sch-wrap">{{ row.location || '—' }}</td>
                <td class="sch-num">{{ row.sortOrder ?? 0 }}</td>
                <td><SchTag :label="enableMeta(row.status).label" :tone="enableMeta(row.status).tone" /></td>
                <td>
                  <div class="sch-ops">
                    <button type="button" class="sch-btn sch-btn-sm" @click="openRoom(row)">编辑</button>
                    <button type="button" class="sch-btn sch-btn-sm" @click="askToggle({ kind: 'room', row })">
                      {{ row.status === 'ENABLED' ? '停用' : '启用' }}
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <!-- 班次模板 -->
      <section v-else id="sch-panel-shifts" role="tabpanel" class="sch-panel" aria-label="班次模板">
        <div class="sch-toolbar">
          <label class="sch-field sch-filter" for="sch-shift-status">
            <span class="sch-label">状态</span>
            <select id="sch-shift-status" v-model="shiftStatus" class="sch-select">
              <option value="">全部状态</option>
              <option value="ENABLED">启用</option>
              <option value="DISABLED">停用</option>
            </select>
          </label>
          <p class="sch-muted sch-toolbar-note">周排班按启用的班次模板划分班次行；班次时长须能被时段时长整除。</p>
          <button type="button" class="sch-btn-primary" @click="openShift()">新增班次</button>
        </div>

        <div v-if="shiftError" class="sch-alert sch-alert-error" role="alert">
          <div>{{ shiftError }}</div>
          <button type="button" class="sch-alert-close" aria-label="关闭提示" @click="shiftError = ''">×</button>
        </div>
        <SchSkeleton v-if="shiftLoading" :rows="3" />
        <div v-else-if="!shifts.length" class="sch-empty">
          <strong>暂无班次模板</strong>
          <span>{{ shiftStatus ? '当前筛选条件下没有班次模板，切换状态后再看看。' : '先维护上午、下午等班次模板，周排班才能按班次安排医生。' }}</span>
          <div class="sch-empty-actions">
            <button type="button" class="sch-btn-primary" @click="openShift()">新增班次</button>
          </div>
        </div>
        <div v-else class="sch-table-wrap">
          <table class="sch-table">
            <thead>
              <tr>
                <th scope="col">排序</th>
                <th scope="col">班次编码</th>
                <th scope="col">班次名称</th>
                <th scope="col">开始时间</th>
                <th scope="col">结束时间</th>
                <th scope="col">跨日</th>
                <th scope="col">状态</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in shifts" :key="row.shiftPeriodId">
                <td class="sch-num">{{ row.sortOrder ?? 0 }}</td>
                <td>{{ row.code }}</td>
                <td>{{ row.name }}</td>
                <td class="sch-num">{{ hhmm(row.startTime) }}</td>
                <td class="sch-num">{{ hhmm(row.endTime) }}</td>
                <td>{{ row.crossDay ? '是' : '否' }}</td>
                <td><SchTag :label="enableMeta(row.status).label" :tone="enableMeta(row.status).tone" /></td>
                <td>
                  <div class="sch-ops">
                    <button type="button" class="sch-btn sch-btn-sm" @click="openShift(row)">编辑</button>
                    <button type="button" class="sch-btn sch-btn-sm" @click="askToggle({ kind: 'shift', row })">
                      {{ row.status === 'ENABLED' ? '停用' : '启用' }}
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>

    <!-- 号别编辑抽屉 -->
    <SchDrawer
      :open="levelDrawer"
      :title="levelEditing ? '编辑号别' : '新增号别'"
      :subtitle="levelEditing ? '调整标准价只影响之后新建或重新确认价格的班次，不改动历史订单' : '号别与标准挂号费用于手工排班、智能生成和导入取价'"
      :busy="levelSaving"
      @close="levelDrawer = false"
    >
      <form id="sch-level-form" class="sch-form-grid" novalidate @submit.prevent="saveLevel">
        <label class="sch-field" for="sch-level-code">
          <span class="sch-label sch-field-required">号别编码</span>
          <input
            id="sch-level-code"
            v-model="levelForm.levelCode"
            maxlength="32"
            autocomplete="off"
            placeholder="如 NORMAL"
            :aria-invalid="!!levelErrors.levelCode"
          />
          <span v-if="levelErrors.levelCode" class="sch-field-error">{{ levelErrors.levelCode }}</span>
        </label>
        <label class="sch-field" for="sch-level-name">
          <span class="sch-label sch-field-required">号别名称</span>
          <input
            id="sch-level-name"
            v-model="levelForm.name"
            maxlength="50"
            autocomplete="off"
            placeholder="如 普通号"
            :aria-invalid="!!levelErrors.name"
          />
          <span v-if="levelErrors.name" class="sch-field-error">{{ levelErrors.name }}</span>
        </label>
        <label class="sch-field" for="sch-level-fee">
          <span class="sch-label sch-field-required">标准挂号费（元）</span>
          <input
            id="sch-level-fee"
            v-model="levelForm.fee"
            type="number"
            inputmode="decimal"
            min="0.01"
            step="0.01"
            placeholder="如 15.00"
            :aria-invalid="!!levelErrors.fee"
          />
          <span v-if="levelErrors.fee" class="sch-field-error">{{ levelErrors.fee }}</span>
          <span v-else class="sch-field-hint">保存后生成的排班按此价格记录价格快照。</span>
        </label>
        <label class="sch-field" for="sch-level-sort">
          <span class="sch-label">排序</span>
          <input
            id="sch-level-sort"
            v-model="levelForm.sortOrder"
            type="number"
            step="1"
            inputmode="numeric"
            :aria-invalid="!!levelErrors.sortOrder"
          />
          <span v-if="levelErrors.sortOrder" class="sch-field-error">{{ levelErrors.sortOrder }}</span>
          <span v-else class="sch-field-hint">数字越小越靠前，默认 0。</span>
        </label>
        <label class="sch-field sch-span-2" for="sch-level-desc">
          <span class="sch-label">说明</span>
          <textarea
            id="sch-level-desc"
            v-model="levelForm.description"
            maxlength="255"
            rows="3"
            placeholder="选填，最多 255 字"
            :aria-invalid="!!levelErrors.description"
          ></textarea>
          <span v-if="levelErrors.description" class="sch-field-error">{{ levelErrors.description }}</span>
          <span v-else class="sch-field-hint">{{ levelForm.description.length }} / 255</span>
        </label>
      </form>
      <div v-if="levelSubmitError" class="sch-alert sch-alert-error" role="alert">
        <div>{{ levelSubmitError }}</div>
      </div>
      <template #footer>
        <button type="button" class="sch-btn" :disabled="levelSaving" @click="levelDrawer = false">取消</button>
        <button type="submit" form="sch-level-form" class="sch-btn-primary" :disabled="levelSaving">
          <span v-if="levelSaving" class="sch-spinner" aria-hidden="true"></span>
          {{ levelSaving ? '保存中…' : '保存号别' }}
        </button>
      </template>
    </SchDrawer>

    <!-- 诊室编辑抽屉 -->
    <SchDrawer
      :open="roomDrawer"
      :title="roomEditing ? '编辑诊室' : '新增诊室'"
      :subtitle="roomEditing ? '已被排班引用的诊室不可更换所属科室' : '诊室归属于具体科室，排班时只能选择本科室启用的诊室'"
      :busy="roomSaving"
      @close="roomDrawer = false"
    >
      <form id="sch-room-form" class="sch-form-grid" novalidate @submit.prevent="saveRoom">
        <label class="sch-field sch-span-2" for="sch-room-dept-form">
          <span class="sch-label sch-field-required">所属科室</span>
          <select
            id="sch-room-dept-form"
            v-model="roomForm.departmentId"
            :aria-invalid="!!roomErrors.departmentId"
          >
            <option value="" disabled>请选择科室</option>
            <option v-for="d in roomDeptOptions" :key="d.departmentId" :value="d.departmentId">
              {{ d.departmentName }}{{ d.status === 'ENABLED' ? '' : '（已停用）' }}
            </option>
          </select>
          <span v-if="roomErrors.departmentId" class="sch-field-error">{{ roomErrors.departmentId }}</span>
          <span v-else-if="departmentsError" class="sch-field-error">科室列表加载失败，请返回重试。</span>
        </label>
        <label class="sch-field" for="sch-room-code">
          <span class="sch-label sch-field-required">诊室编码</span>
          <input
            id="sch-room-code"
            v-model="roomForm.code"
            maxlength="32"
            autocomplete="off"
            placeholder="如 R1"
            :aria-invalid="!!roomErrors.code"
          />
          <span v-if="roomErrors.code" class="sch-field-error">{{ roomErrors.code }}</span>
        </label>
        <label class="sch-field" for="sch-room-name">
          <span class="sch-label sch-field-required">诊室名称</span>
          <input
            id="sch-room-name"
            v-model="roomForm.name"
            maxlength="100"
            autocomplete="off"
            placeholder="如 内科一诊室"
            :aria-invalid="!!roomErrors.name"
          />
          <span v-if="roomErrors.name" class="sch-field-error">{{ roomErrors.name }}</span>
        </label>
        <label class="sch-field" for="sch-room-location">
          <span class="sch-label">位置</span>
          <input
            id="sch-room-location"
            v-model="roomForm.location"
            maxlength="200"
            autocomplete="off"
            placeholder="如 门诊二楼东侧"
            :aria-invalid="!!roomErrors.location"
          />
          <span v-if="roomErrors.location" class="sch-field-error">{{ roomErrors.location }}</span>
        </label>
        <label class="sch-field" for="sch-room-sort">
          <span class="sch-label">排序</span>
          <input
            id="sch-room-sort"
            v-model="roomForm.sortOrder"
            type="number"
            step="1"
            inputmode="numeric"
            :aria-invalid="!!roomErrors.sortOrder"
          />
          <span v-if="roomErrors.sortOrder" class="sch-field-error">{{ roomErrors.sortOrder }}</span>
          <span v-else class="sch-field-hint">数字越小越靠前，默认 0。</span>
        </label>
        <label class="sch-field sch-span-2" for="sch-room-remark">
          <span class="sch-label">备注</span>
          <textarea
            id="sch-room-remark"
            v-model="roomForm.remark"
            maxlength="500"
            rows="3"
            placeholder="选填，最多 500 字"
            :aria-invalid="!!roomErrors.remark"
          ></textarea>
          <span v-if="roomErrors.remark" class="sch-field-error">{{ roomErrors.remark }}</span>
        </label>
      </form>
      <div v-if="roomSubmitError" class="sch-alert sch-alert-error" role="alert">
        <div>{{ roomSubmitError }}</div>
      </div>
      <template #footer>
        <button type="button" class="sch-btn" :disabled="roomSaving" @click="roomDrawer = false">取消</button>
        <button type="submit" form="sch-room-form" class="sch-btn-primary" :disabled="roomSaving">
          <span v-if="roomSaving" class="sch-spinner" aria-hidden="true"></span>
          {{ roomSaving ? '保存中…' : '保存诊室' }}
        </button>
      </template>
    </SchDrawer>

    <!-- 班次模板编辑抽屉 -->
    <SchDrawer
      :open="shiftDrawer"
      :title="shiftEditing ? '编辑班次模板' : '新增班次模板'"
      :subtitle="shiftEditing ? '修改起止时间会影响之后新建或修改的草稿班次' : '如上午 08:00–12:00、下午 14:00–17:30'"
      :busy="shiftSaving"
      @close="shiftDrawer = false"
    >
      <form id="sch-shift-form" class="sch-form-grid" novalidate @submit.prevent="saveShift">
        <label class="sch-field" for="sch-shift-code">
          <span class="sch-label sch-field-required">班次编码</span>
          <input
            id="sch-shift-code"
            v-model="shiftForm.code"
            maxlength="32"
            autocomplete="off"
            placeholder="如 AM"
            :aria-invalid="!!shiftErrors.code"
          />
          <span v-if="shiftErrors.code" class="sch-field-error">{{ shiftErrors.code }}</span>
        </label>
        <label class="sch-field" for="sch-shift-name">
          <span class="sch-label sch-field-required">班次名称</span>
          <input
            id="sch-shift-name"
            v-model="shiftForm.name"
            maxlength="100"
            autocomplete="off"
            placeholder="如 上午"
            :aria-invalid="!!shiftErrors.name"
          />
          <span v-if="shiftErrors.name" class="sch-field-error">{{ shiftErrors.name }}</span>
        </label>
        <label class="sch-field" for="sch-shift-start">
          <span class="sch-label sch-field-required">开始时间</span>
          <input
            id="sch-shift-start"
            v-model="shiftForm.startTime"
            type="time"
            :aria-invalid="!!shiftErrors.startTime"
          />
          <span v-if="shiftErrors.startTime" class="sch-field-error">{{ shiftErrors.startTime }}</span>
        </label>
        <label class="sch-field" for="sch-shift-end">
          <span class="sch-label sch-field-required">结束时间</span>
          <input
            id="sch-shift-end"
            v-model="shiftForm.endTime"
            type="time"
            :aria-invalid="!!shiftErrors.endTime"
          />
          <span v-if="shiftErrors.endTime" class="sch-field-error">{{ shiftErrors.endTime }}</span>
          <span v-else class="sch-field-hint">非跨日班次结束时间须晚于开始时间。</span>
        </label>
        <label class="sch-check sch-span-2" for="sch-shift-cross">
          <input id="sch-shift-cross" v-model="shiftForm.crossDay" type="checkbox" />
          跨日班次（结束时间落在次日）
        </label>
        <label class="sch-field" for="sch-shift-sort">
          <span class="sch-label">排序</span>
          <input
            id="sch-shift-sort"
            v-model="shiftForm.sortOrder"
            type="number"
            step="1"
            inputmode="numeric"
            :aria-invalid="!!shiftErrors.sortOrder"
          />
          <span v-if="shiftErrors.sortOrder" class="sch-field-error">{{ shiftErrors.sortOrder }}</span>
          <span v-else class="sch-field-hint">数字越小越靠前，默认 0。</span>
        </label>
        <label class="sch-field sch-span-2" for="sch-shift-remark">
          <span class="sch-label">备注</span>
          <textarea
            id="sch-shift-remark"
            v-model="shiftForm.remark"
            maxlength="500"
            rows="3"
            placeholder="选填，最多 500 字"
            :aria-invalid="!!shiftErrors.remark"
          ></textarea>
          <span v-if="shiftErrors.remark" class="sch-field-error">{{ shiftErrors.remark }}</span>
        </label>
      </form>
      <div v-if="shiftSubmitError" class="sch-alert sch-alert-error" role="alert">
        <div>{{ shiftSubmitError }}</div>
      </div>
      <template #footer>
        <button type="button" class="sch-btn" :disabled="shiftSaving" @click="shiftDrawer = false">取消</button>
        <button type="submit" form="sch-shift-form" class="sch-btn-primary" :disabled="shiftSaving">
          <span v-if="shiftSaving" class="sch-spinner" aria-hidden="true"></span>
          {{ shiftSaving ? '保存中…' : '保存班次' }}
        </button>
      </template>
    </SchDrawer>

    <!-- 启停确认 -->
    <SchModal
      :open="!!toggleTarget"
      :title="toggleCopy.title"
      :confirm-text="toggleCopy.confirm"
      :busy="toggleBusy"
      :error="toggleError"
      @confirm="confirmToggle"
      @close="toggleTarget = null"
    >
      <p>{{ toggleCopy.body }}</p>
    </SchModal>
  </div>
</template>

<style scoped>
.sch-panel { display: grid; gap: 16px; min-width: 0; }
.sch-filter { min-width: 150px; }
.sch-toolbar-note { flex: 1 1 220px; align-self: center; margin: 0; }
.sch-toolbar .sch-btn-primary { margin-left: auto; }
@media (max-width: 620px) {
  .sch-toolbar .sch-btn-primary { margin-left: 0; width: 100%; }
  .sch-filter { flex: 1 1 140px; }
}
</style>
