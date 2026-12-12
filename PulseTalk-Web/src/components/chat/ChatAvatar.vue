<template>
  <MediaAvatar :src="src" :class="{ 'ai-avatar': isAi, 'group-avatar': isGroup }">
    <svg v-if="isAi" viewBox="0 0 32 32" width="72%" height="72%" fill="none" aria-label="AI 助手">
      <path stroke="currentColor" stroke-width="2" stroke-linecap="round" d="M16 6v4M4 16v3m24-3v3"/>
      <circle cx="16" cy="5" r="2" fill="currentColor"/>
      <rect x="6" y="9" width="20" height="17" rx="7" fill="currentColor"/>
      <path d="M12 15v3m8-3v3" stroke="white" stroke-width="2.4" stroke-linecap="round"/>
      <path d="M14 21q2 1.6 4 0" stroke="white" stroke-linecap="round"/>
    </svg>
    <svg v-else-if="isGroup" viewBox="0 0 24 24" width="58%" height="58%" fill="none" stroke="currentColor" stroke-linecap="round" stroke-width="1.8" aria-label="群聊">
      <circle cx="9" cy="8" r="3.5"/>
      <path d="M2 20v-1a7 5 0 0 1 14 0v1m0-15a3.4 3.4 0 0 1 0 6.5M18 14q4 1.5 4 6"/>
    </svg>
    <template v-else>{{ getAvatarInitial(name) }}</template>
  </MediaAvatar>
</template>

<script setup lang="ts">
import MediaAvatar from '@/components/MediaAvatar.vue'
import { getAvatarInitial } from '@/utils/format'

defineProps<{ name: string; src?: string | null; isAi?: boolean; isGroup?: boolean }>()
</script>
