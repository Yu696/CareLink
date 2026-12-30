<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { staffApi } from '../api'
import type { Department, NurseView, StaffAccount } from '../types'
import '../staff.css'

const statusLabels: Record<string, string> = { ACTIVE: '在职', INACTIVE: '停用', LEFT: '离职' }
const typeLabels: Record<string, string> = { OUTPATIENT: '门诊', INPATIENT: '住院', BOTH: '门诊+住院' }
const genderLabels: Record<string, string> = { MALE: '男', FEMALE: '女', UNKNOWN: '未知' }
const roleLabels: Record<string, string> = { NURSE: '护士', HEAD_NURSE: '护士长', ADMIN: '管理员', PATIENT: '患者' }

interface NurseForm {
  nurseId: string
  userId: string
  employeeNo: string
  departmentId: string
  gender: string
  nurseType: string
  title: string
}
const emptyForm = (): NurseForm => ({
  nurseId: '', userId: '', employeeNo: '', departmentId: '', gender: 'UNKNOWN', nurseType: 'OUTPATIENT', title: '',
})

const rows = ref<NurseView[]>([])
const departments = ref<Department[]>([])
const accounts = ref<StaffAccount[]>([])
const total = ref(0)
const page = ref(1)
const size = 8
const keyword = ref('')
const departmentId = ref('')
const nurseType = ref('')
const status = ref('')
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const drawerError = ref('')
const showDrawer = ref(false)
const editing = ref(false)
const form = reactive<NurseForm>(emptyForm())
const fieldErrors = reactive<Record<string, string>>({})
const statusDraft = reactive<Record<string, string>>({})

function clearFieldErrors() {
  for (const key of Object.keys(fieldErrors)) delete fieldErrors[key]
}

function validateNurse() {
  clearFieldErrors()
  if (!editing.value && !form.userId) fieldErrors.userId = '请选择关联的护士账号'
  const employeeNo = form.employeeNo.trim()
  if (!employeeNo) fieldErrors.employeeNo = '请输入工号'
  else if (employeeNo.length > 32) fieldErrors.employeeNo = '工号不能超过 32 个字符'
  if (!form.departmentId) fieldErrors.departmentId = '请选择所属科室'
  if (!['MALE', 'FEMALE', 'UNKNOWN'].includes(form.gender)) fieldErrors.gender = '请选择性别'
  if (!['OUTPATIENT', 'INPATIENT', 'BOTH'].includes(form.nurseType)) fieldErrors.nurseType = '请选择岗位类型'
  return Object.keys(fieldErrors).length === 0
}

const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))
const nurseAccounts = computed(() => accounts.value.filter(a => a.roles.includes('NURSE')))

async function load() {
  loading.value = true
  error.value = ''
  try {
    const result = await staffApi.listNurses({
      keyword: keyword.value, departmentId: departmentId.value || undefined,
      nurseType: nurseType.value || undefined, status: status.value || undefined, page: page.value, size,
    })
    rows.value = result.items
    total.value = result.total
    for (const row of rows.value) statusDraft[row.nurseId] = row.status
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  void load()
}

async function openCreate() {
  Object.assign(form, emptyForm())
  clearFieldErrors()
  if (departments.value.length) form.departmentId = departments.value[0].departmentId
  editing.value = false
  drawerError.value = ''
  accounts.value = []
  showDrawer.value = true
  try {
    accounts.value = (await staffApi.searchAccounts({ roleCode: 'NURSE' })).items
  } catch (e) {
    drawerError.value = (e as Error).message
  }
}

function openEdit(row: NurseView) {
  clearFieldErrors()
  Object.assign(form, {
    nurseId: row.nurseId, userId: row.userId, employeeNo: row.employeeNo, departmentId: row.departmentId,
    gender: row.gender, nurseType: row.nurseType, title: row.title || '',
  })
  editing.value = true
  drawerError.value = ''
  showDrawer.value = true
}

async function save() {
  if (saving.value) return
  if (!validateNurse()) return
  saving.value = true
  drawerError.value = ''
  try {
    const save = {
      employeeNo: form.employeeNo.trim(), departmentId: form.departmentId, gender: form.gender,
      nurseType: form.nurseType, title: form.title.trim() || null,
    }
    if (editing.value) {
      await staffApi.updateNurse(form.nurseId, save)
      ElMessage.success('护士档案已更新')
    } else {
      if (!form.userId) throw new Error('请选择关联的护士账号')
      await staffApi.createNurse({ ...save, userId: form.userId })
      ElMessage.success('护士档案已创建')
    }
    showDrawer.value = false
    await load()
  } catch (e) {
    drawerError.value = (e as Error).message
  } finally {
    saving.value = false
  }
}

async function applyStatus(row: NurseView) {
  const next = statusDraft[row.nurseId]
  if (next !== 'ACTIVE' && !confirm(`确定将护士“${row.nurseName || row.nurseId}”状态改为“${statusLabels[next] || next}”？`)) return
  error.value = ''
  try {
    await staffApi.setNurseStatus(row.nurseId, next)
    ElMessage.success('护士状态已更新')
    await load()
  } catch (e) {
    error.value = (e as Error).message
  }
}

onMounted(async () => {
  try {
    departments.value = await staffApi.listEnabledDepartments()
  } catch (e) {
    error.value = (e as Error).message
  }
  await load()
})
</script>

<template>
  <div class="cl-card clinical st-page">
    <div class="st-head">
      <h2>护士管理</h2>
      <button type="button" class="accent" @click="openCreate">新增护士</button>
    </div>
    <form class="tools" @submit.prevent="search">
      <input v-model.trim="keyword" class="grow" placeholder="姓名、工号或职称" aria-label="搜索护士">
      <select v-model="departmentId" aria-label="科室筛选">
        <option value="">全部科室</option>
        <option v-for="d in departments" :key="d.departmentId" :value="d.departmentId">{{ d.departmentName }}</option>
      </select>
      <select v-model="nurseType" aria-label="岗位类型筛选">
        <option value="">全部类型</option>
        <option value="OUTPATIENT">门诊</option>
        <option value="INPATIENT">住院</option>
        <option value="BOTH">门诊+住院</option>
      </select>
      <select v-model="status" aria-label="状态筛选">
        <option value="">全部状态</option>
        <option value="ACTIVE">在职</option>
        <option value="INACTIVE">停用</option>
        <option value="LEFT">离职</option>
      </select>
      <button :disabled="loading">查询</button>
    </form>
    <p v-if="error" class="error" role="alert">{{ error }} <button type="button" @click="load">重试</button></p>

    <div v-if="loading" class="st-skeleton" role="status" aria-label="正在加载护士">
      <span></span><span></span><span></span>
    </div>
    <p v-else-if="!rows.length">暂无匹配的护士，可调整筛选条件或点击右上角“新增护士”。</p>
    <div v-else class="st-table-wrap">
      <table class="st-table">
        <thead>
          <tr><th>姓名</th><th>工号</th><th>所属科室</th><th>岗位类型</th><th>性别</th><th>职称</th><th>状态</th><th>操作</th></tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="row.nurseId">
            <td>{{ row.nurseName || '—' }}</td>
            <td>{{ row.employeeNo }}</td>
            <td>{{ row.departmentName || '—' }}</td>
            <td>{{ typeLabels[row.nurseType] || row.nurseType }}</td>
            <td>{{ genderLabels[row.gender] || row.gender }}</td>
            <td>{{ row.title || '—' }}</td>
            <td>
              <span class="st-tag" :class="row.status === 'ACTIVE' ? 'ok' : row.status === 'LEFT' ? 'danger' : 'off'">
                {{ statusLabels[row.status] || row.status }}
              </span>
            </td>
            <td>
              <div class="tools">
                <button type="button" @click="openEdit(row)">编辑</button>
                <select v-model="statusDraft[row.nurseId]" aria-label="修改护士状态">
                  <option v-for="(label, code) in statusLabels" :key="code" :value="code">{{ label }}</option>
                </select>
                <button type="button" :class="{ 'st-danger': statusDraft[row.nurseId] !== 'ACTIVE' }"
                        @click="applyStatus(row)">更新</button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-if="!loading && total > 0" class="st-pager">
      <span>共 {{ total }} 位护士 · 第 {{ page }} / {{ pages }} 页</span>
      <div class="tools">
        <button type="button" :disabled="page <= 1" @click="page--; load()">上一页</button>
        <button type="button" :disabled="page >= pages" @click="page++; load()">下一页</button>
      </div>
    </div>

    <div v-if="showDrawer" class="st-drawer-mask" @click.self="showDrawer = false">
      <aside class="st-drawer" role="dialog" :aria-label="editing ? '编辑护士档案' : '新增护士档案'">
        <h3>{{ editing ? '编辑护士档案' : '新增护士档案' }}</h3>
        <p v-if="drawerError" class="error" role="alert">{{ drawerError }}</p>
        <form class="stack" novalidate @submit.prevent="save">
          <template v-if="!editing">
            <label>关联账号（先在账号管理页创建职工账号并授予 NURSE 角色）
              <select v-model="form.userId" required>
                <option value="">请选择护士账号</option>
                <option v-for="a in nurseAccounts" :key="a.userId" :value="a.userId">
                  {{ a.realName || a.username }}（{{ a.username }}）· {{ a.roles.map(r => roleLabels[r] || r).join(' / ') }} · ID {{ a.userId }}
                </option>
              </select>
              <span v-if="fieldErrors.userId" class="st-field-error" role="alert">{{ fieldErrors.userId }}</span>
            </label>
            <p v-if="!nurseAccounts.length" class="st-hint">没有可选账号，请先到“账号管理”创建职工账号并分配“护士”角色。</p>
          </template>
          <p v-else class="st-hint">关联账号 ID：{{ form.userId }}（档案不允许改绑账号）</p>
          <label>工号<input v-model.trim="form.employeeNo" maxlength="32" required>
            <span v-if="fieldErrors.employeeNo" class="st-field-error" role="alert">{{ fieldErrors.employeeNo }}</span>
          </label>
          <label>所属科室（科室名称来自科室表，不等同于病区）
            <select v-model="form.departmentId" required>
              <option value="">请选择</option>
              <option v-for="d in departments" :key="d.departmentId" :value="d.departmentId">{{ d.departmentName }}</option>
            </select>
            <span v-if="fieldErrors.departmentId" class="st-field-error" role="alert">{{ fieldErrors.departmentId }}</span>
          </label>
          <label>性别
            <select v-model="form.gender">
              <option value="MALE">男</option><option value="FEMALE">女</option><option value="UNKNOWN">未知</option>
            </select>
            <span v-if="fieldErrors.gender" class="st-field-error" role="alert">{{ fieldErrors.gender }}</span>
          </label>
          <label>岗位类型
            <select v-model="form.nurseType">
              <option value="OUTPATIENT">门诊</option>
              <option value="INPATIENT">住院</option>
              <option value="BOTH">门诊+住院</option>
            </select>
            <span v-if="fieldErrors.nurseType" class="st-field-error" role="alert">{{ fieldErrors.nurseType }}</span>
          </label>
          <label>职称<input v-model.trim="form.title" maxlength="50"></label>
          <p class="st-hint">病区、责任分区和工作量由沈组按 nurseId 维护，本页不维护病房分配。</p>
          <div class="tools">
            <button class="accent" :disabled="saving">{{ saving ? '保存中…' : '保存' }}</button>
            <button type="button" :disabled="saving" @click="showDrawer = false">取消</button>
          </div>
        </form>
      </aside>
    </div>
  </div>
</template>
