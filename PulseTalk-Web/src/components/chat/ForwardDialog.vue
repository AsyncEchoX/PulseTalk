<template>
  <el-dialog :model-value="true" title="转发消息" width="min(420px, calc(100vw - 28px))" append-to-body
    :close-on-click-modal="!sending" :show-close="!sending" @close="emit('close')">
    <div class="preview"><span>即将转发</span>{{ preview }}</div>
    <el-input v-model="word" :prefix-icon="Search" clearable placeholder="搜索好友或群聊" aria-label="搜索转发目标" />
    <div class="targets">
      <button v-for="item in targets" :key="item.sessionId" type="button" :disabled="sending"
        :class="{ selected: item.sessionId === target }" @click="target = item.sessionId">
        <ChatAvatar :name="item.name" :src="item.avatar" :size="34" :is-group="item.sessionType === 1" />
        <span class="target-name">{{ item.name }}</span>
        <el-icon v-if="item.sessionId === target"><CircleCheckFilled /></el-icon>
      </button>
      <el-empty v-if="!targets.length" :image-size="68" description="没有匹配的会话" />
    </div>
    <template #footer>
      <el-button :disabled="sending" @click="emit('close')">取消</el-button>
      <el-button :loading="sending" :disabled="!target" type="primary" @click="submit">确认转发</el-button>
    </template>
  </el-dialog>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import { Search, CircleCheckFilled } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { assistantPreview, createClientMessageId } from '@/utils/format'
import { AI_ASSISTANT_ID } from '@/config/demoAccounts'
import { forwardMessage } from '@/api/conversation'
import { useChatStore } from '@/stores/chat'
import type { ChatMessage } from '@/types/message'
import ChatAvatar from './ChatAvatar.vue'

const props = defineProps<{ msg: ChatMessage }>()
const emit = defineEmits<{ close: [] }>()
const chat = useChatStore()
const keys = new Map<string, string>()
const word = ref('')
const target = ref('')
const sending = ref(false)
const preview = computed(() => {
  const { type, body, senderId } = props.msg
  if (type === 1) return '[图片] ' + (body.caption || '')
  return senderId === AI_ASSISTANT_ID ? assistantPreview(body.content) : body.content
})
const targets = computed(() => chat.sessions.filter((s) => s.sessionType !== 2 &&
  s.name.toLowerCase().includes(word.value.trim().toLowerCase())))
async function submit() {
  if (sending.value || !target.value || !props.msg.messageId) return
  const id = target.value
  if (!keys.has(id)) keys.set(id, createClientMessageId('forward'))
  sending.value = true
  try {
    await forwardMessage(props.msg.sessionId, props.msg.messageId, id, keys.get(id)!)
    ElMessage.success('已转发给' + (chat.sessions.find((s) => s.sessionId === id)?.name || '所选会话'))
    emit('close')
  } catch { /* allow retry with the same key */ }
  finally { sending.value = false }
}
</script>
<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;
.preview { @include truncate; margin: 0 0 14px; padding: 12px; background: $bg-chat; border-radius: $radius; color: $text-secondary;
  span { display: block; font-size: 12px; color: $text-muted; margin-bottom: 5px; }
}
.targets {
  margin-top: 12px; max-height: min(38dvh, 310px); overflow-y: auto;
  button {
    display: flex; width: 100%; gap: 10px; padding: 8px; border: 0; border-radius: $radius;
    background: none; align-items: center; cursor: pointer; color: $text-primary; font-size: 14px;
    .target-name { @include truncate; min-width: 0; flex: 1; text-align: left; }
    &:hover { background: $bg-list-hover; }
    &.selected { color: $brand-primary; background: $bg-list-active; }
  }
}
</style>
