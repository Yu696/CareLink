<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PaginationBar from '../components/PaginationBar.vue'
import { registrationApi } from '../api'
import { formatDateTime, label, waitlistStatusLabels, waitlistTypeLabels } from '../labels'
import type { WaitView } from '../types'
import '../registration.css'

const router = useRouter()
const rows = ref<WaitView[]>([])
const page = ref(1)
const size = 10
const total = ref(0)
const loading = ref(false)
const busy = ref(false)
const error = ref('')

const statusClass = (status: string) => {
  if (status === 'NOTIFIED') return 'warn'
  if (status === 'QUEUING') return 'info'
  if (status === 'CONVERTED') return 'ok'
  if (['EXPIRED', 'REJECTED', 'CANCELLED'].includes(status)) return 'danger'
  return ''
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const result = await registrationApi.listWaitlist({ page: page.value, size })
    rows.value = result.items
    total.value = result.total
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

function search(nextPage = 1) {
  page.value = nextPage
  void load()
}

async function cancel(row: WaitView) {
  if (busy.value) return
  if (!confirm('确定取消该候补/加号申请？已预留的号源会归还并通知下一位。')) return
  busy.value = true
  error.value = ''
  try {
    await registrationApi.cancelWaitlist(row.waitlistId)
    ElMessage.success('申请已取消')
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
    await load()
  }
}

async function accept(row: WaitView) {
  if (busy.value) return
  if (!confirm('确认使用预留号源并生成待支付挂号单？请在截止时间前确认。')) return
  busy.value = true
  error.value = ''
  try {
    const created = await registrationApi.acceptWaitlist(row.waitlistId)
    ElMessage.success('已确认转单，请前往挂号详情完成缴费')
    await router.push('/orders/' + created.registrationId)
  } catch (e) {
    error.value = (e as Error).message
    await load()
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="reg-page">
    <div class="reg-page-head">
      <h2>我的候补</h2>
      <div class="reg-tools">
      <div class="reg-tools">
        <RouterLink class="reg-btn primary" to="/registration">去预约挂号</RouterLink>
        <button class="reg-btn" :disabled="loading || busy" @click="load">刷新</button>
      </div>
      </div>
    </div>

    <p class="reg-notice">
      候补预留默认 30 分钟且不晚于时段开始；超时未确认将自动释放号源并顺延下一位。加号申请由该班次医生或管理员审核。
    </p>
    <p v-if="error" class="reg-error" role="alert">{{ error }}</p>
    <p v-if="loading" class="reg-hint">正在加载候补记录…</p>
    <div v-else-if="!rows.length" class="reg-empty">
      暂无候补/加号申请。挂号时若时段已满，可在选号页展开时段后申请候补或加号。
    </div>
    <div v-else class="reg-cards">
      <div v-for="row in rows" :key="row.waitlistId" class="reg-card">
        <div class="reg-item" style="border:0;padding:0">
          <div>
            <h3>
              {{ label(waitlistTypeLabels, row.type) }}
              <span class="reg-tag" :class="statusClass(row.status)">{{ label(waitlistStatusLabels, row.status) }}</span>
            </h3>
            <div class="reg-list-meta">
              <span>申请号 {{ row.waitNo }}</span>
              <span>班次 {{ row.scheduleId }}</span>
              <span v-if="row.targetSlotId">申请时段 {{ row.targetSlotId }}</span>
              <span v-if="row.assignedSlotId">分配时段 {{ row.assignedSlotId }}</span>
            </div>
            <p v-if="row.status === 'NOTIFIED'">
              请于 <strong>{{ formatDateTime(row.expiresAt) }}</strong> 前确认，预留已占用号源。
            </p>
            <p v-if="row.notifiedAt">通知时间 {{ formatDateTime(row.notifiedAt) }}</p>
            <p v-if="row.rejectReason">拒绝原因：{{ row.rejectReason }}</p>
            <p v-if="row.convertedRegistrationId">已转为挂号单
              <RouterLink class="reg-link" :to="'/orders/' + row.convertedRegistrationId">
                查看挂号单
              </RouterLink>
            </p>
          </div>
          <div class="reg-tools">
            <button v-if="row.status === 'NOTIFIED'" class="reg-btn primary" :disabled="busy" @click="accept(row)">
              确认转单
            </button>
            <button v-if="['QUEUING', 'NOTIFIED'].includes(row.status)" class="reg-btn danger"
                    :disabled="busy" @click="cancel(row)">取消申请</button>
          </div>
        </div>
      </div>
    </div>
    <PaginationBar v-if="total > size" :page="page" :size="size" :total="total" :busy="loading || busy"
                   @change="search" />
  </div>
</template>
