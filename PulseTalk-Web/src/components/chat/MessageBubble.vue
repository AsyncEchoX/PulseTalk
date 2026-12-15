<template>
  <div class="bubble-wrapper">
    <div v-if="showTimeDivider" class="time-divider">
      <span>{{ formatDividerTime(message.timestamp) }}</span>
    </div>

    <div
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

        <div class="bubble-line">
          <div v-if="isSelf && message.sendStatus === 'sending'" class="status-flag sending">
            发送中
          </div>
          <button
            v-if="isSelf && message.sendStatus === 'failed'"
            type="button"
            class="status-flag failed"
            title="发送失败，点击重发"
            @click="emit('retry', message)"
          >
            <el-icon><WarningFilled /></el-icon>
            <span>重发</span>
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
                <div class="img-error"><el-icon><Picture /></el-icon> 图片加载失败</div>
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
            {{ message.body?.content }}
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import ChatAvatar from './ChatAvatar.vue'
import { computed } from 'vue'
import { Picture, WarningFilled } from '@element-plus/icons-vue'
import { AI_ASSISTANT_ID } from '@/config/demoAccounts'
import { useMediaUrl } from '@/composables/useMediaUrl'
import { MessageType, type ChatMessage } from '@/types/message'
import { formatDividerTime } from '@/utils/format'
import { parseBigIntJson } from '@/utils/json'

const props = defineProps<{
  message: ChatMessage
  isSelf: boolean
  compact: boolean
  showTimeDivider: boolean
  showSenderName: boolean
  senderName: string
  senderAvatar?: string | null
}>()

const emit = defineEmits<{
  retry: [msg: ChatMessage]
  openRedPacket: [redPacketId: string]
}>()

const isAiSender = computed(() => props.message.senderId === AI_ASSISTANT_ID)

const { url: imageUrl, retrySignedUrl, refreshIfExpired, onImageLoad } = useMediaUrl(
  () => props.message.type === MessageType.IMAGE ? props.message.body?.content : undefined,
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

.text-bubble {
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
    max-width: 300px;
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
