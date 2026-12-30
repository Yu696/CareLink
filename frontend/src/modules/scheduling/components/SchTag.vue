<script setup lang="ts">
import type { Tone } from '../helpers'

withDefaults(defineProps<{ label: string; tone?: Tone }>(), { tone: 'gray' })
</script>

<template>
  <span class="sch-tag" :class="'sch-tag-' + tone">{{ label }}</span>
</template>
