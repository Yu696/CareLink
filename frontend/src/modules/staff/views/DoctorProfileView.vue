<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { staffApi } from '../api'
import type { DoctorView } from '../types'
import '../staff.css'

const statusLabels: Record<string, string> = { ACTIVE: '在职', INACTIVE: '停用', LEFT: '离职' }
const genderLabels: Record<string, string> = { MALE: '男', FEMALE: '女', UNKNOWN: '未知' }

const doctor = ref<DoctorView | null>(null)
const loading = ref(false)
const error = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    doctor.value = await staffApi.getMyDoctor()
  } catch (e) {
    doctor.value = null
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="cl-card clinical st-page">
    <h2>医生档案</h2>
    <p class="st-hint">仅展示当前登录账号关联的医生档案与执业科室；档案、科室与门诊资格由管理员在医生管理中维护。</p>
    <p v-if="error" class="error" role="alert">{{ error }} <button type="button" @click="load">重试</button></p>
    <div v-if="loading" class="st-skeleton" role="status" aria-label="正在加载医生档案">
      <span></span><span></span><span></span>
    </div>
    <template v-else-if="doctor">
      <div class="st-head">
        <h3>{{ doctor.doctorName || '—' }}</h3>
        <span class="st-tag" :class="doctor.status === 'ACTIVE' ? 'ok' : doctor.status === 'LEFT' ? 'danger' : 'off'">
          {{ statusLabels[doctor.status] || doctor.status }}
        </span>
      </div>
      <dl class="st-dl">
        <dt>档案 ID</dt><dd>{{ doctor.doctorId }}</dd>
        <dt>关联账号 ID</dt><dd>{{ doctor.userId || '—' }}</dd>
        <dt>工号</dt><dd>{{ doctor.employeeNo || '—' }}</dd>
        <dt>性别</dt><dd>{{ genderLabels[doctor.gender || ''] || doctor.gender || '—' }}</dd>
        <dt>职称</dt><dd>{{ doctor.title || '—' }}</dd>
        <dt>擅长方向</dt><dd>{{ doctor.specialty || '—' }}</dd>
        <dt>专长标签</dt>
        <dd>
          <span v-for="tag in doctor.specialtyTags" :key="tag" class="st-tag">{{ tag }}</span>
          <span v-if="!doctor.specialtyTags.length">—</span>
        </dd>
        <dt>个人简介</dt><dd>{{ doctor.introduction || '—' }}</dd>
      </dl>
      <section>
        <h3>执业科室与门诊资格</h3>
        <p class="st-hint">门诊资格需同时满足账号启用、有效 DOCTOR 角色、档案在职、科室与执业关系启用及本科室门诊开关开启；能否排班和挂号以排班发布与挂号下单校验为准。</p>
        <div v-if="doctor.departments.length" class="st-table-wrap">
          <table class="st-table" style="min-width:420px">
            <thead><tr><th>科室</th><th>主执业科室</th><th>门诊资格开关</th></tr></thead>
            <tbody>
              <tr v-for="d in doctor.departments" :key="d.departmentId">
                <td>{{ d.departmentName }}</td>
                <td><span class="st-tag" :class="d.isPrimary ? 'ok' : 'off'">{{ d.isPrimary ? '主科室' : '非主科室' }}</span></td>
                <td>
                  <span class="st-tag" :class="d.outpatientEnabled ? 'ok' : 'off'">
                    {{ d.outpatientEnabled ? '已开启' : '未开启' }}
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else>暂无有效执业科室</p>
      </section>
    </template>
  </div>
</template>
