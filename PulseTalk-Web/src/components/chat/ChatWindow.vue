<template>
  <div class="chat-window">
    <template v-if="session">
      <header class="chat-header">
        <div class="header-left">
          <MediaAvatar
            :size="36"
            :src="session.avatar || undefined"
            :class="{
              'ai-avatar': session.sessionType === SessionType.ROBOT,
              'group-avatar': session.sessionType === SessionType.GROUP
            }"
          >
            {{ session.sessionType === SessionType.ROBOT ? 'AI' : getAvatarInitial(session.name) }}
          </MediaAvatar>
          <div>
            <div class="header-title">
              {{ session.name }}
              <el-tag v-if="session.sessionType === SessionType.ROBOT" size="small" type="primary">
                智能助手
              </el-tag>
              <el-tag v-else-if="session.sessionType === SessionType.GROUP" size="small" type="success">
                群聊
              </el-tag>
            </div>
            <div class="header-sub">
              <span class="ws-indicator" :class="wsStore.status">
                {{ wsStore.isConnected ? '实时通道已连接' : '实时通道重连中/未连接' }}
              </span>
              <span v-if="session.signature"> · {{ session.signature }}</span>
            </div>
          </div>
        </div>

        <div class="header-actions">
          <el-button
            v-if="session.sessionType !== SessionType.ROBOT"
            size="small"
            plain
            :loading="summarizing"
            @click="handleSummary"
          >
            AI 总结记录
          </el-button>
        </div>
      </header>

      <div ref="msgScrollRef" v-loading="loading" class="message-viewport">
        <div v-if="hasMore" class="load-more-wrap">
          <el-button link type="primary" :loading="loadingMore" @click="handleLoadMore">
            加载更早消息
          </el-button>
        </div>

        <div v-if="!loading && messages.length === 0" class="empty-messages">
          <el-empty description="暂无聊天记录，发一条消息吧" :image-size="76" />
        </div>

        <MessageBubble
          v-for="(msg, idx) in messages"
          :key="msg.localKey"
          :message="msg"
          :is-self="msg.senderId === userStore.userId"
          :compact="isCompact(idx)"
          :show-time-divider="shouldShowTimeDivider(messages[idx - 1]?.timestamp, msg.timestamp)"
          :show-sender-name="session.sessionType === SessionType.GROUP && msg.senderId !== userStore.userId"
          :sender-name="resolveSenderName(msg.senderId, msg.nickname)"
          :sender-avatar="resolveSenderAvatar(msg.senderId, msg.avatar)"
          @retry="retryMessage"
          @open-red-packet="openRedPacketDetail"
        />
      </div>

      <MessageInput
        :is-ai-session="session.sessionType === SessionType.ROBOT"
        :ws-connected="wsStore.isConnected"
        @send-text="handleSendText"
        @send-image="handleSendImage"
        @open-red-packet="rpSendVisible = true"
      />

      <RedPacketDialog
        v-model="rpSendVisible"
        :session-type="session.sessionType"
        :on-submit="handleSendRedPacket"
      />
      <RedPacketDetailDialog
        v-model="rpDetailVisible"
        :red-packet-id="activeRedPacketId"
      />
    </template>

    <div v-else class="no-session">
      <el-empty description="选择一个会话开始实时聊天" :image-size="110" />
    </div>
  </div>
</template>

<script setup lang="ts">
import MediaAvatar from '@/components/MediaAvatar.vue'
import { nextTick, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import MessageBubble from '@/components/chat/MessageBubble.vue'
import MessageInput from '@/components/chat/MessageInput.vue'
import RedPacketDetailDialog from '@/components/chat/RedPacketDetailDialog.vue'
import RedPacketDialog from '@/components/chat/RedPacketDialog.vue'
import { useMessage } from '@/composables/useMessage'
import { useChatStore } from '@/stores/chat'
import { useUserStore } from '@/stores/user'
import { useWebSocketStore } from '@/stores/websocket'
import type { RedPacketBody } from '@/types/redPacket'
import { SessionType } from '@/types/session'
import { getAvatarInitial, shouldShowTimeDivider } from '@/utils/format'

const userStore = useUserStore()
const wsStore = useWebSocketStore()
const chatStore = useChatStore()
const {
  currentSession: session,
  messages,
  loading,
  loadingMore,
  hasMore,
  sendText,
  sendImage,
  sendRedPacket,
  retryMessage,
  loadMore
} = useMessage()

const msgScrollRef = ref<HTMLElement>()
const summarizing = ref(false)
const rpSendVisible = ref(false)
const rpDetailVisible = ref(false)
const activeRedPacketId = ref('')

function scrollToBottom() {
  nextTick(() => {
    const el = msgScrollRef.value
    if (el) {
      el.scrollTop = el.scrollHeight
    }
  })
}

watch(
  () => [session.value?.sessionId, messages.value.length],
  () => {
    scrollToBottom()
  },
  { flush: 'post' }
)

function isCompact(idx: number): boolean {
  if (idx <= 0) return false
  const prev = messages.value[idx - 1]
  const curr = messages.value[idx]
  if (!prev || !curr) return false
  return (
    prev.senderId === curr.senderId &&
    !shouldShowTimeDivider(prev.timestamp, curr.timestamp)
  )
}

function resolveSenderName(senderId: string, nickname?: string | null): string {
  if (senderId === userStore.userId) return userStore.userInfo?.nickname || '我'
  if (nickname) return nickname
  if (session.value?.memberMap?.[senderId]) return session.value.memberMap[senderId]
  if (session.value?.sessionType === SessionType.SINGLE) return session.value.name
  return `用户 ${senderId.slice(-4)}`
}

function resolveSenderAvatar(senderId: string, avatar?: string | null): string | null {
  if (senderId === userStore.userId) return userStore.userInfo?.avatar || null
  if (avatar) return avatar
  if (session.value?.sessionType === SessionType.SINGLE) return session.value.avatar
  return null
}

function handleSendText(text: string) {
  if (!session.value) return
  const ok = sendText(session.value, text)
  if (!ok) {
    ElMessage.error('消息发送失败，请检查 WebSocket 连接')
  }
}

async function handleSendImage(file: File) {
  if (!session.value) return
  try {
    const ok = await sendImage(session.value, file)
    if (!ok) {
      ElMessage.error('图片消息推送失败，请检查 WebSocket 连接')
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '图片上传失败')
  }
}

async function handleSendRedPacket(body: RedPacketBody) {
  if (!session.value) return
  await sendRedPacket(session.value, body)
}

function openRedPacketDetail(redPacketId: string) {
  if (!redPacketId) {
    ElMessage.warning('未识别到红包 ID')
    return
  }
  activeRedPacketId.value = redPacketId
  rpDetailVisible.value = true
}

async function handleLoadMore() {
  const el = msgScrollRef.value
  const prevHeight = el?.scrollHeight || 0
  await loadMore()
  nextTick(() => {
    if (el) {
      el.scrollTop = el.scrollHeight - prevHeight
    }
  })
}

async function handleSummary() {
  if (!session.value) return
  summarizing.value = true
  try {
    const summary = await chatStore.summarizeSession(session.value.sessionId, 24)
    await ElMessageBox.alert(summary || '近 24 小时暂无聊天消息', 'AI 会话总结（近24小时）', {
      confirmButtonText: '知道了'
    })
  } catch {
    // 拦截器已提示错误
  } finally {
    summarizing.value = false
  }
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.chat-window {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: $bg-chat;
}

.chat-header {
  height: 62px;
  padding: 0 20px;
  background: $bg-white;
  border-bottom: 1px solid $border-light;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-shrink: 0;

  .header-left {
    display: flex;
    align-items: center;
    gap: 12px;
    min-width: 0;
  }

  .ai-avatar {
    background: linear-gradient(135deg, #6366f1, #3b82f6);
    color: #fff;
    font-weight: 700;
  }

  .group-avatar {
    background: linear-gradient(135deg, #10b981, #059669);
    color: #fff;
  }

  .header-title {
    font-size: 15.5px;
    font-weight: 600;
    color: $text-primary;
    display: flex;
    align-items: center;
    gap: 8px;
  }

  .header-sub {
    font-size: 12px;
    color: $text-muted;
    margin-top: 2px;

    .ws-indicator.connected {
      color: $brand-success;
    }

    .ws-indicator.disconnected,
    .ws-indicator.reconnecting {
      color: $brand-warning;
    }
  }
}

.message-viewport {
  flex: 1;
  overflow-y: auto;
  padding: 16px 20px;
}

.load-more-wrap {
  text-align: center;
  margin-bottom: 10px;
}

.empty-messages {
  padding-top: 80px;
}

.no-session {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  background: $bg-chat;
}
</style>
