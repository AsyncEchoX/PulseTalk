<template>
  <svg viewBox="0 0 40 40" width="34" height="34" aria-hidden="true">
    <circle cx="20" cy="20" r="20" :fill="palette.sky" />
    <g :fill="palette.hair">
      <path v-if="id === 'demo1'" d="M8 32V19C8 2 32 2 32 19v13Z"/>
      <path v-else-if="id === 'demo2'" d="M9 23Q3 14 11 11L9 8l6 1Q25 2 30 12q5 1 1 11Z"/>
      <path v-else d="M11 13C3 6 17 2 18 9Q29 7 31 19Q36 24 29 30H10Q4 27 9 19Z"/>
    </g>
    <path :fill="palette.coat" d="M7 35Q20 20 33 35A20 20 0 0 1 7 35"/>
    <rect x="17" y="25" width="6" height="7" rx="3" fill="#edaa80"/>
    <path fill="#ffdbb6" d="M10 19Q18 18 21 12q2 6 9 7 1 11-10 11T10 19"/>
    <path stroke="#392c2a" stroke-linecap="round" stroke-width="1.8" d="M16 21v1m8-1v1"/>
    <path fill="none" stroke="#ad574a" stroke-linecap="round" d="M18 25q2 2 4 0"/>
  </svg>
</template>

<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ id: string }>()
const palette = computed(() => {
  if (props.id === 'demo1') return { sky: '#bce6da', hair: '#2b343f', coat: '#169988' }
  if (props.id === 'demo2') return { sky: '#cde5fb', hair: '#272f45', coat: '#5b80cc' }
  return { sky: '#ffe2bd', hair: '#734739', coat: '#e48052' }
})
</script>
