<template>
  <div class="input-container">
    <textarea
      v-model="draft"
      aria-label="消息内容"
      class="msg-textarea"
      :placeholder="placeholder"
      @keydown="handleKeydown"
    />

    <div class="toolbar">
      <el-popover placement="top-start" :width="260" trigger="click">
        <template #reference>
          <button type="button" class="tool-btn" title="发送表情">
            <svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" aria-hidden="true">
              <circle cx="12" cy="12" r="9.5" />
              <path d="M8.5 10v.5m7-.5v.5M8 14q4 5 8 0" />
            </svg>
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

      <button type="button" class="tool-btn" title="发送图片" :disabled="uploadingImage" @click="triggerFileInput">
        <el-icon v-if="uploadingImage" class="is-loading" :size="20"><Loading /></el-icon>
        <el-icon v-else :size="20"><Picture /></el-icon>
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
        <el-icon :size="20"><Present /></el-icon>
      </button>

      <span v-if="!wsConnected" class="ws-warn">
        连接未就绪，可能发送失败
      </span>

      <span v-else class="shortcut-hint">Enter 发送 · Shift + Enter 换行</span>
      <el-button
        type="primary"
        size="default"
        :loading="sending"
        :disabled="!draft.trim() || sending"
        @click="submit"
      >
        发送 <el-icon class="el-icon--right"><Promotion /></el-icon>
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Loading, Picture, Present, Promotion } from '@element-plus/icons-vue'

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
  props.isAiSession ? '向脉语 AI 助手提问…' : '输入消息内容…'
)

function appendEmoji(emoji: string) {
  draft.value += emoji
}

function handleKeydown(e: KeyboardEvent) {
  if (!e.isComposing && e.key === 'Enter' && !e.shiftKey) {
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
  background: $bg-white;
  padding: 14px;
  margin: 0 var(--gutter) max(var(--gutter), env(safe-area-inset-bottom));
  border-radius: $card-radius;
  border: 1px solid #d7e2e2;
  box-shadow: $shadow;
  transition: border-color .16s, box-shadow .16s;
  &:focus-within { border-color: $brand-primary; box-shadow: 0 0 0 3px rgba($brand-primary, .08); }
}
.msg-textarea {
  display: block;
  width: 100%;
  height: clamp(52px, 8vh, 100px);
  border: 0;
  outline: none;
  resize: none;
  padding: 0 5px;
  font-size: 15px;
  color: $text-primary;
  &::placeholder { color: $text-muted; }
}
.toolbar { display: flex; align-items: center; gap: 4px; margin-top: 6px; }
.tool-btn, .emoji-item {
  width: 34px;
  height: 34px;
  border: none;
  background: none;
  border-radius: 8px;
  color: $text-secondary;
  display: grid;
  place-items: center;
  padding: 0;
  &:hover { background: $bg-list-active; color: $brand-primary; }
}
.hidden-file { display: none; }
.emoji-grid { display: grid; grid-template-columns: repeat(6, 1fr); gap: 4px; }
.emoji-item { font-size: 20px; }
.shortcut-hint, .ws-warn { margin: 0 10px 0 auto; font-size: 12px; color: $text-muted; }
.ws-warn { color: $brand-warning; }
.toolbar .el-button { margin-left: auto; }
.shortcut-hint + .el-button, .ws-warn + .el-button { margin-left: 0; }
@media (max-width: 900px) {
  .shortcut-hint { display: none; }
  .shortcut-hint + .el-button { margin-left: auto; }
}
@media (max-width: $mobile), (max-height: 540px) {
  .input-container { padding: 8px; border-radius: 12px; }
  .msg-textarea { height: 42px; font-size: 16px; }
  .toolbar { gap: 1px; margin-top: 0; }
  .ws-warn { margin-right: 4px; line-height: 1.3; }
  .el-button { padding: 0 10px; }
}
</style>
