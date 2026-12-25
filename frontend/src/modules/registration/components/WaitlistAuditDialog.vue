<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { registrationApi } from '../api'
import { formatTime, label, relationTypeLabels, waitlistTypeLabels } from '../labels'
import type { OfferView, WaitAuditView, WaitView } from '../types'

const props = defineProps<{ open: boolean; wait: WaitView | null }>()
const emit = defineEmits<{
  (e: 'close'): void
  (e: 'done', value: WaitAuditView): void
}>()

const offer = ref<OfferView | null>(null)
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const approved = ref(true)
const assignedSlotId = ref('')
const reason = ref('')

const slots = computed(() => (offer.value?.slots || []).filter(s =>
  new Date(s.startTime).getTime() > Date.now()))

async function load() {
  if (!props.open || !props.wait) return
  loading.value = true
  error.value = ''
  approved.value = true
  assignedSlotId.value = ''
  reason.value = ''
  offer.value = null
  try {
    offer.value = await registrationApi.getOffer(props.wait.scheduleId)
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}
watch(() => props.open, open => { if (open) void load() })

async function submit() {
  if (busy.value || !props.wait) return
  error.value = ''
  if (approved.value && !assignedSlotId.value) {
    error.value = '同意加号必须分配时段'
    return
  }
  if (!approved.value && !reason.value.trim()) {
    error.value = '拒绝加号必须填写原因'
    return
  }
  busy.value = true
  try {
    const result = await registrationApi.auditWaitlist(props.wait.waitlistId, {
      approved: approved.value,
      assignedSlotId: approved.value ? assignedSlotId.value : undefined,
      reason: approved.value ? undefined : reason.value.trim(),
    })
    ElMessage.success(approved.value ? '已同意加号并生成待支付挂号单' : '已拒绝加号申请')
    emit('done', result)
    emit('close')
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div v-if="open && wait" class="reg-modal-mask" @click.self="emit('close')">
    <form class="reg-modal" role="dialog" aria-modal="true" @submit.prevent="submit">
      <h2>加号申请审核</h2>
      <p class="reg-hint">
        申请号 {{ wait.waitNo }} · {{ label(waitlistTypeLabels, wait.type) }} · 就诊人
        {{ wait.patientId }} · 班次 {{ wait.scheduleId }}
      </p>
      <p v-if="error" class="reg-error" role="alert">{{ error }}</p>
      <p v-if="loading" class="reg-hint">正在读取班次可选时段…</p>
      <div class="reg-tools" style="margin:12px 0">
        <label class="reg-check"><input v-model="approved" type="radio" :value="true"> 同意加号</label>
        <label class="reg-check"><input v-model="approved" type="radio" :value="false"> 拒绝申请</label>
      </div>
      <template v-if="approved">
        <label class="reg-field">分配时段
          <select v-model="assignedSlotId" class="reg-select" :disabled="!slots.length">
            <option value="">{{ slots.length ? '请选择时段' : '暂无可分配时段' }}</option>
            <option v-for="s in slots" :key="s.slotId" :value="s.slotId">
              {{ formatTime(s.startTime) }}–{{ formatTime(s.endTime) }}（余 {{ s.remainingCount }}）
            </option>
          </select>
        </label>
        <p class="reg-hint">同意后将增加该时段容量 1 并以申请人账号生成待支付挂号单。</p>
      </template>
      <label v-else class="reg-field">拒绝原因
        <textarea v-model="reason" class="reg-textarea" maxlength="255" placeholder="必填，例如：该时段号源已满"></textarea>
      </label>
      <div class="reg-modal-actions">
        <button type="button" class="reg-btn outline" :disabled="busy" @click="emit('close')">取消</button>
        <button class="reg-btn primary" :disabled="busy || loading">{{ busy ? '正在提交…' : '提交审核' }}</button>
      </div>
    </form>
  </div>
</template>
