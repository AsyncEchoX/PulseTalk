<template>
  <component v-if="component" :is="component" :text="text" :streaming="streaming" />
  <span v-else class="unformatted">{{ text }}</span>
</template>

<script setup lang="ts">
import { shallowRef, type Component } from 'vue'
defineProps<{ text: string; streaming?: boolean }>()
const component = shallowRef<Component>()
import('./AiMarkdown.vue').then((module) => { component.value = module.default }).catch(() => {})
</script>

<style scoped>
.unformatted { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
