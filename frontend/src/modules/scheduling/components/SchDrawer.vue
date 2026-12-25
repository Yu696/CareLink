<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import '../scheduling.css'

const props = withDefaults(
  defineProps<{
    open: boolean
    title: string
    subtitle?: string
    width?: string
    /** 提交中禁止通过遮罩、Esc 或 × 关闭，避免重复提交或丢输入 */
    busy?: boolean
  }>(),
  { width: '460px', busy: false },
)
const emit = defineEmits<{ (e: 'close'): void }>()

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
    <Transition name="sch-drawer">
      <div v-if="open" class="sch-drawer-mask" @mousedown.self="requestClose">
        <section
          ref="panel"
          class="sch-drawer-panel"
          role="dialog"
          aria-modal="true"
          :aria-label="title"
          tabindex="-1"
          :style="{ width: width || '460px' }"
        >
          <div class="sch-drawer-head">
            <div class="sch-drawer-titles">
              <h2>{{ title }}</h2>
              <p v-if="subtitle">{{ subtitle }}</p>
            </div>
            <button
              type="button"
              class="sch-icon-btn"
              aria-label="关闭抽屉"
              :disabled="busy"
              @click="requestClose"
            >
              ×
            </button>
          </div>
          <div class="sch-drawer-body">
            <slot />
          </div>
          <div v-if="$slots.footer" class="sch-drawer-foot">
            <slot name="footer" />
          </div>
        </section>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.sch-drawer-mask {
  position: fixed;
  inset: 0;
  z-index: 2000;
  background: rgba(8, 39, 47, 0.38);
  display: flex;
  justify-content: flex-end;
}
.sch-drawer-panel {
  background: #fff;
  height: 100%;
  max-width: 100vw;
  display: flex;
  flex-direction: column;
  box-shadow: -18px 0 50px rgba(9, 47, 52, 0.22);
  outline: none;
}
.sch-drawer-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 20px 24px 16px;
  border-bottom: 1px solid var(--sch-line);
}
.sch-drawer-titles { min-width: 0; display: grid; gap: 4px; }
.sch-drawer-titles h2 { margin: 0; }
.sch-drawer-titles p { color: var(--sch-muted); font-size: 13px; margin: 0; }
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
.sch-drawer-body {
  padding: 20px 24px;
  overflow-y: auto;
  flex: 1;
  display: grid;
  gap: 16px;
  align-content: start;
  min-height: 0;
}
.sch-drawer-foot {
  padding: 14px 24px;
  border-top: 1px solid var(--sch-line);
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  flex-wrap: wrap;
  background: #fbfdfd;
}
.sch-drawer-enter-active,
.sch-drawer-leave-active { transition: opacity 0.18s ease; }
.sch-drawer-enter-active .sch-drawer-panel,
.sch-drawer-leave-active .sch-drawer-panel { transition: transform 0.2s ease; }
.sch-drawer-enter-from,
.sch-drawer-leave-to { opacity: 0; }
.sch-drawer-enter-from .sch-drawer-panel,
.sch-drawer-leave-to .sch-drawer-panel { transform: translateX(28px); }
@media (max-width: 560px) {
  .sch-drawer-panel { width: 100% !important; }
  .sch-drawer-head,
  .sch-drawer-body,
  .sch-drawer-foot { padding-inline: 16px; }
}
@media (prefers-reduced-motion: reduce) {
  .sch-drawer-enter-active,
  .sch-drawer-leave-active,
  .sch-drawer-enter-active .sch-drawer-panel,
  .sch-drawer-leave-active .sch-drawer-panel { transition: none; }
}
</style>
