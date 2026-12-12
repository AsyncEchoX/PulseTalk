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
        <MediaAvatar
          v-if="!compact"
          :size="36"
          :src="senderAvatar || undefined"
          :class="{ 'ai-avatar': isAiSender }"
        >
          {{ isAiSender ? 'AI' : getAvatarInitial(senderName) }}
        </MediaAvatar>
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
          <div v-if="message.type === MessageType.IMAGE" class="image-bubble">
            <el-image
              :src="imageUrl"
              :preview-src-list="imageUrl ? [imageUrl] : []"
              fit="cover"
              class="chat-img"
              preview-teleported
              @error="retrySignedUrl"
              @show="refreshIfExpired"
            >
              <template #error>
                <div class="img-error">图片加载失败</div>
              </template>
            </el-image>
          </div>

          <!-- 红包消息 -->
          <div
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
          </div>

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
import MediaAvatar from '@/components/MediaAvatar.vue'
import { computed } from 'vue'
import { WarningFilled } from '@element-plus/icons-vue'
import { AI_ASSISTANT_ID } from '@/config/demoAccounts'
import { useMediaUrl } from '@/composables/useMediaUrl'
import { MessageType, type ChatMessage } from '@/types/message'
import { formatDividerTime, getAvatarInitial } from '@/utils/format'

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

const { url: imageUrl, retrySignedUrl, refreshIfExpired } = useMediaUrl(
  () => props.message.type === MessageType.IMAGE ? props.message.body?.content : undefined,
  () => ({ sessionId: props.message.sessionId, messageId: props.message.messageId })
)

const redPacketInfo = computed(() => {
  const body = props.message.body
  let redPacketId = body?.redPacketId || ''
  let wrapperText = body?.redPacketWrapperText || '恭喜发财，大吉大利'
  if (!redPacketId && body?.content && body.content.startsWith('{')) {
    try {
      const parsed = JSON.parse(body.content) as {
        redPacketId?: string
        redPacketWrapperText?: string
      }
      redPacketId = parsed.redPacketId || ''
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
  margin: 14px 0 10px;

  span {
    display: inline-block;
    padding: 2px 10px;
    font-size: 11.5px;
    color: $text-muted;
    background: rgba(0, 0, 0, 0.05);
    border-radius: 10px;
  }
}

.message-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 12px;

  &.is-compact {
    margin-top: -6px;
    margin-bottom: 10px;
  }

  &.is-self {
    flex-direction: row-reverse;

    .content-col {
      align-items: flex-end;
    }

    .bubble-line {
      flex-direction: row;
    }

    .text-bubble {
      background: $bubble-self;
      color: $text-primary;
      border-top-right-radius: 4px;
    }
  }
}

.avatar-col {
  width: 36px;
  flex-shrink: 0;

  .ai-avatar {
    background: linear-gradient(135deg, #6366f1, #3b82f6);
    color: #fff;
    font-weight: 700;
  }
}

.content-col {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  max-width: 70%;
}

.sender-name {
  font-size: 12px;
  color: $text-secondary;
  margin-bottom: 4px;
}

.bubble-line {
  display: flex;
  align-items: center;
  gap: 8px;
}

.status-flag {
  font-size: 11.5px;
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
  padding: 9px 13px;
  border-radius: 12px;
  border-top-left-radius: 4px;
  font-size: 14px;
  line-height: 1.55;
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
    max-width: 240px;
    max-height: 240px;
    display: block;
  }

  .img-error {
    padding: 20px;
    font-size: 12px;
    color: $text-muted;
  }
}

.redpacket-card {
  width: 230px;
  border-radius: 10px;
  overflow: hidden;
  background: linear-gradient(135deg, #fa9d3b, #f37b1d);
  color: #fff;
  cursor: pointer;
  box-shadow: 0 4px 12px rgba(243, 123, 29, 0.25);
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
    background: #ef4444;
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
    background: rgba(255, 255, 255, 0.92);
    color: $text-secondary;
    font-size: 11px;
    padding: 5px 14px;
  }
}
</style>
