<script setup lang="ts">
import { computed, ref } from 'vue'
import { paymentApi } from '../api'
import type { Payment } from '../types'

const props = defineProps<{ payment: Payment }>()
const exam = computed(() => props.payment.bizType === 'EXAM_ORDER')
const entries = computed(() => exam.value
  ? props.payment.items.map(item => ({ key: item.sourceId, label: item.itemName }))
  : [{ key: 'rx', label: '处方 ' + props.payment.bizOrderNo }])
const busy = ref('')
const receipts = ref<Record<string, string>>({})
const errors = ref<Record<string, string>>({})

async function submit(key: string) {
  if (busy.value || receipts.value[key]) return
  busy.value = key
  errors.value[key] = ''
  try {
    const result = await paymentApi.checkIn(props.payment.payOrderNo, exam.value ? key : undefined)
    const time = new Date(result.checkedInAt)
    if (result.checkInStatus !== 'CHECKED_IN' || !Number.isFinite(time.getTime()))
      throw new Error('未收到有效签到回执，请到窗口核实。')
    receipts.value[key] = time.toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' })
  } catch (e) {
    errors.value[key] = (e as Error).message
  } finally {
    busy.value = ''
  }
}
</script>

<template>
  <section class="cl-card pay-card">
    <h3 class="pay-title">{{ exam ? '检查检验签到' : '药房取药签到' }}</h3>
    <p v-if="!payment.selfPatient" class="pay-hint">仅已核验的就诊人本人可线上签到，代办或未核验请到窗口办理。</p>
    <p v-else-if="!payment.checkInEnabled" class="pay-hint">线上签到尚未开通，请到对应窗口签到。缴费结果不受影响。</p>
    <template v-else>
      <p class="pay-hint">{{ exam ? '到达对应检查地点后，请逐项签到。' : '到达药房后，请按整张处方签到。' }}已签到无需重复操作。</p>
      <div v-for="entry in entries" :key="entry.key" class="pay-actions">
        <strong>{{ entry.label }}</strong>
        <span v-if="receipts[entry.key]" class="pay-tag ok" role="status">已签到 · {{ receipts[entry.key] }}</span>
        <button v-else class="cl-button" :disabled="!!busy" @click="submit(entry.key)">
          {{ busy === entry.key ? '提交中…' : errors[entry.key] ? '重新签到' : exam ? '检查签到' : '取药签到' }}
        </button>
        <span v-if="errors[entry.key]" class="pay-error" role="alert">{{ errors[entry.key] }}</span>
      </div>
    </template>
  </section>
</template>
