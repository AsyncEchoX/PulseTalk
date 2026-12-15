<template>
  <div class="bubble-wrapper" :data-message-id="message.messageId">
    <div v-if="showTimeDivider" class="time-divider">
      <span>{{ formatDividerTime(message.timestamp) }}</span>
    </div>

    <div v-if="message.recalled" class="recalled">
      <template v-if="recallCount && !expanded">{{ isSelf ? '你撤回了' : '已撤回' }} {{ recallCount }} 条消息</template>
      <template v-else>{{ isSelf ? '你撤回了一条消息' : '一条消息已撤回' }}</template>
      <button v-if="recallCount" type="button" :aria-expanded="expanded" @click="emit('toggleRecalls')">
        {{ expanded ? '收起' : '展开' }}
      </button>
    </div>
    <div v-else
      class="message-row"
      :class="{
        'is-self': isSelf,
        'is-compact': compact
      }"
    >
      <div class="avatar-col">
        <ChatAvatar
          v-if="!compact"
          :size="36"
          :name="senderName"
          :src="senderAvatar"
          :is-ai="isAiSender"
        />
      </div>

      <div class="content-col">
        <div v-if="showSenderName && !compact" class="sender-name">
          {{ senderName }}
        </div>

        <button v-if="message.body?.replyId" class="reply-ref" type="button"
          @click="emit('locate', message.body.replyId)">
          <el-icon><ChatLineSquare /></el-icon>
          <span>{{ quoteName ? quoteName + ' · ' : '' }}{{ message.replyPreview || '查看原消息' }}</span>
        </button>
        <div class="bubble-line" @contextmenu="context" @pointerdown="longPress" @touchend="endTouch"
          @pointermove="move" @pointerup="clearPress" @pointercancel="clearPress" @pointerleave="clearPress">
          <button v-if="actionable" type="button" class="more-actions" aria-label="消息操作"
            @click.stop="openMenu" @keydown.esc="clearPress">
            <el-icon><MoreFilled /></el-icon>
          </button>
          <el-icon v-if="isSelf && message.sendStatus === 'sent' && message.type !== 3" class="delivered" title="已发送"><Check /></el-icon>
          <div v-if="isSelf && message.sendStatus === 'confirming'" class="status-flag sending">确认中</div>
          <div v-if="isSelf && message.sendStatus === 'sending'" class="status-flag sending">
            发送中
          </div>
          <button
            v-if="isSelf && message.sendStatus === 'failed'"
            type="button"
            class="status-flag failed"
            :title="message.failure || '发送失败，点击重发'" :disabled="message.retryable === false"
            @click="emit('retry', message)"
          >
            <el-icon><WarningFilled /></el-icon>
            <span>{{ message.retryable === false ? '未发送' : '重发' }}</span>
          </button>

          <!-- 图片消息 -->
          <div v-if="message.type === MessageType.IMAGE" class="image-bubble" @pointerenter="refreshIfExpired">
            <el-image
              :src="imageUrl || undefined"
              :preview-src-list="imageUrl ? [imageUrl] : []"
              fit="cover"
              class="chat-img"
              preview-teleported
              @load="onImageLoad"
              @error="retrySignedUrl"
              @show="refreshIfExpired"
            >
              <template #error>
                <div class="img-error"><el-icon><Picture /></el-icon> {{ message.messageId ? '图片加载失败' : '待发送图片' }}</div>
              </template>
            </el-image>
            <div v-if="message.body.caption" class="image-caption">{{ message.body.caption }}</div>
          </div>

          <!-- 红包消息 -->
          <button
            type="button"
            v-else-if="message.type === MessageType.RED_PACKET"
            class="redpacket-card"
            @click="emit('openRedPacket', redPacketInfo.redPacketId)"
          >
            <div class="rp-top">
              <div class="rp-icon">¥</div>
              <div class="rp-info">
                <div class="rp-title">{{ redPacketInfo.wrapperText }}</div>
                <div class="rp-sub">点击领取或查看红包</div>
              </div>
            </div>
            <div class="rp-footer">脉语红包</div>
          </button>

          <!-- 文本 / Emoji 消息 -->
          <div v-else class="text-bubble" :class="{ emoji: message.type === MessageType.EMOJI }">
            <AssistantAnswer v-if="isAiSender && message.type === MessageType.TEXT" :text="message.body?.content || ''" />
            <template v-else>{{ message.body?.content }}</template>
          </div>
        </div>
        <p v-if="message.failure && message.sendStatus === 'failed'" class="failure">{{ message.failure }}</p>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import ChatAvatar from './ChatAvatar.vue'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import AssistantAnswer from './AssistantAnswer.vue'
import { Picture, WarningFilled, Check, ChatLineSquare, MoreFilled } from '@element-plus/icons-vue'
import { AI_ASSISTANT_ID } from '@/config/demoAccounts'
import { useMediaUrl } from '@/composables/useMediaUrl'
import { MessageType, type ChatMessage } from '@/types/message'
import { formatDividerTime } from '@/utils/format'
import { parseBigIntJson } from '@/utils/json'

const props = defineProps<{
  message: ChatMessage
  recallCount?: number
  expanded?: boolean
  quoteName?: string
  isSelf: boolean
  compact: boolean
  showTimeDivider: boolean
  showSenderName: boolean
  senderName: string
  senderAvatar?: string | null
}>()

const emit = defineEmits<{
  toggleRecalls: []
  retry: [msg: ChatMessage]
  locate: [id: string]
  menu: [msg: ChatMessage, x: number, y: number]
  openRedPacket: [redPacketId: string]
}>()

const actionable = computed(() => props.message.messageId && !props.message.recalled && props.message.type <= 2)
let pressTimer: number | undefined
let startX = 0, startY = 0
let openedByTouch = false
function clearPress() { window.clearTimeout(pressTimer); pressTimer = undefined }
function context(e: MouseEvent) {
  if (!actionable.value || window.getSelection()?.toString()) return
  e.preventDefault()
  clearPress()
  emit('menu', props.message, e.clientX, e.clientY)
}
function openMenu(e: MouseEvent) {
  const rect = (e.currentTarget as HTMLElement).getBoundingClientRect()
  emit('menu', props.message, rect.left, rect.bottom + 3)
}
function longPress(e: PointerEvent) {
  clearPress()
  openedByTouch = false
  if (!actionable.value || !e.isPrimary || e.pointerType === 'mouse' || (e.target as Element).closest('button, a')) return
  startX = e.clientX
  startY = e.clientY
  pressTimer = window.setTimeout(() => {
    openedByTouch = true
    emit('menu', props.message, startX, startY)
  }, 450)
}
function endTouch(e: TouchEvent) {
  // 长按打开菜单后，避免松手时的合成点击选中菜单项或关闭遮罩。
  if (openedByTouch && e.cancelable) e.preventDefault()
  openedByTouch = false
}
function move(e: PointerEvent) {
  if (pressTimer && Math.hypot(e.clientX - startX, e.clientY - startY) > 8) clearPress()
}
onBeforeUnmount(clearPress)

const isAiSender = computed(() => props.message.senderId === AI_ASSISTANT_ID)

const localPreview = ref('')
watch(() => props.message.localImage, (file, _, onCleanup) => {
  localPreview.value = file ? URL.createObjectURL(file) : ''
  const preview = localPreview.value
  if (preview) onCleanup(() => URL.revokeObjectURL(preview))
}, { immediate: true })
const imageUrl = computed(() => signedImage.value || localPreview.value)
const { url: signedImage, retrySignedUrl, refreshIfExpired, onImageLoad } = useMediaUrl(
  () => props.message.type === MessageType.IMAGE && props.message.messageId && !props.message.recalled ? props.message.body?.content : undefined,
  () => ({ sessionId: props.message.sessionId, messageId: props.message.messageId })
)

const redPacketInfo = computed(() => {
  const body = props.message.body
  let redPacketId = body?.redPacketId ? String(body.redPacketId) : ''
  let wrapperText = body?.redPacketWrapperText || '恭喜发财，大吉大利'
  if (!redPacketId && body?.content && body.content.startsWith('{')) {
    try {
      const parsed = parseBigIntJson<{
        redPacketId?: string
        redPacketWrapperText?: string
      }>(body.content)
      redPacketId = parsed.redPacketId ? String(parsed.redPacketId) : ''
      wrapperText = parsed.redPacketWrapperText || wrapperText
    } catch {
      // ignore
    }
  }
  return { redPacketId, wrapperText }
})
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.time-divider {
  text-align: center;
  margin: 18px 0 14px;

  span {
    display: inline-block;
    padding: 2px 10px;
    font-size: 11.5px;
    color: $text-muted;
    font-variant-numeric: tabular-nums;
  }
}

.message-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 12px;

  &.is-compact {
    margin-top: -2px;
    margin-bottom: 10px;
  }

  &.is-self {
    flex-direction: row-reverse;

    .content-col {
      align-items: flex-end;
    }

    .text-bubble {
      background: $bubble-self;
      color: white;
      border-top-left-radius: 14px;
      border-color: transparent;
      border-top-right-radius: 4px;
    }
  }
}

.avatar-col {
  width: 36px;
  flex-shrink: 0;
}

.content-col {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  min-width: 0;
  max-width: min(76%, 720px);
  overflow-wrap: anywhere;
  @media (max-width: $mobile) { max-width: calc(100% - 56px); }
}

.sender-name {
  font-size: 12px;
  color: $text-secondary;
  margin-bottom: 4px;
}

.bubble-line {
  position: relative;
  max-width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
}

.status-flag {
  flex: none;
  font-size: 12px;
  color: $text-muted;
  border: none;
  background: transparent;
  padding: 0;

  &.failed {
    color: $brand-danger;
    display: flex;
    align-items: center;
    gap: 3px;
    cursor: pointer;
  }
}

.recalled {
  text-align: center; color: $text-muted; font-size: 12px; padding-block: 6px 15px;
  button { padding: 5px 7px; border: none; background: none; color: $brand-primary; font: inherit; cursor: pointer; }
  button:hover { text-decoration: underline; }
}
.failure { font-size: 12px; color: $brand-danger; margin: 5px 0 0; }
.delivered { flex: none; font-size: 14px; color: $brand-primary; }
.reply-ref {
  border: 0; border-left: 3px solid #8fbeb6; border-radius: 4px 8px 8px 4px;
  background: #e7eeee; color: $text-secondary; display: flex; align-items: center;
  gap: 6px; padding: 6px 9px; margin-bottom: 5px; cursor: pointer; max-width: 100%; font-size: 12px;
  span { @include truncate; }
  &:hover { background: #dceae7; color: $brand-primary; }
}
.more-actions {
  display: grid; place-items: center; position: absolute; inset-inline-start: 100%;
  width: 32px; height: 30px; background: transparent; border: 0; cursor: pointer; border-radius: 8px;
  color: $text-muted; font-size: 17px; opacity: 0; transition: opacity .14s;
  &:focus-visible, .message-row:hover & { opacity: 1; }
  &:hover { color: $brand-primary; background: $bg-list-active; }
}
.is-self .more-actions { inset-inline: auto 100%; }
@media (max-width: 900px) {
  .content-col { max-width: calc(100% - 82px); }
  .more-actions { width: 27px; }
}
@media (hover: none) { .more-actions { opacity: .7; } }
.text-bubble {
  min-width: 0;
  max-width: 100%;
  background: $bubble-peer;
  padding: 10px 15px;
  border: 1px solid $border-light;
  border-radius: 14px;
  border-top-left-radius: 4px;
  font-size: 15px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.04);

  &.emoji {
    font-size: 24px;
    line-height: 1.2;
    padding: 6px 10px;
  }
}

.image-bubble {
  max-width: min(242px, 100%);
  min-width: 0;
  border-radius: 10px;
  overflow: hidden;
  border: 1px solid $border-light;
  background: $bg-white;

  .chat-img {
    max-width: min(240px, 100%);
    max-height: 240px;
    display: block;
  }

  .image-caption {
    padding: 10px 12px;
    overflow-wrap: anywhere;
    border-top: 1px solid $border-light;
    white-space: pre-wrap;
  }

  .img-error {
    display: flex;
    align-items: center;
    gap: 6px;
    padding: 14px;
    font-size: 12px;
    color: $text-muted;
  }
}

.redpacket-card {
  width: 230px;
  min-width: 0;
  border: 0;
  padding: 0;
  text-align: left;
  border-radius: 10px;
  overflow: hidden;
  background: $bubble-redpacket;
  color: #fff;
  cursor: pointer;
  box-shadow: $shadow;
  transition: transform 0.15s ease;

  &:hover {
    transform: translateY(-1px);
  }

  .rp-top {
    padding: 12px 14px;
    display: flex;
    align-items: center;
    gap: 10px;
  }

  .rp-icon {
    width: 34px;
    height: 40px;
    border-radius: 6px;
    background: #ac362a;
    border: 1px solid rgba(255, 255, 255, 0.45);
    color: #fde047;
    font-size: 18px;
    font-weight: 700;
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }

  .rp-info {
    min-width: 0;
  }

  .rp-title {
    font-size: 14px;
    font-weight: 600;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .rp-sub {
    font-size: 11.5px;
    opacity: 0.9;
    margin-top: 2px;
  }

  .rp-footer {
    background: #fff5ee;
    color: $text-secondary;
    font-size: 11px;
    padding: 5px 14px;
  }
}
</style>
