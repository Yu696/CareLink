<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { paymentApi } from '../api'
import { bizTypeLabels, paymentStatusLabels, type PaymentSummary } from '../types'
import '../payment.css'

const status = ref('')
const type = ref('')
const page = ref(1)
const total = ref(0)
const rows = ref<PaymentSummary[]>([])
const loading = ref(true)
const error = ref('')
let version = 0

async function load(next = 1) {
  const current = ++version
  loading.value = true
  error.value = ''
  try {
    const result = await paymentApi.list(next, status.value, type.value)
    if (current !== version) return
    if (next > 1 && !result.items.length) return void load(1)
    rows.value = result.items
    total.value = result.total
    page.value = next
  } catch (e) {
    if (current === version) error.value = (e as Error).message
  } finally {
    if (current === version) loading.value = false
  }
}
onMounted(() => load())
</script>

<template>
  <section class="pay-page">
    <header class="pay-page-head">
      <h2>缴费中心</h2>
      <button class="cl-button secondary" :disabled="loading" @click="load(page)">刷新</button>
    </header>
    <section class="cl-card pay-card">
      <p class="pay-hint">这里显示当前账号的全部缴费单，含代办费用。处方需先到药房签到，审方建单后可缴费。</p>
      <RouterLink class="pay-link" to="/orders">前往我的挂号，查看处方与药房签到 →</RouterLink>
      <div class="pay-lookup-form">
        <select v-model="type" aria-label="费用类型" @change="load()">
          <option value="">全部费用</option>
          <option v-for="(label, key) in bizTypeLabels" :key="key" :value="key">{{ label }}</option>
        </select>
        <select v-model="status" aria-label="缴费状态" @change="load()">
          <option value="">全部状态</option>
          <option v-for="(label, key) in paymentStatusLabels" :key="key" :value="key">{{ label }}</option>
        </select>
      </div>
    </section>
    <p v-if="loading" role="status">正在查询缴费单…</p>
    <div v-else-if="error" role="alert" class="pay-error">
      {{ error }}<button class="pay-retry" @click="load()">重新查询</button>
    </div>
    <p v-else-if="!rows.length" class="cl-card pay-card" role="status">暂无符合条件的缴费单</p>
    <template v-else>
      <article v-for="row in rows" :key="row.payOrderNo" class="cl-card pay-card">
        <header class="pay-head">
          <h3 class="pay-title">{{ row.title }}</h3>
          <span class="pay-tag" :class="row.status === 'PAID' ? 'ok' : row.status === 'PENDING_PAYMENT' ? 'warn' : 'muted'">
            {{ paymentStatusLabels[row.status] }}
          </span>
        </header>
        <p class="pay-sub">{{ bizTypeLabels[row.bizType] }} · {{ new Date(row.createdAt).toLocaleString('zh-CN', {timeZone:'Asia/Shanghai'}) }}</p>
        <p class="pay-sub">业务单号 {{ row.bizOrderNo }}</p>
        <div class="pay-actions">
          <strong class="pay-amount">¥{{ Number(row.amount).toFixed(2) }}</strong>
          <RouterLink :to="'/pay/' + encodeURIComponent(row.payOrderNo)" class="cl-button" :class="{secondary: row.status !== 'PENDING_PAYMENT'}">
            {{ row.status === 'PENDING_PAYMENT' ? '去缴费' : '查看详情' }}
          </RouterLink>
        </div>
      </article>
      <nav class="pay-actions" aria-label="缴费单分页">
        <button class="cl-button secondary" :disabled="page === 1" @click="load(page-1)">上一页</button>
        <span>第 {{ page }} 页 · 共 {{ total }} 单</span>
        <button class="cl-button secondary" :disabled="page*10 >= total" @click="load(page+1)">下一页</button>
      </nav>
    </template>
  </section>
</template>

<style scoped>
.pay-actions { justify-content:space-between }
.pay-title { overflow-wrap:anywhere; min-width:0 }
.pay-sub { margin:6px 0 }
</style>
