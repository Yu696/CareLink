<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { registrationApi } from '../api'
import { registrationKey } from '../requestKey'
import { formatTime, money, shanghaiDate } from '../labels'
import type { OfferView, OrderView, RescheduleView } from '../types'

const props = defineProps<{ open: boolean; order: OrderView | null }>()
const emit = defineEmits<{
  (e: 'close'): void
  (e: 'rescheduled', value: RescheduleView): void
}>()

const offers = ref<OfferView[]>([])
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const targetScheduleId = ref('')
const targetSlotId = ref('')
const reason = ref('')
const key = ref('')

const selectedOffer = computed(() => offers.value.find(o => o.scheduleId === targetScheduleId.value))
const slots = computed(() => (selectedOffer.value?.slots || []).filter(s =>
  s.slotId !== props.order?.slotId && new Date(s.startTime).getTime() > Date.now()))

async function load() {
  if (!props.open || !props.order) return
  loading.value = true
  error.value = ''
  targetScheduleId.value = ''
  targetSlotId.value = ''
  reason.value = ''
  key.value = ''
  try {
    const result = await registrationApi.listOffers({
      startDate: shanghaiDate(), availableOnly: 'true', page: 1, size: 100,
    })
    offers.value = result.items.filter(o => o.slots.some(s =>
      s.slotId !== props.order?.slotId && new Date(s.startTime).getTime() > Date.now()))
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}
watch(() => props.open, open => { if (open) void load() })

async function submit() {
  if (busy.value || !props.order) return
  error.value = ''
  if (!targetScheduleId.value || !targetSlotId.value) {
    error.value = '请选择新的班次和时段'
    return
  }
  busy.value = true
  try {
    key.value ||= registrationKey()
    const result = await registrationApi.rescheduleOrder(props.order.registrationId, {
      targetScheduleId: targetScheduleId.value,
      targetSlotId: targetSlotId.value,
      reason: reason.value.trim() || undefined,
    }, key.value)
    ElMessage.success('改约成功，旧预约已取消')
    emit('rescheduled', result)
    emit('close')
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div v-if="open && order" class="reg-modal-mask" @click.self="emit('close')">
    <form class="reg-modal" role="dialog" aria-modal="true" @submit.prevent="submit">
      <h2>改约挂号</h2>
      <p class="reg-hint">
        原预约：{{ order.visitDate }} {{ formatTime(order.startTime) }} · {{ order.departmentName }}
        {{ order.doctorName }}。新单需重新支付，旧单按支付状态关闭或全额退款。
      </p>
      <p v-if="error" class="reg-error" role="alert">{{ error }}</p>
      <p v-if="loading" class="reg-hint">正在查询可约班次…</p>
      <template v-else>
        <label class="reg-field">新班次
          <select v-model="targetScheduleId" class="reg-select" @change="targetSlotId = ''">
            <option value="">请选择班次</option>
            <option v-for="o in offers" :key="o.scheduleId" :value="o.scheduleId">
              {{ o.workDate }} {{ o.shiftPeriodName }} · {{ o.departmentName }} {{ o.doctorName }} ·
              {{ o.registrationLevelName }} {{ money(o.registrationFee) }}
            </option>
          </select>
        </label>
        <label class="reg-field" style="margin-top:12px">新时段
          <select v-model="targetSlotId" class="reg-select" :disabled="!targetScheduleId">
            <option value="">请选择时段</option>
            <option v-for="s in slots" :key="s.slotId" :value="s.slotId">
              {{ formatTime(s.startTime) }}–{{ formatTime(s.endTime) }}（余 {{ s.remainingCount }}）
            </option>
          </select>
        </label>
        <label class="reg-field" style="margin-top:12px">改约原因（选填）
          <input v-model="reason" class="reg-input" maxlength="255">
        </label>
      </template>
      <div class="reg-modal-actions">
        <button type="button" class="reg-btn outline" :disabled="busy" @click="emit('close')">取消</button>
        <button class="reg-btn primary" :disabled="busy || loading || !targetSlotId">
          {{ busy ? '正在改约…' : '确认改约' }}
        </button>
      </div>
    </form>
  </div>
</template>
