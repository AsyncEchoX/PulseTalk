<template>
  <el-avatar :src="url || undefined" @error="retrySignedUrl">
    <slot />
  </el-avatar>
</template>

<script setup lang="ts">
import { useMediaUrl } from '@/composables/useMediaUrl'

const props = defineProps<{ src?: string | null }>()
const { url, retrySignedUrl } = useMediaUrl(() => props.src)
</script>
