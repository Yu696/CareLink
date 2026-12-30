<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import { downloadFile } from '../api'
const props = defineProps<{ avatar?: string | null, file?: File, name: string }>()
const src = ref('')
let version = 0
function release() {
  version++
  if (src.value) URL.revokeObjectURL(src.value)
  src.value = ''
}
onUnmounted(release)
watch(() => [props.avatar, props.file], async () => {
  release()
  const id = props.avatar?.match(/^\/api\/v1\/files\/(\d+)\/download$/)?.[1]
  if (!props.file && !id) return
  const current = version
  try {
    const blob = props.file ?? await downloadFile(id!)
    if (current === version && ['image/png','image/jpeg'].includes(blob.type)) src.value = URL.createObjectURL(blob)
  } catch { /* 文件不可用时显示姓名首字 */ }
}, { immediate: true })
</script>
<template>
  <span class="cl-avatar"><img v-if="src" :src="src" alt="" @error="release"><template v-else>{{ name.slice(0,1).toUpperCase() }}</template></span>
</template>
