<script setup lang="ts">
import { computed, ref } from 'vue'
import SlotGrid from './SlotGrid.vue'
import { formatTime, money } from '../labels'
import type { OfferView, SlotView } from '../types'

const props = withDefaults(defineProps<{
  offer: OfferView
  selectedSlotId?: string
  canApply?: boolean
  defaultExpanded?: boolean
}>(), { selectedSlotId: '', canApply: true, defaultExpanded: false })

const emit = defineEmits<{
  (e: 'select', offer: OfferView, slot: SlotView): void
  (e: 'waitlist', offer: OfferView, slot: SlotView, type: 'WAIT_FOR_RELEASE' | 'ADD_SLOT'): void
}>()

const expanded = ref(props.defaultExpanded)
const availableSlots = computed(() => props.offer.slots.filter(s => s.available))
const hasSelected = computed(() => !!props.selectedSlotId && props.offer.slots.some(s => s.slotId === props.selectedSlotId))
const nextSlot = computed(() => availableSlots.value[0])
</script>

<template>
  <div class="reg-card">
    <div class="reg-item" :class="{ selected: hasSelected }"
         style="border:0;padding:0">
      <div>
        <h3>
          {{ offer.doctorName }}
          <span v-if="offer.doctorTitle" class="reg-muted">· {{ offer.doctorTitle }}</span>
          <span class="reg-tag">{{ offer.registrationLevelName }}</span>
          <strong>{{ money(offer.registrationFee) }}</strong>
        </h3>
        <p>
          {{ offer.departmentName }} · {{ offer.shiftPeriodName }} · {{ offer.roomName }}
        </p>
        <div class="reg-list-meta">
          <span>{{ offer.workDate }}</span>
          <span v-if="availableSlots.length">可约 {{ availableSlots.length }} 个时段，最近 {{ formatTime(nextSlot?.startTime) }}</span>
          <span v-else>当前无可约时段</span>
        </div>
      </div>
      <div class="reg-tools">
        <button type="button" class="reg-btn" :disabled="!offer.slots.length" @click="expanded = !expanded">
          {{ expanded ? '收起时段' : '展开时段' }}
        </button>
      </div>
    </div>
    <SlotGrid v-if="expanded" :slots="offer.slots" :selected-id="selectedSlotId"
              :can-apply="canApply" @select="slot => emit('select', offer, slot)"
              @waitlist="(slot, type) => emit('waitlist', offer, slot, type)" />
    <p v-if="expanded && !offer.slots.length" class="reg-hint">该班次暂无时段。</p>
  </div>
</template>
