<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { staffApi } from '../api'
import type { Department, DepartmentSave } from '../types'
import '../staff.css'

interface DepartmentForm {
  departmentId: string
  departmentCode: string
  departmentName: string
  parentId: string
  description: string
  serviceScope: string
  keywords: string
  location: string
  phone: string
  sortOrder: number
}

const emptyForm = (): DepartmentForm => ({
  departmentId: '', departmentCode: '', departmentName: '', parentId: '', description: '',
  serviceScope: '', keywords: '', location: '', phone: '', sortOrder: 0,
})

const rows = ref<Department[]>([])
const all = ref<Department[]>([])
const keyword = ref('')
const status = ref('')
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const showForm = ref(false)
const editing = ref(false)
const form = reactive<DepartmentForm>(emptyForm())
const fieldErrors = reactive<Record<string, string>>({})

function clearFieldErrors() {
  for (const key of Object.keys(fieldErrors)) delete fieldErrors[key]
}

function validateForm() {
  clearFieldErrors()
  const code = form.departmentCode.trim()
  const name = form.departmentName.trim()
  if (!code) fieldErrors.departmentCode = '请输入科室编码'
  else if (code.length > 32) fieldErrors.departmentCode = '科室编码不能超过 32 个字符'
  if (!name) fieldErrors.departmentName = '请输入科室名称'
  else if (name.length > 100) fieldErrors.departmentName = '科室名称不能超过 100 个字符'
  if (form.phone.trim().length > 20) fieldErrors.phone = '联系电话不能超过 20 个字符'
  if (form.location.trim().length > 200) fieldErrors.location = '院内位置不能超过 200 个字符'
  return Object.keys(fieldErrors).length === 0
}

const parentOptions = computed(() => all.value.filter(d => d.departmentId !== form.departmentId))
const parentName = (id?: string | null) => all.value.find(d => d.departmentId === id)?.departmentName || '—'

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [filtered, everything] = await Promise.all([
      staffApi.listDepartments({ keyword: keyword.value, status: status.value }),
      staffApi.listDepartments(),
    ])
    rows.value = filtered
    all.value = everything
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

function search() { void load() }

function openCreate() {
  Object.assign(form, emptyForm())
  clearFieldErrors()
  editing.value = false
  showForm.value = true
}

function openEdit(row: Department) {
  clearFieldErrors()
  Object.assign(form, {
    departmentId: row.departmentId, departmentCode: row.departmentCode, departmentName: row.departmentName,
    parentId: row.parentId || '', description: row.description || '', serviceScope: row.serviceScope || '',
    keywords: row.keywords.join('，'), location: row.location || '', phone: row.phone || '',
    sortOrder: row.sortOrder,
  })
  editing.value = true
  showForm.value = true
}

function payload(): DepartmentSave {
  return {
    departmentCode: form.departmentCode.trim(),
    departmentName: form.departmentName.trim(),
    parentId: form.parentId || null,
    description: form.description.trim() || null,
    serviceScope: form.serviceScope.trim() || null,
    keywords: form.keywords.split(/[,，]/).map(k => k.trim()).filter(Boolean),
    location: form.location.trim() || null,
    phone: form.phone.trim() || null,
    sortOrder: Number.isFinite(Number(form.sortOrder)) ? Number(form.sortOrder) : 0,
  }
}

async function save() {
  if (saving.value) return
  if (!validateForm()) return
  saving.value = true
  error.value = ''
  try {
    if (editing.value) {
      await staffApi.updateDepartment(form.departmentId, payload())
      ElMessage.success('科室已更新')
    } else {
      await staffApi.createDepartment(payload())
      ElMessage.success('科室已新增')
    }
    showForm.value = false
    await load()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    saving.value = false
  }
}

async function toggle(row: Department) {
  const enable = row.status !== 'ENABLED'
  if (!confirm(`确定${enable ? '启用' : '停用'}科室“${row.departmentName}”？`)) return
  error.value = ''
  try {
    await staffApi.setDepartmentStatus(row.departmentId, enable ? 'ENABLED' : 'DISABLED')
    ElMessage.success(enable ? '科室已启用' : '科室已停用')
    await load()
  } catch (e) {
    error.value = (e as Error).message
  }
}

onMounted(load)
</script>

<template>
  <div class="cl-card clinical st-page">
    <div class="st-head">
      <h2>科室管理</h2>
      <button type="button" class="accent" @click="openCreate">新增科室</button>
    </div>
    <form class="tools" @submit.prevent="search">
      <input v-model.trim="keyword" class="grow" placeholder="科室名称或编码" aria-label="科室名称或编码">
      <select v-model="status" aria-label="状态筛选" @change="search">
        <option value="">全部状态</option>
        <option value="ENABLED">启用</option>
        <option value="DISABLED">停用</option>
      </select>
      <button :disabled="loading">查询</button>
    </form>
    <p v-if="error" class="error" role="alert">{{ error }} <button type="button" @click="load">重试</button></p>

    <div v-if="showForm" class="st-drawer-mask" @click.self="showForm = false">
      <aside class="st-drawer" role="dialog" :aria-label="editing ? '编辑科室' : '新增科室'">
        <h3>{{ editing ? '编辑科室' : '新增科室' }}</h3>
        <form class="stack" novalidate @submit.prevent="save">
          <div class="st-form-grid">
            <label>科室编码<input v-model.trim="form.departmentCode" maxlength="32" required>
              <span v-if="fieldErrors.departmentCode" class="st-field-error" role="alert">{{ fieldErrors.departmentCode }}</span>
            </label>
            <label>科室名称<input v-model.trim="form.departmentName" maxlength="100" required>
              <span v-if="fieldErrors.departmentName" class="st-field-error" role="alert">{{ fieldErrors.departmentName }}</span>
            </label>
            <label>上级科室
              <select v-model="form.parentId">
                <option value="">无（根科室）</option>
                <option v-for="item in parentOptions" :key="item.departmentId" :value="item.departmentId">
                  {{ item.departmentName }}{{ item.status === 'DISABLED' ? '（停用）' : '' }}
                </option>
              </select>
            </label>
            <label>排序<input v-model.number="form.sortOrder" type="number" step="1"></label>
            <label>关键词<input v-model="form.keywords" placeholder="多个用逗号分隔，如：内科，发热"></label>
            <label>联系电话<input v-model.trim="form.phone" maxlength="20">
              <span v-if="fieldErrors.phone" class="st-field-error" role="alert">{{ fieldErrors.phone }}</span>
            </label>
            <label>院内位置<input v-model.trim="form.location" maxlength="200">
              <span v-if="fieldErrors.location" class="st-field-error" role="alert">{{ fieldErrors.location }}</span>
            </label>
            <label class="st-wide">诊疗范围<textarea v-model="form.serviceScope" rows="2"></textarea></label>
            <label class="st-wide">科室介绍<textarea v-model="form.description" rows="2"></textarea></label>
          </div>
          <div class="tools">
            <button class="accent" :disabled="saving">{{ saving ? '保存中…' : '保存' }}</button>
            <button type="button" :disabled="saving" @click="showForm = false">取消</button>
          </div>
        </form>
      </aside>
    </div>

    <div v-if="loading" class="st-skeleton" role="status" aria-label="正在加载科室">
      <span></span><span></span><span></span>
    </div>
    <p v-else-if="!rows.length">暂无匹配的科室，可调整筛选条件或点击右上角“新增科室”。</p>
    <div v-else class="st-table-wrap">
      <table class="st-table">
        <thead>
          <tr><th>科室编码</th><th>科室名称</th><th>上级科室</th><th>排序</th><th>关键词</th><th>状态</th><th>操作</th></tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="row.departmentId">
            <td>{{ row.departmentCode }}</td>
            <td>{{ row.departmentName }}</td>
            <td>{{ parentName(row.parentId) }}</td>
            <td>{{ row.sortOrder }}</td>
            <td>
              <span v-for="tag in row.keywords" :key="tag" class="st-tag">{{ tag }}</span>
              <span v-if="!row.keywords.length">—</span>
            </td>
            <td>
              <span class="st-tag" :class="row.status === 'ENABLED' ? 'ok' : 'off'">
                {{ row.status === 'ENABLED' ? '启用' : '停用' }}
              </span>
            </td>
            <td>
              <div class="tools">
                <button type="button" @click="openEdit(row)">编辑</button>
                <button type="button" :class="{ 'st-danger': row.status === 'ENABLED' }"
                        @click="toggle(row)">{{ row.status === 'ENABLED' ? '停用' : '启用' }}</button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
