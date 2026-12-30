<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import RescheduleDialog from '../components/RescheduleDialog.vue'
import PrescriptionPanel from '../components/PrescriptionPanel.vue'
import { registrationApi } from '../api'
import {
  canCancelOrder, formatDateTime, label, money, orderStatusLabels, payStatusLabels,
  sourceLabels, timeRange,
} from '../labels'
import type { OrderView, RescheduleView } from '../types'
import '../registration.css'

const route = useRoute()
const router = useRouter()
const order = ref<OrderView | null>(null)
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const rescheduleOpen = ref(false)

const registrationId = computed(() => String(route.params.registrationId || ''))
const cancelable = computed(() => !!order.value && canCancelOrder(order.value.status, order.value.startTime))
const statusClass = computed(() => {
  if (!order.value) return ''
  if (['RESERVED', 'CHECKED_IN', 'VISITED'].includes(order.value.status)) return 'ok'
  if (order.value.status === 'PENDING_PAYMENT') return 'warn'
  if (['CANCELLED', 'SUSPENDED_CANCELLED', 'NO_SHOW'].includes(order.value.status)) return 'danger'
  return ''
})

async function load() {
  if (!registrationId.value) return
  loading.value = true
  error.value = ''
  try {
    order.value = await registrationApi.getOrder(registrationId.value)
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

async function cancel() {
  if (!order.value || busy.value) return
  const reason = prompt('请输入退号原因（选填）', '')
  if (reason === null) return
  if (!confirm('确定退号？未支付将关闭缴费单，已支付将全额退款。')) return
  busy.value = true
  error.value = ''
  try {
    const result = await registrationApi.cancelOrder(order.value.registrationId, reason.trim() || undefined)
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

async function rescheduled(result: RescheduleView) {
  const id = result.newRegistration.registrationId
  await router.replace('/orders/' + id)
  await load()
}

watch(registrationId, () => { void load() })
onMounted(load)
</script>

<template>
  <div class="reg-page">
    <div class="reg-page-head">
      <h2>挂号详情</h2>
      <div class="reg-tools">
      <div class="reg-tools">
        <RouterLink class="reg-btn outline" to="/orders">返回列表</RouterLink>
        <button class="reg-btn" :disabled="loading || busy" @click="load">刷新状态</button>
      </div>
      </div>
    </div>

    <p v-if="error" class="reg-error" role="alert">{{ error }}</p>
    <p v-if="loading && !order" class="reg-hint">正在加载挂号详情…</p>
    <div v-else-if="!order" class="reg-empty">未找到挂号单</div>
    <template v-else>
      <PrescriptionPanel v-if="order.registrationId === registrationId && ['CHECKED_IN','VISITED'].includes(order.status)"
                         :registration-id="order.registrationId" :key="order.registrationId" />
      <section class="reg-card">
        <div class="reg-tools" style="justify-content:space-between">
          <h2>
            挂号状态
            <span class="reg-tag" :class="statusClass">{{ label(orderStatusLabels, order.status) }}</span>
            <span class="reg-tag" :class="order.payStatus === 'PAID' ? 'ok' : order.payStatus === 'REFUNDED' ? 'info' : 'warn'">
              {{ label(payStatusLabels, order.payStatus) }}
            </span>
          </h2>
          <div class="reg-tools">
            <RouterLink v-if="order.status === 'PENDING_PAYMENT' && order.payOrderNo" class="reg-btn primary"
                        :to="'/pay/' + order.payOrderNo + '?registrationId=' + order.registrationId">去缴费</RouterLink>
            <button v-if="cancelable" class="reg-btn" :disabled="busy" @click="rescheduleOpen = true">改约</button>
            <button v-if="cancelable" class="reg-btn danger" :disabled="busy" @click="cancel">退号</button>
          </div>
        </div>
        <p class="reg-hint">状态以医院服务端回查结果为准；支付后若状态未更新，请点击“刷新状态”。</p>
      </section>

      <section class="reg-card">
        <h3>就诊信息</h3>
        <dl class="reg-dl" style="margin-top:10px">
          <dt>挂号单号</dt><dd>{{ order.orderNo }}（ID {{ order.registrationId }}）</dd>
          <dt>就诊人</dt><dd>{{ order.patientName }}（{{ order.patientId }}）</dd>
          <dt>科室 / 医生</dt><dd>{{ order.departmentName }} · {{ order.doctorName }}</dd>
          <dt>就诊日期</dt><dd>{{ order.visitDate }} {{ timeRange(order.startTime, order.endTime) }}</dd>
          <dt>诊室 / 号别</dt><dd>{{ order.roomName }} · {{ order.registrationLevelName }}</dd>
          <dt>排队号</dt><dd>{{ order.queueNo }}</dd>
          <dt>挂号费</dt><dd>{{ money(order.registrationFee) }}</dd>
          <dt>来源</dt><dd>{{ label(sourceLabels, order.sourceType) }}
            <template v-if="order.sourceType === 'AI_TRIAGE'">
              （导诊结果 {{ order.sourceId || '—' }} · {{ order.selectionMode || '—' }}）
            </template>
          </dd>
        </dl>
      </section>

      <section class="reg-card">
        <h3>缴费与退款</h3>
        <dl class="reg-dl" style="margin-top:10px">
          <dt>缴费单号</dt><dd>{{ order.payOrderNo || '—' }}</dd>
          <dt>缴费状态</dt><dd>{{ label(payStatusLabels, order.payStatus) }}</dd>
          <dt>支付时间</dt><dd>{{ formatDateTime(order.paidAt) }}</dd>
          <dt>退款单号</dt><dd>{{ order.refundNo || '—' }}</dd>
          <dt>退款时间</dt><dd>{{ formatDateTime(order.refundedAt) }}</dd>
          <dt>签到时间</dt><dd>{{ formatDateTime(order.checkedInAt) }}</dd>
          <dt>完成时间</dt><dd>{{ formatDateTime(order.visitFinishedAt) }}</dd>
          <dt>取消时间</dt><dd>{{ formatDateTime(order.cancelledAt) }}</dd>
          <dt>取消原因</dt><dd>{{ order.cancelReason || '—' }}</dd>
          <dt v-if="order.previousOrderId">原挂号单</dt>
          <dd v-if="order.previousOrderId">
            <RouterLink class="reg-link" :to="'/orders/' + order.previousOrderId">{{ order.previousOrderId }}</RouterLink>
          </dd>
        </dl>
      </section>
    </template>

    <RescheduleDialog :open="rescheduleOpen" :order="order" @close="rescheduleOpen = false"
                      @rescheduled="rescheduled" />
  </div>
</template>
