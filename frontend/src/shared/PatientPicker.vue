<script setup lang="ts">
import { usePatient } from './patient'
defineProps<{ disabled?: boolean }>()
const emit = defineEmits<{ change: [id: string] }>()
const patient = usePatient()
function change(event: Event) {
  patient.select((event.target as HTMLSelectElement).value)
  emit('change', patient.patientId)
}
</script>
<template>
  <select class="cl-picker" :disabled="disabled" aria-label="就诊人" :value="patient.patientId" @change="change">
    <option v-for="p in patient.patients" :key="p.patientId" :value="p.patientId">{{ p.patientName }}{{ p.isDefault ? ' · 默认' : '' }}</option>
  </select>
</template>
