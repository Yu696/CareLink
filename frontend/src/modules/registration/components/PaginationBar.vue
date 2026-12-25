<script setup lang="ts">
import { computed } from 'vue'

const props = withDefaults(defineProps<{ page: number; size: number; total: number; busy?: boolean }>(), { busy: false })
const emit = defineEmits<{ (e: 'change', page: number): void }>()
const pages = computed(() => Math.max(1, Math.ceil(props.total / Math.max(1, props.size))))
</script>

<template>
  <div class="reg-pager">
    <span>共 {{ total }} 条 · 第 {{ page }} / {{ pages }} 页</span>
    <div class="reg-tools">
      <button class="reg-btn" :disabled="busy || page <= 1" @click="emit('change', page - 1)">上一页</button>
      <button class="reg-btn" :disabled="busy || page >= pages" @click="emit('change', page + 1)">下一页</button>
    </div>
  </div>
</template>
