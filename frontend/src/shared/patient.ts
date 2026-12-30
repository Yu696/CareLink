import { defineStore } from 'pinia'
import { ref } from 'vue'
import { request } from '../api'

export interface Patient {
  patientId: string
  patientName: string
  isDefault?: boolean
  status: string
}
export interface TriageSource {
  patientId: string
  departmentId: string
  doctorId?: string
  sourceId: string
  sourceType: 'AI_TRIAGE'
  selectionMode: 'DOCTOR' | 'DEPARTMENT'
  recommendedDoctorId?: string
}

// 仅保存在本次会话的内存中。切换账号或就诊人时丢弃导诊来源。
export const usePatient = defineStore('patient', () => {
  const patients = ref<Patient[]>([])
  const patientId = ref('')
  const source = ref<TriageSource>()
  let generation = 0
  function select(id: string) {
    if (patientId.value !== id) source.value = undefined
    patientId.value = id
  }
  function clear() {
    generation++
    patients.value = []
    source.value = undefined
    select('')
  }
  async function refresh() {
    const version = ++generation
    const rows = await request<Patient[]>('GET','/patients?status=ACTIVE')
    if (generation !== version) return
    patients.value = rows.filter(p => p.status === 'ACTIVE' && p.patientId)
    if (!patients.value.some(p => p.patientId === patientId.value))
      select((patients.value.find(p => p.isDefault) || patients.value[0])?.patientId || '')
  }
  return { patients, patientId, source, select, refresh, clear }
})
