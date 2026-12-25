<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { registrationApi } from '../api'
import { label, relationTypeLabels } from '../labels'
import type { RelationView } from '../types'
import '../registration.css'

const rows = ref<RelationView[]>([])
const loading = ref(false)
const busy = ref(false)
const error = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    rows.value = await registrationApi.listRelations('INCOMING', 'PENDING')
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

async function review(row: RelationView, approved: boolean) {
  if (busy.value) return
  if (!confirm(approved
    ? `批准 ${row.applicantName || ''} 的关系申请（${row.patientName || ''}）？`
    : `拒绝 ${row.applicantName || ''} 的关系申请（${row.patientName || ''}）？`)) return
  busy.value = true
  error.value = ''
  try {
    await registrationApi.confirmRelation(row.relationId, approved)
    ElMessage.success(approved ? '已批准，关系生效' : '已拒绝申请')
    await load()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="reg-page">
    <div class="reg-page-head">
      <h2>关系审核</h2>
      <div class="reg-tools">
      <button class="reg-btn" :disabled="loading || busy" @click="load">刷新</button>
      </div>
    </div>

    <p class="reg-hint">待核验的患者关系申请。申请人不能自行审批本人关系；需由已核验本人或授权管理员处理。</p>
    <p v-if="error" class="reg-error" role="alert">{{ error }}</p>
    <p v-if="loading" class="reg-hint">正在加载待核验申请…</p>
    <div v-else-if="!rows.length" class="reg-empty">暂无待核验的关系申请</div>
    <div v-else class="reg-cards">
      <div v-for="row in rows" :key="row.relationId" class="reg-card">
        <div class="reg-item" style="border:0;padding:0">
          <div>
            <h3>
              {{ row.applicantName || '申请人' }}
              <span class="reg-tag warn">待核验</span>
            </h3>
            <p>
              申请关系：{{ label(relationTypeLabels, row.relationType) }} ·
              就诊人：{{ row.patientName || '—' }}
            </p>
            <div class="reg-list-meta">
              <span>申请人账号 {{ row.applicantUserId || '—' }}</span>
              <span>申请时间 {{ row.createTime ? new Date(row.createTime).toLocaleString('zh-CN') : '—' }}</span>
            </div>
          </div>
          <div class="reg-tools">
            <button class="reg-btn primary" :disabled="busy" @click="review(row, true)">批准</button>
            <button class="reg-btn danger" :disabled="busy" @click="review(row, false)">拒绝</button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
