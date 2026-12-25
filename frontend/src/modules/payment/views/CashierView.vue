<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { request } from '../../../api'
import { paymentApi } from '../api'
import {
  bizTypeLabels, itemTypeLabels, paymentStatusLabels, registrationStatusLabels,
  transactionStatusLabels, type Payment, type RegistrationPaymentState,
} from '../types'
import '../payment.css'

const route = useRoute()
const router = useRouter()

const payOrderNo = computed(() => String(route.params.payOrderNo || ''))
const registrationId = computed(() => {
  const raw = route.query.registrationId
  const value = Array.isArray(raw) ? raw[0] : raw
  return value ? String(value) : ''
})

const payment = ref<Payment | null>(null)
const loading = ref(false)
const paying = ref(false)
const error = ref('')
const registrationPending = ref(false)
const registrationMessage = ref('')
const checkingRegistration = ref(false)

const statusClass = computed(() => {
  const status = payment.value?.status
  if (status === 'PAID') return 'ok'
  if (status === 'PENDING_PAYMENT') return 'warn'
  if (status === 'REFUNDED') return 'info'
  return 'muted'
})

const money = (value?: number | string | null) => '¥' + Number(value ?? 0).toFixed(2)
const quantityText = (value: number) => String(Number(value))
const formatDateTime = (value?: string | null) => value
  ? new Date(value).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' })
  : '—'

async function loadPayment() {
  const no = payOrderNo.value
  if (!no) {
    payment.value = null
    error.value = '缺少缴费单号'
    return
  }
  loading.value = true
  error.value = ''
  try {
    payment.value = await paymentApi.detail(no)
    registrationPending.value = false
    registrationMessage.value = ''
  } catch (e) {
    payment.value = null
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

async function confirmRegistration() {
  if (!registrationId.value || checkingRegistration.value) return
  checkingRegistration.value = true
  try {
    const state = await request<RegistrationPaymentState>(
      'GET', '/registration/orders/' + encodeURIComponent(registrationId.value))
    if (state.payStatus === 'PAID' && ['RESERVED', 'CHECKED_IN', 'VISITED'].includes(state.status)) {
      registrationPending.value = false
      registrationMessage.value = ''
      await router.replace('/orders/' + encodeURIComponent(registrationId.value))
      return
    }
    registrationPending.value = true
    registrationMessage.value = state.status === 'PENDING_PAYMENT'
      ? '缴费已成功，挂号状态仍为待支付，请稍后刷新确认。'
      : '挂号单当前状态：' + (registrationStatusLabels[state.status] || state.status) + '，请刷新确认。'
  } catch (e) {
    registrationPending.value = true
    registrationMessage.value = (e as Error).message
  } finally {
    checkingRegistration.value = false
  }
}

async function pay() {
  if (!payment.value || paying.value) return
  paying.value = true
  error.value = ''
  const no = payment.value.payOrderNo
  try {
    const result = await paymentApi.pay(no)
    payment.value = result
    ElMessage.success('模拟支付成功')
    if (result.bizType === 'REGISTRATION' && registrationId.value) {
      await confirmRegistration()
    }
  } catch (e) {
    // 结果不明时不自动重查、不在本地标记支付成功；由用户手动重新查询。
    error.value = (e as Error).message
  } finally {
    paying.value = false
  }
}

watch(payOrderNo, () => { void loadPayment() })
onMounted(loadPayment)
</script>

<template>
  <section class="pay-page">
    <div class="pay-page-head">
      <h2>收银台</h2>
      <RouterLink v-if="payment && payment.bizType === 'REGISTRATION' && registrationId && !registrationPending"
                  class="pay-link" :to="'/orders/' + encodeURIComponent(registrationId)">
        查看挂号详情
      </RouterLink>
    </div>

    <div v-if="error" class="pay-error" role="alert">
      <span>{{ error }}</span>
      <button type="button" class="pay-retry" :disabled="loading" @click="loadPayment">重新查询</button>
    </div>

    <div v-if="loading && !payment" class="cl-card pay-skeleton" aria-live="polite">正在查询缴费单…</div>

    <template v-else-if="payment">
      <section class="cl-card pay-card">
        <header class="pay-head">
          <div>
            <h3 class="pay-title">{{ payment.title }}</h3>
            <p class="pay-sub">
              缴费单号 {{ payment.payOrderNo }} · {{ bizTypeLabels[payment.bizType] || payment.bizType }}
            </p>
          </div>
          <span class="pay-tag" :class="statusClass">{{ paymentStatusLabels[payment.status] || payment.status }}</span>
        </header>

        <dl class="pay-meta">
          <dt>业务单号</dt><dd>{{ payment.bizOrderNo }}</dd>
          <dt>应付金额</dt><dd><strong class="pay-amount">{{ money(payment.amount) }}</strong></dd>
          <dt>已付金额</dt><dd>{{ money(payment.paidAmount) }}</dd>
          <dt>已退金额</dt><dd>{{ money(payment.refundedAmount) }}</dd>
          <template v-if="payment.paidAt"><dt>支付时间</dt><dd>{{ formatDateTime(payment.paidAt) }}</dd></template>
          <template v-if="payment.closedAt"><dt>关闭时间</dt><dd>{{ formatDateTime(payment.closedAt) }}</dd></template>
        </dl>

        <div class="pay-table-wrap">
          <table class="pay-table">
            <thead>
              <tr><th>费用明细</th><th>类型</th><th>单价</th><th>数量</th><th>金额</th></tr>
            </thead>
            <tbody>
              <tr v-for="item in payment.items" :key="item.sourceId">
                <td>{{ item.itemName }}</td>
                <td>{{ itemTypeLabels[item.itemType] || item.itemType }}</td>
                <td>{{ money(item.unitPrice) }}</td>
                <td>{{ quantityText(item.quantity) }}</td>
                <td>{{ money(item.amount) }}</td>
              </tr>
            </tbody>
          </table>
        </div>

        <div class="pay-actions">
          <template v-if="payment.status === 'PENDING_PAYMENT'">
            <button type="button" class="cl-button" :disabled="paying" @click="pay">
              {{ paying ? '支付处理中…' : '模拟支付 ' + money(payment.amount) }}
            </button>
            <span class="pay-hint">仅实训环境开启模拟支付，支付结果以服务端为准。</span>
          </template>
          <template v-else-if="payment.status === 'PAID'">
            <RouterLink v-if="payment.bizType === 'REGISTRATION' && registrationId && !registrationPending"
                        class="cl-button secondary"
                        :to="'/orders/' + encodeURIComponent(registrationId)">查看挂号详情</RouterLink>
            <RouterLink v-else to="/home" class="cl-button secondary">返回首页</RouterLink>
            <span class="pay-hint">支付已完成，无需再次支付。</span>
          </template>
          <span v-else-if="payment.status === 'CLOSED'" class="pay-hint">缴费单已关闭，无需支付。</span>
          <span v-else-if="payment.status === 'REFUNDED'" class="pay-hint">缴费单已全额退款，退款结果以原缴费单为准。</span>
        </div>
      </section>

      <section v-if="registrationPending" class="cl-card pay-notice" role="status">
        <h3>缴费成功，挂号状态待确认</h3>
        <p>{{ registrationMessage || '请刷新挂号状态，确认前请勿重复支付。' }}</p>
        <button type="button" class="cl-button" :disabled="checkingRegistration" @click="confirmRegistration">
          {{ checkingRegistration ? '正在核对…' : '刷新挂号状态' }}
        </button>
      </section>

      <section v-if="payment.transaction" class="cl-card pay-block">
        <h3>支付流水</h3>
        <dl class="pay-meta">
          <dt>流水号</dt><dd>{{ payment.transaction.transactionNo }}</dd>
          <dt>渠道</dt><dd>{{ payment.transaction.channel === 'MOCK' ? '模拟支付' : payment.transaction.channel }}</dd>
          <dt>状态</dt>
          <dd>{{ transactionStatusLabels[payment.transaction.status] || payment.transaction.status }}</dd>
          <dt>支付时间</dt><dd>{{ formatDateTime(payment.transaction.paidAt) }}</dd>
        </dl>
      </section>

      <section v-if="payment.refund" class="cl-card pay-block">
        <h3>退款信息</h3>
        <dl class="pay-meta">
          <dt>退款单号</dt><dd>{{ payment.refund.refundNo }}</dd>
          <dt>退款金额</dt><dd>{{ money(payment.refund.refundAmount) }}</dd>
          <dt>退款时间</dt><dd>{{ formatDateTime(payment.refund.refundedAt) }}</dd>
        </dl>
      </section>
    </template>

    <div v-else-if="!error" class="cl-card blank">未查询到缴费单</div>
  </section>
</template>
