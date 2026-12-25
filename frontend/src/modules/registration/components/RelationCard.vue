<script setup lang="ts">
import { label, relationStatusLabels, relationTypeLabels } from '../labels'
import type { RelationView } from '../types'

defineProps<{ relation: RelationView; busy?: boolean }>()
const emit = defineEmits<{
  (e: 'edit', relation: RelationView): void
  (e: 'default', relation: RelationView): void
  (e: 'revoke', relation: RelationView): void
}>()
</script>

<template>
  <div class="reg-item" :class="{ selected: relation.isDefault }">
    <div>
      <h3>
        {{ relation.patientName || '—' }}
        <span class="reg-tag" :class="relation.status === 'ACTIVE' ? 'ok' : relation.status === 'PENDING' ? 'warn' : ''">
          {{ label(relationStatusLabels, relation.status) }}
        </span>
        <span v-if="relation.isDefault" class="reg-tag info">默认就诊人</span>
      </h3>
      <p>
        关系：{{ label(relationTypeLabels, relation.relationType) }}
        <template v-if="relation.patientNo"> · 就诊号 {{ relation.patientNo }}</template>
        <template v-if="relation.createTime"> · 申请时间 {{ new Date(relation.createTime).toLocaleString('zh-CN') }}</template>
      </p>
    </div>
    <div class="reg-tools">
      <button v-if="relation.status === 'ACTIVE' && relation.patientId"
              class="reg-btn" :disabled="busy" @click="emit('edit', relation)">编辑</button>
      <button v-if="relation.status === 'ACTIVE' && !relation.isDefault && relation.patientId"
              class="reg-btn" :disabled="busy" @click="emit('default', relation)">设为默认</button>
      <button v-if="relation.patientId || relation.status === 'ACTIVE'" class="reg-btn danger" :disabled="busy" @click="emit('revoke', relation)">
        {{ relation.status === 'PENDING' ? '撤回申请' : '解除关系' }}
      </button>
    </div>
  </div>
</template>
