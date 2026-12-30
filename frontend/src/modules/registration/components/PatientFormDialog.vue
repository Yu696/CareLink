<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { registrationApi } from '../api'
import { genderLabels, insuranceLabels, relationTypeLabels, shanghaiDate } from '../labels'
import type { PatientCreatePayload, PatientEditPayload, PatientView } from '../types'

const props = defineProps<{
  open: boolean
  mode: 'create' | 'edit'
  patient?: PatientView | null
  admin?: boolean
}>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'saved', patientId?: string): void }>()

const form = reactive({
  patientName: '', gender: 'FEMALE', birthDate: '', idCard: '', phone: '',
  address: '', emergencyContact: '', emergencyPhone: '', insuranceType: '',
  relationType: 'SELF', userId: '',
})
const busy = ref(false)
const error = ref('')

function reset() {
  error.value = ''
  busy.value = false
  if (props.mode === 'edit' && props.patient) {
    const p = props.patient
    Object.assign(form, {
      patientName: p.patientName || '', gender: p.gender || 'UNKNOWN', birthDate: p.birthDate || '',
      idCard: '', phone: p.phone || '', address: p.address || '',
      emergencyContact: p.emergencyContact || '', emergencyPhone: p.emergencyPhone || '',
      insuranceType: p.insuranceType || '', relationType: 'SELF', userId: '',
    })
  } else {
    Object.assign(form, {
      patientName: '', gender: 'FEMALE', birthDate: '', idCard: '', phone: '',
      address: '', emergencyContact: '', emergencyPhone: '', insuranceType: '',
      relationType: 'SELF', userId: '',
    })
  }
}
watch(() => [props.open, props.mode, props.patient], () => { if (props.open) reset() }, { immediate: true })

function optional(value: string): string | undefined {
  const text = value.trim()
  return text ? text : undefined
}

async function submit() {
  if (busy.value) return
  error.value = ''
  if (!form.patientName.trim()) { error.value = '请填写姓名'; return }
  busy.value = true
  try {
    if (props.mode === 'create') {
      const payload: PatientCreatePayload = {
        patientName: form.patientName.trim(), gender: form.gender,
        birthDate: optional(form.birthDate), idCard: optional(form.idCard),
        phone: optional(form.phone), address: optional(form.address),
        emergencyContact: optional(form.emergencyContact), emergencyPhone: optional(form.emergencyPhone),
        insuranceType: optional(form.insuranceType), relationType: form.relationType,
        userId: optional(form.userId),
      }
      const created = await registrationApi.createPatient(payload)
      ElMessage.success('建档成功')
      emit('saved', created.patientId)
      emit('close')
      return
    } else if (props.patient) {
      const payload: PatientEditPayload = {}
      const textFields: (keyof PatientEditPayload)[] = [
        'phone', 'address', 'emergencyContact', 'emergencyPhone', 'insuranceType',
      ]
      for (const key of textFields) {
        const value = form[key].trim()
        if (value) (payload as Record<string, unknown>)[key] = value
      }
      if (props.admin) {
        if (form.patientName.trim()) payload.patientName = form.patientName.trim()
        if (form.birthDate) payload.birthDate = form.birthDate
        if (form.gender) payload.gender = form.gender
      }
      if (!Object.keys(payload).length) throw new Error('请至少填写一项要修改的内容')
      await registrationApi.updatePatient(props.patient.patientId, payload)
      ElMessage.success('资料已更新')
    }
    emit('saved')
    emit('close')
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div v-if="open" class="reg-modal-mask" @click.self="emit('close')">
    <form class="reg-modal" role="dialog" aria-modal="true" @submit.prevent="submit">
      <h2>{{ mode === 'create' ? '新增就诊档案' : '编辑就诊人资料' }}</h2>
      <p v-if="error" class="reg-error" role="alert">{{ error }}</p>
      <div class="reg-form-grid">
        <label v-if="mode === 'create' || admin" class="reg-field">姓名
          <input v-model="form.patientName" class="reg-input" required maxlength="50" placeholder="患者真实姓名">
        </label>
        <label v-if="mode === 'create' || admin" class="reg-field">性别
          <select v-model="form.gender" class="reg-select">
            <option v-for="(text, key) in genderLabels" :key="key" :value="key">{{ text }}</option>
          </select>
        </label>
        <label v-if="mode === 'create' || admin" class="reg-field">出生日期
          <input v-model="form.birthDate" class="reg-input" type="date" :max="shanghaiDate()">
        </label>
        <label v-if="mode === 'create'" class="reg-field">证件号
          <input v-model="form.idCard" class="reg-input" maxlength="512" placeholder="选填，不对外返回">
        </label>
        <label v-if="mode === 'create'" class="reg-field">与本人关系
          <select v-model="form.relationType" class="reg-select">
            <option v-for="(text, key) in relationTypeLabels" :key="key" :value="key">{{ text }}</option>
          </select>
        </label>
        <label v-if="mode === 'create' && admin" class="reg-field">目标账号 ID（管理员代建）
          <input v-model="form.userId" class="reg-input" inputmode="numeric" placeholder="选填">
        </label>
        <label class="reg-field">联系电话
          <input v-model="form.phone" class="reg-input" type="tel" maxlength="20" placeholder="选填">
        </label>
        <label class="reg-field">医保类型
          <select v-model="form.insuranceType" class="reg-select">
            <option value="">未知/不填</option>
            <option v-for="(text, key) in insuranceLabels" :key="key" :value="key">{{ text }}</option>
          </select>
        </label>
        <label class="reg-field">联系地址
          <input v-model="form.address" class="reg-input" maxlength="255" placeholder="选填">
        </label>
        <label class="reg-field">紧急联系人
          <input v-model="form.emergencyContact" class="reg-input" maxlength="50" placeholder="选填">
        </label>
        <label class="reg-field">紧急联系电话
          <input v-model="form.emergencyPhone" class="reg-input" type="tel" maxlength="20" placeholder="选填">
        </label>
      </div>
      <p class="reg-hint">新建本人档案可直接生效；新建代办档案将进入待核验。编辑时未填写的字段保持原值。</p>
      <div class="reg-modal-actions">
        <button type="button" class="reg-btn outline" :disabled="busy" @click="emit('close')">取消</button>
        <button class="reg-btn primary" :disabled="busy">{{ busy ? '正在保存…' : '保存' }}</button>
      </div>
    </form>
  </div>
</template>
