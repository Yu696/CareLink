<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PatientPicker from '../../../shared/PatientPicker.vue'
import { usePatient, type TriageSource } from '../../../shared/patient'
import OfferCard from '../components/OfferCard.vue'
import { registrationApi } from '../api'
import { registrationKey } from '../requestKey'
import { formatTime, money, shanghaiDate, timeRange } from '../labels'
import type { CreateOrderPayload, DepartmentOption, OfferView, SlotView } from '../types'
import '../registration.css'

const router = useRouter()
const patient = usePatient()

const origin = ref<TriageSource | null>(null)
const departments = ref<DepartmentOption[]>([])
const departmentId = ref('')
const selectedDate = ref(shanghaiDate())
const availableOnly = ref(true)
const doctorKeyword = ref('')

const offers = ref<OfferView[]>([])
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const selected = ref<{ offer: OfferView; slot: SlotView } | null>(null)
const confirmOpen = ref(false)
const orderKeys = new Map<string, string>()

const weekDays = computed(() => Array.from({ length: 7 }, (_, index) => {
  const date = new Date(Date.now() + index * 86400000)
  return {
    value: shanghaiDate(date),
    text: new Intl.DateTimeFormat('zh-CN', {
      timeZone: 'Asia/Shanghai', weekday: 'short', month: 'numeric', day: 'numeric',
    }).format(date),
  }
}))

const visibleOffers = computed(() => {
  const keyword = doctorKeyword.value.trim()
  if (!keyword) return offers.value
  return offers.value.filter(o =>
    o.doctorName.includes(keyword) || o.departmentName.includes(keyword) || o.registrationLevelName.includes(keyword))
})
const selectedKey = computed(() => selected.value?.slot.slotId || '')
const originDepartmentName = computed(() =>
  origin.value ? offers.value.find(o => o.departmentId === origin.value!.departmentId)?.departmentName : '')
const originDoctorName = computed(() => {
  const id = origin.value?.recommendedDoctorId || origin.value?.doctorId
  return id ? offers.value.find(o => o.doctorId === id)?.doctorName : ''
})

async function loadOffers() {
  loading.value = true
  error.value = ''
  try {
    const params: Record<string, string | number | boolean | undefined> = {
      startDate: selectedDate.value,
      availableOnly: availableOnly.value, page: 1, size: 100,
    }
    if (departmentId.value) params.departmentId = departmentId.value
    const source = origin.value
    if (source?.selectionMode === 'DOCTOR' && (source.recommendedDoctorId || source.doctorId)) {
      params.doctorId = source.recommendedDoctorId || source.doctorId
    }
    const result = await registrationApi.listOffers(params)
    offers.value = result.items
    reconcileSelection()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

function reconcileSelection() {
  if (!selected.value) return
  const offer = offers.value.find(o => o.scheduleId === selected.value?.offer.scheduleId)
  const slot = offer?.slots.find(s => s.slotId === selected.value?.slot.slotId)
  if (!offer || !slot || !slot.available) selected.value = null
  else selected.value = { offer, slot }
}

function onPatientChange(id: string) {
  selected.value = null
  if (origin.value && origin.value.patientId !== id) origin.value = null
  void loadOffers()
}

function onDepartmentChange() {
  selected.value = null
  if (origin.value && origin.value.departmentId !== departmentId.value) origin.value = null
  void loadOffers()
}

function selectDate(value: string) {
  selectedDate.value = value
  selected.value = null
  void loadOffers()
}

function clearOrigin() {
  origin.value = null
  selected.value = null
  void loadOffers()
}

function selectSlot(offer: OfferView, slot: SlotView) {
  if (!slot.available) return
  selected.value = { offer, slot }
}

function useAiSource(offer: OfferView) {
  const source = origin.value
  if (!source || source.patientId !== patient.patientId || source.departmentId !== offer.departmentId) return false
  if (source.selectionMode === 'DOCTOR') {
    const recommended = source.recommendedDoctorId || source.doctorId
    return !!recommended && recommended === offer.doctorId
  }
  return source.selectionMode === 'DEPARTMENT'
}

function buildPayload(): CreateOrderPayload {
  const current = selected.value!
  const payload: CreateOrderPayload = {
    patientId: patient.patientId, scheduleId: current.offer.scheduleId, slotId: current.slot.slotId,
  }
  if (useAiSource(current.offer) && origin.value) {
    payload.sourceType = 'AI_TRIAGE'
    payload.sourceId = origin.value.sourceId
    payload.selectionMode = origin.value.selectionMode
    if (origin.value.selectionMode === 'DOCTOR') {
      payload.recommendedDoctorId = origin.value.recommendedDoctorId || origin.value.doctorId
    }
  }
  return payload
}

async function submitOrder() {
  if (busy.value || !selected.value) return
  if (!patient.patientId) {
    confirmOpen.value = false
    error.value = '请先选择或建立就诊人'
    return
  }
  busy.value = true
  error.value = ''
  try {
    const payload = buildPayload()
    const fingerprint = JSON.stringify(payload)
    const key = orderKeys.get(fingerprint) ?? registrationKey()
    orderKeys.set(fingerprint, key)
    const created = await registrationApi.createOrder(payload, key)
    orderKeys.delete(fingerprint)
    origin.value = null
    patient.source = undefined
    confirmOpen.value = false
    selected.value = null
    ElMessage.success('预约已提交，正在前往收银台')
    await router.push({ path: '/pay/' + created.payOrderNo, query: { registrationId: created.registrationId } })
  } catch (e) {
    confirmOpen.value = false
    await loadOffers()
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}

async function applyWaitlist(offer: OfferView, slot: SlotView, type: 'WAIT_FOR_RELEASE' | 'ADD_SLOT') {
  if (!patient.patientId) {
    error.value = '请先选择或建立就诊人'
    return
  }
  const name = type === 'ADD_SLOT' ? '加号' : '候补'
  if (!confirm(`确定为 ${offer.workDate} ${formatTime(slot.startTime)} ${offer.doctorName} 提交${name}申请？`)) return
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await registrationApi.applyWaitlist({
      patientId: patient.patientId, scheduleId: offer.scheduleId, targetSlotId: slot.slotId, type,
    })
    ElMessage.success(`${name}申请已提交，可在“我的候补”查看进度`)
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}

onMounted(async () => {
  const incoming = patient.source ? { ...patient.source } : null
  try {
    await patient.refresh()
    if (incoming) {
      if (patient.patients.some(p => p.patientId === incoming.patientId)) patient.select(incoming.patientId)
      origin.value = incoming
      departmentId.value = incoming.departmentId
    }
  } catch (e) {
    error.value = (e as Error).message
  }
  patient.source = undefined
  try {
    departments.value = await registrationApi.listDepartments()
  } catch (e) {
    error.value = (e as Error).message
  }
  await loadOffers()
})
</script>

<template>
  <div class="reg-page">
    <div class="reg-page-head">
      <h2>预约挂号</h2>
      <div class="reg-tools">
        <RouterLink class="reg-btn outline" to="/orders">我的挂号</RouterLink>
        <RouterLink class="reg-btn outline" to="/waitlist">我的候补</RouterLink>
        <RouterLink class="reg-btn outline" to="/patients">就诊人</RouterLink>
      </div>
    </div>

    <div v-if="origin" class="reg-banner">
      <span>
        来源：AI 导诊推荐 · {{ originDepartmentName || ('科室 ' + origin.departmentId) }}
        <template v-if="origin.selectionMode === 'DOCTOR'">
          · {{ originDoctorName || ('医生 ' + (origin.recommendedDoctorId || origin.doctorId)) }}（指定医生）
        </template>
        <template v-else>（科室自选医生）</template>
      </span>
      <button type="button" class="reg-btn outline" @click="clearOrigin">清除来源，按普通挂号</button>
    </div>

    <section class="cl-card reg-card">
      <div class="reg-filter">
        <label class="reg-field">就诊人
          <div class="reg-tools">
            <PatientPicker :disabled="busy" @change="onPatientChange" />
            <RouterLink class="reg-link" to="/patients">管理</RouterLink>
          </div>
        </label>
        <label class="reg-field">科室
          <select v-model="departmentId" class="reg-select" aria-label="科室" @change="onDepartmentChange">
            <option value="">全部科室</option>
            <option v-for="d in departments" :key="d.departmentId" :value="d.departmentId">{{ d.departmentName }}</option>
          </select>
        </label>
        <label class="reg-field grow">搜索医生 / 科室
          <input v-model.trim="doctorKeyword" class="reg-input" placeholder="输入医生或科室关键字">
        </label>
        <div class="reg-filter-actions">
          <label class="reg-check">
            <input v-model="availableOnly" type="checkbox" @change="selectDate(selectedDate)"> 仅看有号
          </label>
          <button class="reg-btn" :disabled="loading || busy" @click="loadOffers">刷新余号</button>
        </div>
      </div>
      <div class="reg-date-row" aria-label="选择日期">
        <span class="reg-date-label">就诊日期</span>
        <div class="reg-dates">
          <button v-for="day in weekDays" :key="day.value" type="button" class="reg-date"
                  :class="{ active: day.value === selectedDate }" @click="selectDate(day.value)">
            {{ day.text }}
          </button>
        </div>
      </div>
      <p v-if="!patient.patients.length" class="reg-hint reg-filter-hint">
        暂无有效就诊人，请先<RouterLink class="reg-link" to="/patients">建立或绑定就诊档案</RouterLink>
      </p>
    </section>

    <p v-if="error" class="reg-error" role="alert">{{ error }}</p>
    <p v-if="loading" class="reg-hint">正在查询可约号源…</p>
    <div v-else-if="!visibleOffers.length" class="reg-empty">
      当前筛选条件下没有可约班次。可调整日期/科室，或取消“仅看有号”查看停约时段；满号时段展开后可申请候补/加号。
    </div>
    <div v-else class="reg-cards">
      <OfferCard v-for="offer in visibleOffers" :key="offer.scheduleId" :offer="offer"
                 :selected-slot-id="selectedKey" :can-apply="!busy"
                 @select="selectSlot" @waitlist="applyWaitlist" />
    </div>

    <div v-if="selected" class="reg-summary">
      <div>
        已选：{{ selected.offer.departmentName }} · {{ selected.offer.doctorName }} ·
        {{ selected.offer.workDate }} {{ timeRange(selected.slot.startTime, selected.slot.endTime) }} ·
        {{ selected.offer.registrationLevelName }} <strong>{{ money(selected.offer.registrationFee) }}</strong>
      </div>
      <div class="reg-tools">
        <button type="button" class="reg-btn outline" @click="selected = null">取消选择</button>
        <button type="button" class="reg-btn primary" :disabled="busy || !patient.patientId" @click="confirmOpen = true">
          确认预约
        </button>
      </div>
    </div>

    <div v-if="confirmOpen && selected" class="reg-modal-mask" @click.self="confirmOpen = false">
      <div class="reg-modal" role="dialog" aria-modal="true">
        <h2>确认预约</h2>
        <dl class="reg-dl">
          <dt>就诊人</dt><dd>{{ patient.patients.find(p => p.patientId === patient.patientId)?.patientName || patient.patientId }}</dd>
          <dt>科室 / 医生</dt><dd>{{ selected.offer.departmentName }} · {{ selected.offer.doctorName }}
            {{ selected.offer.doctorTitle || '' }}</dd>
          <dt>日期时段</dt><dd>{{ selected.offer.workDate }}
            {{ timeRange(selected.slot.startTime, selected.slot.endTime) }}（{{ selected.offer.shiftPeriodName }}）</dd>
          <dt>号别 / 费用</dt><dd>{{ selected.offer.registrationLevelName }} ·
            <strong>{{ money(selected.offer.registrationFee) }}</strong></dd>
          <dt>诊室</dt><dd>{{ selected.offer.roomName }}</dd>
          <template v-if="origin && useAiSource(selected.offer)">
            <dt>预约来源</dt><dd>AI 导诊推荐（下单时校验推荐有效性）</dd>
          </template>
        </dl>
        <p class="reg-hint">提交后将占用号源并生成待支付挂号单，请前往收银台完成模拟支付；未支付可在开诊前退号释放。</p>
        <div class="reg-modal-actions">
          <button type="button" class="reg-btn outline" :disabled="busy" @click="confirmOpen = false">返回修改</button>
          <button type="button" class="reg-btn primary" :disabled="busy" @click="submitOrder">
            {{ busy ? '正在提交…' : '确认预约' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
