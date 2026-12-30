<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import '../scheduling.css'

const props = withDefaults(
  defineProps<{
    open: boolean
    title: string
    tone?: 'default' | 'danger'
    confirmText?: string
    cancelText?: string
    busy?: boolean
    error?: string
  }>(),
  { tone: 'default', confirmText: '确认', cancelText: '取消', busy: false, error: '' },
)
const emit = defineEmits<{ (e: 'confirm'): void; (e: 'close'): void }>()

const panel = ref<HTMLElement | null>(null)
let lastActive: HTMLElement | null = null

function requestClose() {
  if (props.busy) return
  emit('close')
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && props.open) {
    event.stopPropagation()
    requestClose()
  }
}

watch(
  () => props.open,
  async (open) => {
    if (open) {
      lastActive = document.activeElement instanceof HTMLElement ? document.activeElement : null
      document.addEventListener('keydown', onKeydown)
      await nextTick()
      panel.value?.focus()
    } else {
      document.removeEventListener('keydown', onKeydown)
      lastActive?.focus?.()
      lastActive = null
    }
  },
)

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown)
})
</script>

<template>
  <Teleport to="body">
    <Transition name="sch-modal">
      <div v-if="open" class="sch-modal-mask" @mousedown.self="requestClose">
        <section
          ref="panel"
          class="sch-modal-panel"
          role="alertdialog"
          aria-modal="true"
          :aria-label="title"
          tabindex="-1"
        >
          <div class="sch-modal-head">
            <h2>{{ title }}</h2>
            <button
              type="button"
              class="sch-icon-btn"
              aria-label="关闭弹窗"
              :disabled="busy"
              @click="requestClose"
            >
              ×
            </button>
          </div>
          <div class="sch-modal-body">
            <slot />
            <p v-if="error" class="sch-alert sch-alert-error" role="alert">{{ error }}</p>
          </div>
          <div class="sch-modal-foot">
            <button type="button" class="sch-btn" :disabled="busy" @click="requestClose">
              {{ cancelText }}
            </button>
            <button
              type="button"
              :class="tone === 'danger' ? 'sch-btn-danger-solid' : 'sch-btn-primary'"
              :disabled="busy"
              @click="emit('confirm')"
            >
              <span v-if="busy" class="sch-spinner" aria-hidden="true"></span>
              {{ busy ? '处理中…' : confirmText }}
            </button>
          </div>
        </section>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.sch-modal-mask {
  position: fixed;
  inset: 0;
  z-index: 2100;
  background: rgba(8, 39, 47, 0.42);
  display: grid;
  place-items: center;
  padding: 16px;
}
.sch-modal-panel {
  background: #fff;
  width: min(480px, 100%);
  max-height: 90dvh;
  border-radius: 14px;
  box-shadow: 0 24px 75px rgba(9, 47, 52, 0.25);
  display: flex;
  flex-direction: column;
  outline: none;
}
.sch-modal-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 20px 24px 8px;
}
.sch-modal-head h2 { margin: 0; }
.sch-icon-btn {
  border: 0;
  background: transparent;
  font-size: 24px;
  line-height: 1;
  color: var(--sch-muted);
  cursor: pointer;
  width: 34px;
  height: 34px;
  border-radius: 8px;
  display: grid;
  place-items: center;
  flex: none;
}
.sch-icon-btn:hover:not(:disabled) { background: #eff5f4; color: var(--sch-ink); }
.sch-icon-btn:disabled { opacity: .45; cursor: not-allowed; }
.sch-modal-body {
  padding: 8px 24px 16px;
  overflow-y: auto;
  display: grid;
  gap: 12px;
  font-size: 14px;
  line-height: 1.65;
  min-height: 0;
}
.sch-modal-body p { margin: 0; }
.sch-modal-foot {
  padding: 14px 24px 20px;
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  flex-wrap: wrap;
}
.sch-modal-enter-active,
.sch-modal-leave-active { transition: opacity 0.16s ease; }
.sch-modal-enter-active .sch-modal-panel,
.sch-modal-leave-active .sch-modal-panel { transition: transform 0.16s ease; }
.sch-modal-enter-from,
.sch-modal-leave-to { opacity: 0; }
.sch-modal-enter-from .sch-modal-panel,
.sch-modal-leave-to .sch-modal-panel { transform: scale(0.97); }
@media (max-width: 560px) {
  .sch-modal-head,
  .sch-modal-body,
  .sch-modal-foot { padding-inline: 18px; }
}
@media (prefers-reduced-motion: reduce) {
  .sch-modal-enter-active,
  .sch-modal-leave-active,
  .sch-modal-enter-active .sch-modal-panel,
  .sch-modal-leave-active .sch-modal-panel { transition: none; }
}
</style>
