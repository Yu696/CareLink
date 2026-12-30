<script setup lang="ts">
import { computed } from 'vue'
import {
  canCancelOrder, canCheckInOrder, label, money, orderStatusLabels, payStatusLabels, sourceLabels, timeRange,
} from '../labels'
import type { OrderView } from '../types'

const props = defineProps<{ order: OrderView; busy?: boolean; selfPatientIds?: string[] }>()
const emit = defineEmits<{
  (e: 'cancel', order: OrderView): void
  (e: 'check-in', order: OrderView): void
}>()

const cancelable = computed(() => canCancelOrder(props.order.status, props.order.startTime))
const checkable = computed(() => canCheckInOrder(
  props.order.status, props.order.visitDate, props.order.patientId, props.selfPatientIds ?? []))
const statusClass = computed(() => {
  if (props.order.status === 'RESERVED' || props.order.status === 'VISITED' || props.order.status === 'CHECKED_IN') return 'ok'
  if (props.order.status === 'PENDING_PAYMENT') return 'warn'
  if (props.order.status === 'CANCELLED' || props.order.status === 'SUSPENDED_CANCELLED' || props.order.status === 'NO_SHOW') return 'danger'
  return ''
})
</script>

<template>
  <div class="reg-card">
    <div class="reg-item" style="border:0;padding:0">
      <div>
        <h3>
          {{ order.departmentName }} · {{ order.doctorName }}
          <span class="reg-tag" :class="statusClass">{{ label(orderStatusLabels, order.status) }}</span>
          <span class="reg-tag" :class="order.payStatus === 'PAID' ? 'ok' : order.payStatus === 'REFUNDED' ? 'info' : 'warn'">
            {{ label(payStatusLabels, order.payStatus) }}
          </span>
        </h3>
        <p>
          {{ order.visitDate }} {{ timeRange(order.startTime, order.endTime) }} · {{ order.roomName }} ·
          {{ order.registrationLevelName }} {{ money(order.registrationFee) }}
        </p>
        <div class="reg-list-meta">
          <span>就诊人 {{ order.patientName }}</span>
          <span>排队号 {{ order.queueNo }}</span>
          <span>单号 {{ order.orderNo }}</span>
          <span>来源 {{ label(sourceLabels, order.sourceType) }}</span>
          <span v-if="order.refundNo">退款单 {{ order.refundNo }}</span>
        </div>
      </div>
      <div class="reg-tools">
        <RouterLink class="reg-btn outline" :to="'/orders/' + order.registrationId">查看详情</RouterLink>
        <RouterLink v-if="['CHECKED_IN','VISITED'].includes(order.status)" class="reg-btn primary"
                    :to="'/orders/' + order.registrationId">处方与药房签到</RouterLink>
        <RouterLink v-if="order.status === 'PENDING_PAYMENT' && order.payOrderNo" class="reg-btn primary"
                    :to="'/pay/' + order.payOrderNo + '?registrationId=' + order.registrationId">去缴费</RouterLink>
        <button v-if="checkable" type="button" class="reg-btn primary" :disabled="busy"
                @click="emit('check-in', order)">签到</button>
        <button v-if="cancelable" type="button" class="reg-btn danger" :disabled="busy"
                @click="emit('cancel', order)">退号</button>
      </div>
    </div>
  </div>
</template>
