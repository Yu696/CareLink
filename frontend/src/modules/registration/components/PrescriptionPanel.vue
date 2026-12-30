<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { request } from '../../../api'
import { paymentStatusLabels } from '../../payment/types'
import { money } from '../labels'

type Rx = {
  prescriptionNo: string
  pharmacyStatus: string
  totalAmount?: number
  payOrderNo?: string
  payStatus?: string
}
const props = defineProps<{registrationId:string}>()
const base = '/registration/orders/' + encodeURIComponent(props.registrationId) + '/prescriptions'
const labels: Record<string,string> = {
  CONFIRMED:'待药房签到', CHECKED_IN:'已签到，等待药师处理', CALLED:'已叫号，请前往窗口',
  REVIEWED:'审方通过，等待药房建单', WAIT_PAY:'等待缴费单同步', REJECTED:'已退方，请联系开方医生',
  CANCELLED:'处方已取消', DISPENSED:'已发药', RETURNED:'已退方', PAID:'已缴费，请等候取药'
}
const rows = ref<Rx[]>([])
const loading = ref(false)
const busy = ref('')
const error = ref('')
const checkError = ref('')
const signed = ref(new Set<string>())
let timer: number | undefined
async function load() {
  if (loading.value || busy.value) return
  loading.value = true
  try {
    rows.value = await request<Rx[]>('GET',base)
    error.value = ''
  } catch (e) {
    error.value = (e as Error).message
  } finally { loading.value = false }
}
function canSign(rx:Rx) {
  return rx.pharmacyStatus === 'CONFIRMED' && !signed.value.has(rx.prescriptionNo) && !rx.payOrderNo
}
async function checkIn(rx:Rx) {
  if (!canSign(rx) || loading.value || busy.value) return
  busy.value = rx.prescriptionNo
  checkError.value = ''
  try {
    const result = await request<{checkInStatus:string,checkedInAt:string}>('POST',
      base + '/' + encodeURIComponent(rx.prescriptionNo) + '/check-in')
    if (result.checkInStatus !== 'CHECKED_IN' || !result.checkedInAt) throw new Error('未收到签到回执，请刷新核实。')
    signed.value.add(rx.prescriptionNo)
    rx.pharmacyStatus = 'CHECKED_IN'
  } catch (e) {
    checkError.value = (e as Error).message
  } finally { busy.value = '' }
  await load()
}
function refreshVisible() {
  if (!document.hidden && !error.value && (!rows.value.length || rows.value.some(r =>
    ['CONFIRMED','CHECKED_IN','CALLED','REVIEWED','WAIT_PAY'].includes(r.pharmacyStatus) && r.payStatus !== 'PAID'))) void load()
}
onMounted(() => {
  void load()
  timer = window.setInterval(refreshVisible, 15000)
  document.addEventListener('visibilitychange',refreshVisible)
})
onUnmounted(() => {
  window.clearInterval(timer)
  document.removeEventListener('visibilitychange',refreshVisible)
})
</script>

<template>
  <section class="reg-card" aria-label="门诊处方">
    <div class="reg-tools">
      <h2>门诊处方与药房签到</h2>
      <button class="reg-btn outline" :disabled="loading || !!busy" @click="checkError=''; load()">刷新处方</button>
    </div>
    <p class="reg-hint">到达药房后按处方签到。药师审核并生成药费单后，可在这里或缴费中心支付。</p>
    <p v-if="error || checkError" class="reg-error" role="alert">{{ error || checkError }}</p>
    <p v-if="!error && !rows.length" class="reg-hint">{{ loading ? '正在查询处方…' : '本次就诊暂无处方，开方后将自动刷新。' }}</p>
    <div v-for="rx in rows" :key="rx.prescriptionNo" class="reg-item">
      <div>
        <strong>处方 {{ rx.prescriptionNo }}</strong>
        <p v-if="rx.totalAmount != null">{{ rx.payOrderNo ? '药费' : '处方预估金额' }} {{ money(rx.totalAmount) }}</p>
        <span role="status">{{ rx.payStatus ? paymentStatusLabels[rx.payStatus] : signed.has(rx.prescriptionNo) && rx.pharmacyStatus === 'CONFIRMED' ? '已签到' : labels[rx.pharmacyStatus] || '请联系药房核实状态' }}</span>
      </div>
      <button v-if="canSign(rx)" class="reg-btn primary" :disabled="loading || !!busy || !!error" @click="checkIn(rx)">
        {{ busy === rx.prescriptionNo ? '正在签到…' : '药房签到' }}
      </button>
      <RouterLink v-else-if="rx.payOrderNo" class="reg-btn primary" :to="'/pay/' + encodeURIComponent(rx.payOrderNo)">
        {{ rx.payStatus === 'PENDING_PAYMENT' ? '缴纳药费' : '查看药费单' }}
      </RouterLink>
    </div>
  </section>
</template>
