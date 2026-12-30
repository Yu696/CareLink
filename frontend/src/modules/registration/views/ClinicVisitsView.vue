<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import PaginationBar from '../components/PaginationBar.vue'
import WaitlistAuditDialog from '../components/WaitlistAuditDialog.vue'
import { registrationApi } from '../api'
import {
  label, orderStatusLabels, payStatusLabels, shanghaiDate, timeRange, waitlistStatusLabels,
  waitlistTypeLabels,
} from '../labels'
import type { OrderView, WaitView } from '../types'
import '../registration.css'

const visitDate = ref(shanghaiDate())
const status = ref('')
const rows = ref<OrderView[]>([])
const page = ref(1)
const size = 10
const total = ref(0)
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const waitRows = ref<WaitView[]>([])
const auditOpen = ref(false)
const auditing = ref<WaitView | null>(null)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const result = await registrationApi.listOrders({
      visitDate: visitDate.value, status: status.value, page: page.value, size,
    })
    rows.value = result.items
    total.value = result.total
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

async function loadWaitlist() {
  try {
    const result = await registrationApi.listWaitlist({ type: 'ADD_SLOT', status: 'QUEUING', page: 1, size: 50 })
    waitRows.value = result.items
  } catch {
    waitRows.value = []
  }
}

function search(nextPage = 1) {
  page.value = nextPage
  void load()
}

async function act(row: OrderView, action: 'check-in' | 'visit-complete' | 'no-show') {
  if (busy.value) return
  const labelText = action === 'check-in' ? '签到' : action === 'visit-complete' ? '标记完成就诊' : '标记爽约'
  if (!confirm(`确定为 ${row.patientName} 办理“${labelText}”？`)) return
  busy.value = true
  error.value = ''
  try {
    if (action === 'check-in') await registrationApi.checkIn(row.registrationId)
    else if (action === 'visit-complete') await registrationApi.visitComplete(row.registrationId)
    else await registrationApi.noShow(row.registrationId)
    ElMessage.success(`已${labelText}`)
    await load()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}

function openAudit(row: WaitView) {
  auditing.value = row
  auditOpen.value = true
}

async function auditDone() {
  await Promise.all([load(), loadWaitlist()])
}

onMounted(async () => {
  await Promise.all([load(), loadWaitlist()])
})
</script>

<template>
  <div class="reg-page">
    <div class="reg-page-head">
      <h2>门诊列表</h2>
      <div class="reg-tools">
      <button class="reg-btn" :disabled="loading || busy" @click="load">刷新</button>
      </div>
    </div>

    <section class="reg-card">
      <form class="reg-filter" @submit.prevent="search(1)">
        <label class="reg-field">就诊日期
          <input v-model="visitDate" class="reg-input" type="date" @change="search(1)">
        </label>
        <label class="reg-field">状态
          <select v-model="status" class="reg-select" @change="search(1)">
            <option value="">全部状态</option>
            <option v-for="(text, key) in orderStatusLabels" :key="key" :value="key">{{ text }}</option>
          </select>
        </label>
        <div class="reg-filter-actions">
          <button class="reg-btn primary" :disabled="loading">查询</button>
        </div>
      </form>
      <p class="reg-hint reg-filter-hint">医生仅查看本人出诊记录；管理员可按授权范围操作。</p>
    </section>

    <p v-if="error" class="reg-error" role="alert">{{ error }}</p>
    <section class="reg-card">
      <div class="reg-card-head">
        <h3>当日预约</h3>
        <span class="reg-muted">共 {{ total }} 条</span>
      </div>
      <p v-if="loading" class="reg-hint">正在加载门诊列表…</p>
      <div v-else-if="!rows.length" class="reg-empty">当日暂无预约记录</div>
      <div v-else class="reg-table-wrap">
        <table class="reg-table">
          <thead>
            <tr><th>排队号</th><th>就诊人</th><th>时段</th><th>科室医生</th><th>状态</th><th>缴费</th><th>操作</th></tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="row.registrationId">
              <td>{{ row.queueNo }}</td>
              <td>{{ row.patientName }}<br><small>{{ row.orderNo }}</small></td>
              <td>{{ timeRange(row.startTime, row.endTime) }}</td>
              <td>{{ row.departmentName }} · {{ row.doctorName }}</td>
              <td><span class="reg-tag">{{ label(orderStatusLabels, row.status) }}</span></td>
              <td>{{ label(payStatusLabels, row.payStatus) }}</td>
              <td>
                <div class="reg-tools nowrap">
                  <button v-if="row.status === 'RESERVED'" class="reg-btn primary" :disabled="busy"
                          @click="act(row, 'check-in')">签到</button>
                  <button v-if="row.status === 'CHECKED_IN'" class="reg-btn primary" :disabled="busy"
                          @click="act(row, 'visit-complete')">完成就诊</button>
                  <button v-if="row.status === 'RESERVED'" class="reg-btn danger" :disabled="busy"
                          @click="act(row, 'no-show')">爽约</button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <PaginationBar v-if="total > size" :page="page" :size="size" :total="total" :busy="loading || busy"
                     @change="search" />
    </section>

    <section class="reg-card">
      <div class="reg-card-head">
        <h3>待审核加号申请</h3>
        <span class="reg-tag warn">{{ waitRows.length }} 条</span>
      </div>
      <p v-if="!waitRows.length" class="reg-hint">暂无待审核的加号申请。</p>
      <div v-else class="reg-cards" style="margin-top:10px">
        <div v-for="row in waitRows" :key="row.waitlistId" class="reg-item">
          <div>
            <strong>{{ row.waitNo }}</strong>
            <span class="reg-tag">{{ label(waitlistTypeLabels, row.type) }}</span>
            <span class="reg-tag warn">{{ label(waitlistStatusLabels, row.status) }}</span>
            <p>就诊人 ID {{ row.patientId }} · 班次 {{ row.scheduleId }}
              <template v-if="row.targetSlotId"> · 期望时段 {{ row.targetSlotId }}</template>
            </p>
          </div>
          <button class="reg-btn primary" :disabled="busy" @click="openAudit(row)">审核</button>
        </div>
      </div>
    </section>

    <WaitlistAuditDialog :open="auditOpen" :wait="auditing" @close="auditOpen = false"
                         @done="auditDone" />
  </div>
</template>
