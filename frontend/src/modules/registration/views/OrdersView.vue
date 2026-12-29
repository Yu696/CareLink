<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import OrderCard from '../components/OrderCard.vue'
import PaginationBar from '../components/PaginationBar.vue'
import { registrationApi } from '../api'
import { orderStatusLabels, payStatusLabels } from '../labels'
import type { OrderView, RelationView } from '../types'
import '../registration.css'

const orders = ref<OrderView[]>([])
const patients = ref<RelationView[]>([])
const patientId = ref('')
const status = ref('')
const payStatus = ref('')
const page = ref(1)
const size = 10
const total = ref(0)
const loading = ref(false)
const busy = ref(false)
const error = ref('')

const selfPatientIds = computed(() => patients.value
  .filter(p => p.relationType === 'SELF' && p.status === 'ACTIVE' && p.patientId)
  .map(p => p.patientId as string))

async function load() {
  loading.value = true
  error.value = ''
  try {
    const result = await registrationApi.listOrders({
      patientId: patientId.value, status: status.value, payStatus: payStatus.value, page: page.value, size,
    })
    orders.value = result.items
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

async function cancel(row: OrderView) {
  const reason = prompt('请输入退号原因（选填）', '')
  if (reason === null) return
  if (!confirm('确定退号？未支付将关闭缴费单，已支付将全额退款。')) return
  busy.value = true
  error.value = ''
  try {
    const result = await registrationApi.cancelOrder(row.registrationId, reason.trim() || undefined)
    ElMessage.success(result.payStatus === 'REFUNDED'
      ? `退号成功，退款单 ${result.refundNo || ''}，金额 ${result.refundAmount ?? ''}`
      : '退号成功，缴费单已关闭')
    await load()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}

async function checkIn(row: OrderView) {
  if (!confirm('确认签到？签到后医生将按排队号叫号。')) return
  busy.value = true
  error.value = ''
  try {
    await registrationApi.checkIn(row.registrationId)
    ElMessage.success('签到成功')
    await load()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}

onMounted(async () => {
  registrationApi.listRelations('MINE', 'ACTIVE').then(rows => { patients.value = rows }).catch(() => undefined)
  await load()
})
</script>

<template>
  <div class="reg-page">
    <div class="reg-page-head">
      <h2>我的挂号</h2>
      <div class="reg-tools">
        <RouterLink class="reg-btn primary" to="/registration">预约挂号</RouterLink>
        <button class="reg-btn" :disabled="loading || busy" @click="load">刷新</button>
      </div>
    </div>

    <section class="reg-card">
      <form class="reg-filter" @submit.prevent="search(1)">
        <label class="reg-field">就诊人
          <select v-model="patientId" class="reg-select">
            <option value="">全部就诊人</option>
            <option v-for="p in patients" :key="p.relationId" :value="p.patientId || ''">{{ p.patientName }}</option>
          </select>
        </label>
        <label class="reg-field">挂号状态
          <select v-model="status" class="reg-select">
            <option value="">全部状态</option>
            <option v-for="(text, key) in orderStatusLabels" :key="key" :value="key">{{ text }}</option>
          </select>
        </label>
        <label class="reg-field">缴费状态
          <select v-model="payStatus" class="reg-select">
            <option value="">全部缴费状态</option>
            <option v-for="(text, key) in payStatusLabels" :key="key" :value="key">{{ text }}</option>
          </select>
        </label>
        <div class="reg-filter-actions">
          <button class="reg-btn primary" :disabled="loading">查询</button>
        </div>
      </form>
    </section>

    <p v-if="error" class="reg-error" role="alert">{{ error }}</p>
    <p v-if="loading" class="reg-hint">正在加载挂号记录…</p>
    <div v-else-if="!orders.length" class="reg-empty">
      暂无挂号记录，<RouterLink class="reg-link" to="/registration">去预约挂号</RouterLink>。
    </div>
    <div v-else class="reg-cards">
      <OrderCard v-for="order in orders" :key="order.registrationId" :order="order" :busy="busy"
                 :self-patient-ids="selfPatientIds" @cancel="cancel" @check-in="checkIn" />
    </div>
    <PaginationBar v-if="total > size" :page="page" :size="size" :total="total" :busy="loading || busy"
                   @change="search" />
  </div>
</template>
