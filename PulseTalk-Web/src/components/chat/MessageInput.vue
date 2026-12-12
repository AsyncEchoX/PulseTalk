<template>
  <div class="input-container">
    <div class="toolbar">
      <el-popover placement="top-start" :width="260" trigger="click">
        <template #reference>
          <button type="button" class="tool-btn" title="发送表情">
            <span>😊</span>
          </button>
        </template>
        <div class="emoji-grid">
          <button
            v-for="e in EMOJIS"
            :key="e"
            type="button"
            class="emoji-item"
            @click="appendEmoji(e)"
          >
            {{ e }}
          </button>
        </div>
      </el-popover>

      <button type="button" class="tool-btn" title="发送图片" @click="triggerFileInput">
        <el-icon :size="18"><Picture /></el-icon>
      </button>
      <input
        ref="fileInputRef"
        type="file"
        accept="image/*"
        class="hidden-file"
        @change="handleFileSelected"
      />

      <button
        v-if="!isAiSession"
        type="button"
        class="tool-btn"
        title="发红包"
        @click="emit('openRedPacket')"
      >
        <el-icon :size="18"><Present /></el-icon>
      </button>

      <span v-if="!wsConnected" class="ws-warn">
        实时连接未就绪，发送消息可能失败
      </span>
    </div>

    <textarea
      v-model="draft"
      class="msg-textarea"
      :placeholder="placeholder"
      @keydown="handleKeydown"
    />

    <div class="action-bar">
      <span class="shortcut-hint">Enter 发送 · Shift + Enter 换行</span>
      <el-button
        type="primary"
        size="default"
        :loading="sending"
        :disabled="!draft.trim() || sending"
        @click="submit"
      >
        发送
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Picture, Present } from '@element-plus/icons-vue'

const props = defineProps<{
  isAiSession: boolean
  wsConnected: boolean
  uploadingImage?: boolean
}>()

const emit = defineEmits<{
  sendText: [text: string]
  sendImage: [file: File]
  openRedPacket: []
}>()

const EMOJIS = [
  '😀', '😄', '😁', '😂', '😉', '😊',
  '😍', '🤔', '😎', '🥳', '😭', '🙏',
  '👍', '👏', '🎉', '❤️', '🔥', '🚀'
]

const draft = ref('')
const sending = ref(false)
const fileInputRef = ref<HTMLInputElement>()

const placeholder = computed(() =>
  props.isAiSession ? '向脉语 AI 助手提问，Enter 发送...' : '输入消息内容，Enter 发送...'
)

function appendEmoji(emoji: string) {
  draft.value += emoji
}

function handleKeydown(e: KeyboardEvent) {
  if (e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    submit()
  }
}

function submit() {
  if (sending.value) return
  const text = draft.value.trim()
  if (!text) return
  sending.value = true
  try {
    emit('sendText', text)
    draft.value = ''
  } finally {
    window.setTimeout(() => {
      sending.value = false
    }, 150)
  }
}

function triggerFileInput() {
  fileInputRef.value?.click()
}

function handleFileSelected(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (file.size > 10 * 1024 * 1024) {
    ElMessage.warning('图片大小不能超过 10MB')
    return
  }
  emit('sendImage', file)
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.input-container {
  border-top: 1px solid $border-light;
  background: $bg-white;
  padding: 10px 16px 12px;
  display: flex;
  flex-direction: column;
  height: 158px;
  flex-shrink: 0;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.tool-btn {
  width: 30px;
  height: 30px;
  border: none;
  background: transparent;
  border-radius: 6px;
  color: $text-secondary;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  transition: background-color 0.15s ease;

  &:hover {
    background: $bg-list-hover;
    color: $brand-primary;
  }
}

.hidden-file {
  display: none;
}

.ws-warn {
  margin-left: auto;
  font-size: 12px;
  color: $brand-warning;
}

.emoji-grid {
  display: grid;
  grid-template-columns: repeat(6, 1fr);
  gap: 6px;
}

.emoji-item {
  border: none;
  background: transparent;
  font-size: 20px;
  padding: 4px;
  border-radius: 6px;
  cursor: pointer;

  &:hover {
    background: $bg-list-hover;
  }
}

.msg-textarea {
  flex: 1;
  border: none;
  outline: none;
  resize: none;
  font-size: 14px;
  line-height: 1.5;
  color: $text-primary;
  font-family: inherit;
  background: transparent;
}

.action-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 6px;
}

.shortcut-hint {
  font-size: 12px;
  color: $text-muted;
}
</style>
