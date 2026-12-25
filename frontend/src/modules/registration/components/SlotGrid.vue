<script setup lang="ts">
import { formatTime } from '../labels'
import type { SlotView } from '../types'

defineProps<{ slots: SlotView[]; selectedId?: string; canApply?: boolean }>()
const emit = defineEmits<{
  (e: 'select', slot: SlotView): void
  (e: 'waitlist', slot: SlotView, type: 'WAIT_FOR_RELEASE' | 'ADD_SLOT'): void
}>()

function isFuture(slot: SlotView) {
  return new Date(slot.startTime).getTime() > Date.now()
}
</script>

<template>
  <div class="reg-slots">
    <div v-for="slot in slots" :key="slot.slotId" class="reg-slot-cell">
      <button type="button" class="reg-slot" :class="{ selected: selectedId === slot.slotId }"
              :disabled="!slot.available" :aria-label="`${formatTime(slot.startTime)}，余号${slot.remainingCount}`"
              @click="emit('select', slot)">
        {{ formatTime(slot.startTime) }} · {{ slot.available ? `余 ${slot.remainingCount}` : '不可约' }}
      </button>
      <div v-if="canApply && !slot.available && isFuture(slot) && slot.remainingCount <= 0" class="reg-slot-extra">
        <button type="button" title="已满时申请候补" @click="emit('waitlist', slot, 'WAIT_FOR_RELEASE')">候补</button>
        <button type="button" title="申请加号" @click="emit('waitlist', slot, 'ADD_SLOT')">加号</button>
      </div>
    </div>
  </div>
</template>
