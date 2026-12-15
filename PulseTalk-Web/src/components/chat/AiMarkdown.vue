<template>
  <div v-if="html" class="ai-markdown" @click="onClick" v-html="html" />
  <div v-else class="markdown-plain">{{ text }}</div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { copyText } from '@/utils/clipboard'
import { renderAnswer } from '@/utils/markdown'

const props = defineProps<{ text: string; streaming?: boolean }>()
const html = ref('')
let scheduled: number | undefined
function render() {
  scheduled = undefined
  try { html.value = renderAnswer(props.text) }
  catch { html.value = '' }
}
watch(() => [props.text, props.streaming], () => {
  if (props.streaming && html.value) scheduled ??= window.setTimeout(render, 100)
  else render()
}, { immediate: true })
onBeforeUnmount(() => window.clearTimeout(scheduled))
function onClick(event: MouseEvent) {
  if (!(event.target instanceof Element)) return
  const button = event.target.closest('.code-copy')
  if (button) void copyText(button.closest('pre')?.querySelector('code')?.textContent || '')
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;
.markdown-plain { white-space: pre-wrap; }
.ai-markdown {
  white-space: normal;
  line-height: 1.75;
  overflow-wrap: anywhere;
  :deep(> :first-child) { margin-top: 0; }
  :deep(> :last-child) { margin-bottom: 0; }
  :deep(p), :deep(ul), :deep(ol) { margin: .65em 0; }
  :deep(ul), :deep(ol) { padding-left: 1.5em; }
  :deep(li) { margin: .25em 0; }
  :deep(h1), :deep(h2), :deep(h3), :deep(h4) { font-size: 1.1em; line-height: 1.5; margin: .9em 0 .35em; }
  :deep(a) { color: $brand-primary; text-decoration: underline; }
  :deep(blockquote) { margin: .8em 0; border-left: 3px solid #9bd2c8; padding-left: 12px; color: $text-secondary; }
  :deep(code) { font-family: Consolas, monospace; font-size: .92em; padding: 2px 5px; color: #08685e; background: #e9f6f2; border-radius: 4px; }
  :deep(pre) {
    margin: 12px 0; background: #172c35; color: #e3eeee; border-radius: 9px;
    code { background: transparent; color: inherit; display: block; padding: 12px 14px; overflow: auto; }
    .code-head { display: flex; align-items: center; justify-content: space-between; padding: 7px 12px; font: 12px/1.5 system-ui; background: #243d47; border-radius: 9px 9px 0 0; }
    button { border: 0; background: transparent; color: #cff3e8; cursor: pointer; font: inherit; }
    button:hover { color: #fff; }
  }
  :deep(table) { border-collapse: collapse; display: block; overflow-x: auto; font-size: 14px; }
  :deep(th), :deep(td) { padding: 6px 10px; border: 1px solid $border-light; min-width: 66px; word-break: normal; overflow-wrap: normal; }
  :deep(th) { background: $bg-chat; white-space: nowrap; }
  :deep(td:last-child) { min-width: 106px; }
}
</style>
