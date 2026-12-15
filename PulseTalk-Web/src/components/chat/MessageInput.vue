<template>
  <div
    class="input-container"
    :class="{ dragging }"
    @paste="onPaste"
    @dragover.prevent="dragging = isAiSession && !uploadingImage"
    @dragleave="dragging = false"
    @drop.prevent="onDrop"
  >
    <div v-if="reply" class="attachment quoted">
      <div class="file-info">
        <strong>回复 {{ replyName }}</strong>
        <span>{{ reply.type === 1 ? '[图片]' : reply.body.content }}</span>
      </div>
      <el-button :icon="Close" circle text aria-label="取消引用" @click="emit('clearReply')" />
    </div>
    <div v-if="!preview && isAiSession && imageContext" class="attachment selected-image">
      <el-image v-if="contextUrl" :src="contextUrl" :preview-src-list="[contextUrl]" preview-teleported fit="cover" />
      <el-icon v-else><Picture /></el-icon>
      <div class="file-info">
        <strong>正在追问这张图</strong>
        <span>下一条消息会将原图再次发送给通义千问</span>
      </div>
      <el-button :icon="Close" circle text aria-label="取消图片追问" @click="emit('clearImageContext')" />
    </div>
    <div v-if="preview" class="attachment">
      <el-image :src="preview" :preview-src-list="[preview]" preview-teleported fit="cover" />
      <div class="file-info">
        <strong>{{ pendingFile?.name }}</strong>
        <span>发送后由通义千问分析，请勿上传敏感信息</span>
      </div>
      <el-button :icon="Close" :disabled="uploadingImage" circle text aria-label="移除图片" @click="clearImage" />
    </div>
    <div v-else-if="analyzing" class="analysis-status" role="status">
      <el-icon class="is-loading"><Loading /></el-icon> 正在分析图片…
    </div>
    <textarea
      v-model="draft"
      ref="editor"
      :disabled="isAiSession && uploadingImage"
      :maxlength="pendingFile || imageContext ? 4000 : 12000"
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
        :accept="isAiSession ? 'image/png,image/jpeg,image/webp' : 'image/*'"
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
        :loading="sending || (isAiSession && uploadingImage)"
        :disabled="(!draft.trim() && !pendingFile) || sending || (isAiSession && uploadingImage)"
        @click="submit"
      >
        发送 <el-icon class="el-icon--right"><Promotion /></el-icon>
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Close, Loading, Picture, Present, Promotion } from '@element-plus/icons-vue'

import type { MessageResponse } from '@/types/message'
import { useMediaUrl } from '@/composables/useMediaUrl'

const props = defineProps<{
  reply?: MessageResponse
  replyName?: string
  imageContext?: MessageResponse
  isAiSession: boolean
  wsConnected: boolean
  uploadingImage?: boolean
  analyzing?: boolean
  sendImage: (file: File, caption?: string) => Promise<boolean>
}>()

const emit = defineEmits<{
  sendText: [text: string]
  openRedPacket: []
  clearReply: []
  clearImageContext: []
}>()

const EMOJIS = [
  '😀', '😄', '😁', '😂', '😉', '😊',
  '😍', '🤔', '😎', '🥳', '😭', '🙏',
  '👍', '👏', '🎉', '❤️', '🔥', '🚀'
]

const draft = ref('')
const sending = ref(false)
const fileInputRef = ref<HTMLInputElement>()

const pendingFile = ref<File>()
const preview = ref('')
const dragging = ref(false)
const editor = ref<HTMLTextAreaElement>()

const { url: contextUrl } = useMediaUrl(
  () => props.imageContext?.body.content,
  () => ({ sessionId: props.imageContext?.sessionId || '', messageId: props.imageContext?.messageId })
)
watch(() => props.reply, (next) => { if (next) nextTick(() => editor.value?.focus()) })
defineExpose({ focus: () => editor.value?.focus() })
const placeholder = computed(() => {
  if (pendingFile.value) return '想了解图片中的什么？留空可直接分析'
  if (props.imageContext) return '继续询问这张图里的细节…'
  return props.isAiSession ? '向脉语 AI 提问或粘贴图片…' : '输入消息内容…'
})

function clearImage() {
  if (preview.value) URL.revokeObjectURL(preview.value)
  preview.value = ''
  pendingFile.value = undefined
}
onBeforeUnmount(clearImage)

function prepareImage(file: File) {
  if (props.uploadingImage) return
  if (file.size === 0 || file.size > 10 * 1024 * 1024) {
    ElMessage.warning('请选择不超过 10 MB 的非空图片')
    return
  }
  if (!props.isAiSession) {
    void props.sendImage(file)
    return
  }
  if (!['image/png', 'image/jpeg', 'image/webp'].includes(file.type)) {
    ElMessage.warning('AI 支持 PNG、JPEG 和 WebP 图片')
    return
  }
  clearImage()
  pendingFile.value = file
  preview.value = URL.createObjectURL(file)
  nextTick(() => editor.value?.focus())
}

function onPaste(event: ClipboardEvent) {
  if (!props.isAiSession) return
  const file = event.clipboardData?.files[0]
  if (!file) return
  event.preventDefault()
  prepareImage(file)
}

function onDrop(event: DragEvent) {
  dragging.value = false
  if (!props.isAiSession || !event.dataTransfer?.files.length) return
  if (event.dataTransfer.files.length > 1) {
    ElMessage.warning('每次请发送一张图片')
    return
  }
  prepareImage(event.dataTransfer.files[0])
}

function appendEmoji(emoji: string) {
  draft.value += emoji
}

function handleKeydown(e: KeyboardEvent) {
  if (!e.isComposing && e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    submit()
  }
}

async function submit() {
  if (sending.value || (props.isAiSession && props.uploadingImage)) return
  const text = draft.value.trim()
  if (pendingFile.value) {
    if (text.length > 4000) {
      ElMessage.warning('图片提问最多 4000 字')
      return
    }
    if (!props.wsConnected) {
      ElMessage.warning('连接恢复后再发送图片')
      return
    }
    if (await props.sendImage(pendingFile.value, text)) {
      clearImage()
      draft.value = ''
    }
    return
  }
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
  if (file) prepareImage(file)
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
  &.dragging, &:focus-within { border-color: $brand-primary; box-shadow: 0 0 0 3px rgba($brand-primary, .08); }
}
.attachment, .analysis-status {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
  font-size: 13px;
  color: $brand-primary;
}
.attachment {
  padding: 8px;
  background: $bg-list-hover;
  border-radius: $radius;
  .el-image { width: 52px; height: 52px; flex: none; border-radius: 6px; }
  .file-info { flex: 1; min-width: 0; color: $text-muted; font-size: 12px; }
  strong { @include truncate; display: block; color: $text-primary; font-size: 14px; }
}
.quoted {
  border-left: 3px solid $brand-primary;
  .file-info span { @include truncate; display: block; }
}
.selected-image {
  .el-image { width: 40px; height: 40px; }
  .file-info { line-height: 1.5; }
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
