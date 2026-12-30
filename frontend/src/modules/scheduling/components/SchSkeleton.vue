<script setup lang="ts">
withDefaults(defineProps<{ rows?: number }>(), { rows: 3 })
</script>

<template>
  <div class="sch-skeleton" role="status" aria-label="正在加载">
    <i v-for="n in rows" :key="n" :style="{ width: n === rows && rows > 1 ? '62%' : '100%' }"></i>
    <span class="sch-sr-only">正在加载</span>
  </div>
</template>

<style scoped>
.sch-sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
}
</style>
