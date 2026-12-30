<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { staffApi } from '../api'
import type { Department, DoctorView, StaffAccount } from '../types'
import '../staff.css'

const statusLabels: Record<string, string> = { ACTIVE: '在职', INACTIVE: '停用', LEFT: '离职' }
const genderLabels: Record<string, string> = { MALE: '男', FEMALE: '女', UNKNOWN: '未知' }
const roleLabels: Record<string, string> = {
  DOCTOR: '临床医生', EXAM_DOCTOR: '检查检验医生', PHARMACIST: '药师', ADMIN: '管理员',
  NURSE: '护士', HEAD_NURSE: '护士长', PATIENT: '患者', RESIDENT: '住院医师', ATTENDING: '主治医师',
  CHIEF: '主任医师', QC_OFFICER: '质控人员',
}
const DOCTOR_ROLES = ['DOCTOR', 'EXAM_DOCTOR', 'PHARMACIST']

interface DoctorForm {
  doctorId: string
  userId: string
  employeeNo: string
  gender: string
  title: string
  specialty: string
  specialtyTags: string
  introduction: string
  departmentIds: string[]
  primaryDepartmentId: string
  outpatientDepartmentIds: string[]
}
const emptyForm = (): DoctorForm => ({
  doctorId: '', userId: '', employeeNo: '', gender: 'UNKNOWN', title: '', specialty: '',
  specialtyTags: '', introduction: '', departmentIds: [], primaryDepartmentId: '', outpatientDepartmentIds: [],
})

const rows = ref<DoctorView[]>([])
const total = ref(0)
const page = ref(1)
const size = 8
const keyword = ref('')
const status = ref('')
const roleCode = ref('')
const outpatientOnly = ref(false)
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const departments = ref<Department[]>([])
const accounts = ref<StaffAccount[]>([])
const accountsLoading = ref(false)
const accountKeyword = ref('')
const statusDraft = reactive<Record<string, string>>({})

const form = reactive<DoctorForm>(emptyForm())
const fieldErrors = reactive<Record<string, string>>({})

function clearFieldErrors() {
  for (const key of Object.keys(fieldErrors)) delete fieldErrors[key]
}

function validateDoctor() {
  clearFieldErrors()
  const employeeNo = form.employeeNo.trim()
  if (!editing.value && !form.userId) fieldErrors.userId = '请选择关联的职工账号'
  if (!employeeNo) fieldErrors.employeeNo = '请输入工号'
  else if (employeeNo.length > 32) fieldErrors.employeeNo = '工号不能超过 32 个字符'
  if (!['MALE', 'FEMALE', 'UNKNOWN'].includes(form.gender)) fieldErrors.gender = '请选择性别'
  if (form.title.trim().length > 50) fieldErrors.title = '职称不能超过 50 个字符'
  if (!editing.value) {
    if (!form.departmentIds.length) fieldErrors.departmentIds = '请至少选择一个执业科室'
    if (!form.primaryDepartmentId) fieldErrors.primaryDepartmentId = '请选择主执业科室'
  }
  return Object.keys(fieldErrors).length === 0
}

const showForm = ref(false)
const editing = ref(false)

const showRelation = ref(false)
const relationDoctor = ref<DoctorView | null>(null)
const relationError = ref('')
const relationSaving = ref(false)
const relation = reactive<{ departmentIds: string[]; primaryDepartmentId: string; outpatientDepartmentIds: string[] }>({
  departmentIds: [], primaryDepartmentId: '', outpatientDepartmentIds: [],
})

const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))
const doctorAccounts = computed(() => accounts.value.filter(a => a.roles.some(r => DOCTOR_ROLES.includes(r))))
const deptName = (id: string) => departments.value.find(d => d.departmentId === id)?.departmentName || id
function accountRoleText(userId?: string | null) {
  const account = accounts.value.find(a => a.userId === userId)
  return account ? account.roles.map(r => roleLabels[r] || r).join(' / ') : ''
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const result = await staffApi.listDoctors({
      keyword: keyword.value, status: status.value, roleCode: roleCode.value || undefined,
      outpatientOnly: outpatientOnly.value ? true : undefined, page: page.value, size,
    })
    rows.value = result.items
    total.value = result.total
    for (const row of rows.value) statusDraft[row.doctorId] = row.status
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

async function loadAccounts() {
  accountsLoading.value = true
  try {
    accounts.value = (await staffApi.searchAccounts({ keyword: accountKeyword.value, size: 100 })).items
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    accountsLoading.value = false
  }
}

function toggleId(list: string[], id: string, checked: boolean) {
  return checked ? [...new Set([...list, id])] : list.filter(x => x !== id)
}

function onFormDept(id: string, checked: boolean) {
  form.departmentIds = toggleId(form.departmentIds, id, checked)
  if (!checked) {
    form.outpatientDepartmentIds = form.outpatientDepartmentIds.filter(x => x !== id)
    if (form.primaryDepartmentId === id) form.primaryDepartmentId = form.departmentIds[0] || ''
  } else if (!form.primaryDepartmentId) {
    form.primaryDepartmentId = id
  }
}

function onFormOutpatient(id: string, checked: boolean) {
  form.outpatientDepartmentIds = toggleId(form.outpatientDepartmentIds, id, checked)
}

function openCreate() {
  Object.assign(form, emptyForm())
  clearFieldErrors()
  editing.value = false
  showForm.value = true
  accountKeyword.value = ''
  void loadAccounts()
}

function openEdit(row: DoctorView) {
  clearFieldErrors()
  Object.assign(form, {
    doctorId: row.doctorId, userId: row.userId || '', employeeNo: row.employeeNo || '',
    gender: row.gender || 'UNKNOWN', title: row.title || '', specialty: row.specialty || '',
    specialtyTags: row.specialtyTags.join('，'), introduction: row.introduction || '',
    departmentIds: [], primaryDepartmentId: '', outpatientDepartmentIds: [],
  })
  editing.value = true
  showForm.value = true
}

function tags(text: string) {
  return text.split(/[,，]/).map(t => t.trim()).filter(Boolean)
}

async function save() {
  if (saving.value) return
  if (!validateDoctor()) return
  error.value = ''
  saving.value = true
  try {
    const save = {
      employeeNo: form.employeeNo.trim(),
      gender: form.gender,
      title: form.title.trim() || null,
      specialty: form.specialty.trim() || null,
      specialtyTags: tags(form.specialtyTags),
      introduction: form.introduction.trim() || null,
    }
    if (editing.value) {
      await staffApi.updateDoctor(form.doctorId, save)
      ElMessage.success('医生资料已更新')
    } else {
      if (!form.userId) throw new Error('请选择关联的职工账号')
      if (!form.departmentIds.length) throw new Error('请至少选择一个执业科室')
      if (!form.primaryDepartmentId) throw new Error('请选择主执业科室')
      await staffApi.createDoctor({
        ...save, userId: form.userId, departmentIds: form.departmentIds,
        primaryDepartmentId: form.primaryDepartmentId,
        outpatientDepartmentIds: form.outpatientDepartmentIds,
      })
      ElMessage.success('医生档案已创建')
    }
    showForm.value = false
    await load()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    saving.value = false
  }
}

function openRelation(row: DoctorView) {
  relationDoctor.value = row
  relationError.value = ''
  relation.departmentIds = row.departments.map(d => d.departmentId)
  relation.primaryDepartmentId = row.departments.find(d => d.isPrimary)?.departmentId || row.departments[0]?.departmentId || ''
  relation.outpatientDepartmentIds = row.departments.filter(d => d.outpatientEnabled).map(d => d.departmentId)
  showRelation.value = true
}

function onRelationDept(id: string, checked: boolean) {
  relation.departmentIds = toggleId(relation.departmentIds, id, checked)
  if (!checked) {
    relation.outpatientDepartmentIds = relation.outpatientDepartmentIds.filter(x => x !== id)
    if (relation.primaryDepartmentId === id) relation.primaryDepartmentId = relation.departmentIds[0] || ''
  } else if (!relation.primaryDepartmentId) {
    relation.primaryDepartmentId = id
  }
}

function onRelationOutpatient(id: string, checked: boolean) {
  relation.outpatientDepartmentIds = toggleId(relation.outpatientDepartmentIds, id, checked)
}

async function saveRelation() {
  if (!relationDoctor.value || relationSaving.value) return
  relationError.value = ''
  relationSaving.value = true
  try {
    if (!relation.departmentIds.length) throw new Error('请至少保留一个执业科室')
    if (!relation.primaryDepartmentId) throw new Error('请选择主执业科室')
    await staffApi.updateDoctorDepartments(relationDoctor.value.doctorId, {
      departmentIds: relation.departmentIds,
      primaryDepartmentId: relation.primaryDepartmentId,
      outpatientDepartmentIds: relation.outpatientDepartmentIds,
    })
    ElMessage.success('执业关系与门诊资格已更新')
    showRelation.value = false
    await load()
  } catch (e) {
    relationError.value = (e as Error).message
  } finally {
    relationSaving.value = false
  }
}

async function applyStatus(row: DoctorView) {
  const next = statusDraft[row.doctorId]
  if (next !== 'ACTIVE' && !confirm(`确定将医生“${row.doctorName || row.doctorId}”状态改为“${statusLabels[next] || next}”？`)) return
  error.value = ''
  try {
    await staffApi.setDoctorStatus(row.doctorId, next)
    ElMessage.success('医生状态已更新')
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
  await loadAccounts()
  await load()
})
</script>

<template>
  <div class="cl-card clinical st-page">
    <div class="st-head">
      <h2>医生管理</h2>
      <button type="button" class="accent" @click="openCreate">新增医生</button>
    </div>
    <form class="tools" @submit.prevent="search">
      <input v-model.trim="keyword" class="grow" placeholder="姓名、工号、职称或擅长" aria-label="搜索医生">
      <select v-model="status" aria-label="状态筛选">
        <option value="">全部状态</option>
        <option value="ACTIVE">在职</option>
        <option value="INACTIVE">停用</option>
        <option value="LEFT">离职</option>
      </select>
      <select v-model="roleCode" aria-label="角色筛选">
        <option value="">全部角色</option>
        <option value="DOCTOR">临床医生</option>
        <option value="EXAM_DOCTOR">检查检验医生</option>
        <option value="PHARMACIST">药师</option>
      </select>
      <label class="st-check"><input v-model="outpatientOnly" type="checkbox">仅门诊资格</label>
      <button :disabled="loading">查询</button>
    </form>
    <p v-if="error" class="error" role="alert">{{ error }} <button type="button" @click="load">重试</button></p>

    <div v-if="showForm" class="st-drawer-mask" @click.self="showForm = false">
      <aside class="st-drawer wide" role="dialog" :aria-label="editing ? '编辑医生资料' : '新增医生档案'">
        <h3>{{ editing ? '编辑医生资料' : '新增医生档案' }}</h3>
        <form class="stack" novalidate @submit.prevent="save">
          <div class="st-form-grid">
        <template v-if="!editing">
          <div class="st-wide">
            <span class="st-label">关联账号（先在账号管理页创建职工账号并授予 DOCTOR / EXAM_DOCTOR / PHARMACIST 角色）</span>
            <div class="tools">
              <input v-model.trim="accountKeyword" class="grow" placeholder="按姓名或账号搜索启用账号" aria-label="搜索账号">
              <button type="button" :disabled="accountsLoading" @click="loadAccounts">搜索账号</button>
            </div>
            <select v-model="form.userId" required aria-label="关联账号" style="width:100%;margin-top:8px">
              <option value="">请选择职工账号</option>
              <option v-for="a in doctorAccounts" :key="a.userId" :value="a.userId">
                {{ a.realName || a.username }}（{{ a.username }}）· {{ a.roles.map(r => roleLabels[r] || r).join(' / ') }} · ID {{ a.userId }}
              </option>
            </select>
            <p class="st-hint">没有可选账号时，请先到“账号管理”创建职工账号并分配医生/检查/药师角色。</p>
            <span v-if="fieldErrors.userId" class="st-field-error" role="alert">{{ fieldErrors.userId }}</span>
          </div>
        </template>
        <p v-else class="st-wide st-hint">
          关联账号 ID：{{ form.userId || '—' }}<template v-if="accountRoleText(form.userId)"> · 登录角色：{{ accountRoleText(form.userId) }}</template>
          （账号和角色在“账号管理”维护，医生档案与科室门诊资格分开维护）
        </p>
        <label>工号<input v-model.trim="form.employeeNo" maxlength="32" required>
          <span v-if="fieldErrors.employeeNo" class="st-field-error" role="alert">{{ fieldErrors.employeeNo }}</span>
        </label>
        <label>性别
          <select v-model="form.gender">
            <option value="MALE">男</option><option value="FEMALE">女</option><option value="UNKNOWN">未知</option>
          </select>
          <span v-if="fieldErrors.gender" class="st-field-error" role="alert">{{ fieldErrors.gender }}</span>
        </label>
        <label>职称<input v-model.trim="form.title" maxlength="50">
          <span v-if="fieldErrors.title" class="st-field-error" role="alert">{{ fieldErrors.title }}</span>
        </label>
        <label>擅长方向<input v-model.trim="form.specialty"></label>
        <label>专长标签<input v-model="form.specialtyTags" placeholder="多个用逗号分隔"></label>
        <label class="st-wide">个人简介<textarea v-model="form.introduction" rows="2"></textarea></label>
        <template v-if="!editing">
          <div class="st-wide">
            <span class="st-label">执业科室（可多选；移除的关系将停用并关闭门诊资格）</span>
            <div class="st-checks">
              <label v-for="d in departments" :key="d.departmentId" class="st-check">
                <input type="checkbox" :checked="form.departmentIds.includes(d.departmentId)"
                       @change="onFormDept(d.departmentId, ($event.target as HTMLInputElement).checked)">
                {{ d.departmentName }}
              </label>
            </div>
            <span v-if="fieldErrors.departmentIds" class="st-field-error" role="alert">{{ fieldErrors.departmentIds }}</span>
          </div>
          <label>主执业科室
            <select v-model="form.primaryDepartmentId">
              <option value="">请选择</option>
              <option v-for="id in form.departmentIds" :key="id" :value="id">{{ deptName(id) }}</option>
            </select>
            <span v-if="fieldErrors.primaryDepartmentId" class="st-field-error" role="alert">{{ fieldErrors.primaryDepartmentId }}</span>
          </label>
          <div class="st-wide">
            <span class="st-label">门诊资格（需账号具备有效 DOCTOR 角色；仅本页勾选不代表实际资格，以排班/挂号校验为准）</span>
            <div class="st-checks">
              <label v-for="id in form.departmentIds" :key="id" class="st-check">
                <input type="checkbox" :checked="form.outpatientDepartmentIds.includes(id)"
                       @change="onFormOutpatient(id, ($event.target as HTMLInputElement).checked)">
                {{ deptName(id) }}
              </label>
            </div>
          </div>
        </template>
      </div>
          <div class="tools">
            <button class="accent" :disabled="saving">{{ saving ? '保存中…' : '保存' }}</button>
            <button type="button" :disabled="saving" @click="showForm = false">取消</button>
          </div>
        </form>
      </aside>
    </div>

    <div v-if="loading" class="st-skeleton" role="status" aria-label="正在加载医生">
      <span></span><span></span><span></span>
    </div>
    <p v-else-if="!rows.length">暂无匹配的医生，可调整筛选条件或点击右上角“新增医生”。</p>
    <div v-else class="st-table-wrap">
      <table class="st-table">
        <thead>
          <tr><th>工号</th><th>姓名</th><th>关联账号</th><th>执业科室</th><th>状态</th><th>操作</th></tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="row.doctorId">
            <td>{{ row.employeeNo || '—' }}</td>
            <td>{{ row.doctorName || '—' }}</td>
            <td>
              {{ row.userId || '—' }}
              <div v-if="accountRoleText(row.userId)">
                <span class="st-tag info">{{ accountRoleText(row.userId) }}</span>
              </div>
            </td>
            <td>
              <span v-for="d in row.departments" :key="d.departmentId" class="st-tag"
                    :class="d.isPrimary ? 'ok' : ''">
                {{ d.departmentName }}<template v-if="d.isPrimary"> · 主</template><template v-if="d.outpatientEnabled"> · 门诊</template>
              </span>
              <span v-if="!row.departments.length">—</span>
            </td>
            <td>
              <span class="st-tag" :class="row.status === 'ACTIVE' ? 'ok' : row.status === 'LEFT' ? 'danger' : 'off'">
                {{ statusLabels[row.status] || row.status }}
              </span>
            </td>
            <td>
              <div class="tools">
                <button type="button" @click="openEdit(row)">编辑资料</button>
                <button type="button" @click="openRelation(row)">执业关系</button>
                <select v-model="statusDraft[row.doctorId]" aria-label="修改医生状态">
                  <option v-for="(label, code) in statusLabels" :key="code" :value="code">{{ label }}</option>
                </select>
                <button type="button" :class="{ 'st-danger': statusDraft[row.doctorId] !== 'ACTIVE' }"
                        @click="applyStatus(row)">更新</button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-if="!loading && total > 0" class="st-pager">
      <span>共 {{ total }} 位医生 · 第 {{ page }} / {{ pages }} 页</span>
      <div class="tools">
        <button type="button" :disabled="page <= 1" @click="page--; load()">上一页</button>
        <button type="button" :disabled="page >= pages" @click="page++; load()">下一页</button>
      </div>
    </div>

    <div v-if="showRelation && relationDoctor" class="st-drawer-mask" @click.self="showRelation = false">
      <aside class="st-drawer" role="dialog" aria-label="编辑执业关系">
        <h3>{{ relationDoctor.doctorName || '医生' }} · 执业关系与门诊资格</h3>
        <p class="st-hint">勾选执业科室并指定唯一主科室；门诊资格只能勾选已执业的科室，且账号需具备有效 DOCTOR 角色。取消勾选的科室关系将停用并关闭门诊资格。</p>
        <p v-if="relationError" class="error" role="alert">{{ relationError }}</p>
        <div>
          <div class="row" style="color:#647878;font-size:12px">
            <span>科室</span><span>执业</span><span>主科室</span><span>门诊资格</span>
          </div>
          <div v-for="d in departments" :key="d.departmentId" class="row">
            <span>{{ d.departmentName }}</span>
            <label><input type="checkbox" :checked="relation.departmentIds.includes(d.departmentId)"
                          @change="onRelationDept(d.departmentId, ($event.target as HTMLInputElement).checked)">执业</label>
            <label><input type="radio" name="st-primary-dept" :disabled="!relation.departmentIds.includes(d.departmentId)"
                          :checked="relation.primaryDepartmentId === d.departmentId"
                          @change="relation.primaryDepartmentId = d.departmentId">主</label>
            <label><input type="checkbox" :disabled="!relation.departmentIds.includes(d.departmentId)"
                          :checked="relation.outpatientDepartmentIds.includes(d.departmentId)"
                          @change="onRelationOutpatient(d.departmentId, ($event.target as HTMLInputElement).checked)">门诊</label>
          </div>
        </div>
        <div class="tools">
          <button type="button" class="accent" :disabled="relationSaving" @click="saveRelation">
            {{ relationSaving ? '保存中…' : '保存' }}
          </button>
          <button type="button" :disabled="relationSaving" @click="showRelation = false">取消</button>
        </div>
      </aside>
    </div>
  </div>
</template>
