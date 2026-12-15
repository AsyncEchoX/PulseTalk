<template>
  <div class="chat-window detail-pane">
    <template v-if="session">
      <header class="chat-header">
        <div class="header-left">
          <el-button class="back-btn" :icon="ArrowLeft" aria-label="返回会话列表" text circle @click="emit('back')" />
          <ChatAvatar
            :size="42"
            :name="session.name"
            :src="session.avatar"
            :is-ai="session.sessionType === SessionType.ROBOT"
            :is-group="session.sessionType === SessionType.GROUP"
          />
          <div class="header-meta">
            <div class="header-title">
              <span :title="session.name">{{ session.name }}</span>
              <el-tag v-if="session.sessionType === SessionType.ROBOT" size="small" type="primary">
                智能助手
              </el-tag>
              <el-tag v-else-if="session.sessionType === SessionType.GROUP" size="small" type="success">
                群聊
              </el-tag>
            </div>
            <div class="header-sub">
              <span class="ws-indicator" :class="wsStore.status">
                {{ wsStore.isConnected ? '实时连接正常' : wsStore.status === 'disconnected' ? '未连接' : '连接中…' }}
              </span>
              <span v-if="session.signature"> · {{ session.signature }}</span>
            </div>
          </div>
        </div>

        <div class="header-actions">
          <el-button
            v-if="session.sessionType !== SessionType.ROBOT"
            :icon="MagicStick"
            plain
            :loading="summarizing"
            @click="handleSummary"
          >
            AI 总结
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

        <div ref="messageListRef">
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
            @retry="handleRetry"
            @open-red-packet="openRedPacketDetail"
          />
        </div>
      </div>

      <MessageInput
        :key="session.sessionId"
        :analyzing="Boolean(chatStore.imageRequests[session.sessionId])"
        :is-ai-session="session.sessionType === SessionType.ROBOT"
        :uploading-image="uploadingImage"
        :ws-connected="wsStore.isConnected"
        @send-text="handleSendText"
        :send-image="handleSendImage"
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

    <div v-else v-loading="chatStore.loadingSessions" class="no-session">
      <template v-if="!chatStore.loadingSessions">
        <img src="/pulse.svg" alt="" width="66" height="66" />
        <h2>脉语 PulseTalk</h2>
        <span>选择一个会话开始聊天</span>
        <el-button class="back-btn" @click="emit('back')">返回会话列表</el-button>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
import ChatAvatar from './ChatAvatar.vue'
import { ArrowLeft, MagicStick } from '@element-plus/icons-vue'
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
import type { ChatMessage } from '@/types/message'
import type { RedPacketBody } from '@/types/redPacket'
import { SessionType } from '@/types/session'
import { shouldShowTimeDivider } from '@/utils/format'

const emit = defineEmits<{ back: [] }>()
const uploadingImage = ref(false)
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

const messageListRef = ref<HTMLElement>()
const msgScrollRef = ref<HTMLElement>()
const summarizing = ref(false)
const rpSendVisible = ref(false)
const rpDetailVisible = ref(false)
const activeRedPacketId = ref('')
let pinned = true
let loadingOlder = false

function scrollToBottom() {
  nextTick(() => {
    const el = msgScrollRef.value
    if (el) {
      el.scrollTop = el.scrollHeight
    }
  })
}

watch(
  () => session.value?.sessionId,
  () => {
    pinned = true
    scrollToBottom()
  },
  { flush: 'post' }
)

watch(
  () => messages.value.length,
  () => {
    if (!loadingOlder && pinned) {
      scrollToBottom()
    }
  },
  { flush: 'post' }
)

// 图片加载或移动端切换面板会改变高度。仅在用户位于底部时跟随最新消息。
watch(msgScrollRef, (el, _, onCleanup) => {
  if (!el) return
  const updatePosition = () => {
    pinned = el.scrollHeight - el.clientHeight - el.scrollTop < 48
  }
  const observer = new ResizeObserver(() => {
    if (!loadingOlder && pinned && el.clientHeight) scrollToBottom()
  })
  observer.observe(el)
  if (messageListRef.value) observer.observe(messageListRef.value)
  el.addEventListener('scroll', updatePosition)
  onCleanup(() => {
    observer.disconnect()
    el.removeEventListener('scroll', updatePosition)
  })
})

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

async function handleSendImage(file: File, caption?: string) {
  if (!session.value) return false
  uploadingImage.value = true
  try {
    const ok = await sendImage(session.value, file, caption)
    if (!ok) {
      ElMessage.error('图片消息推送失败，请检查 WebSocket 连接')
    }
    return true // WebSocket 失败时，消息气泡已提供重试入口
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '图片上传失败')
    return false
  } finally {
    uploadingImage.value = false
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

function handleRetry(msg: ChatMessage) {
  const ok = retryMessage(msg)
  if (!ok) {
    ElMessage.error('消息重发失败，请检查 WebSocket 连接')
  }
}

async function handleLoadMore() {
  const el = msgScrollRef.value
  const prevHeight = el?.scrollHeight || 0
  loadingOlder = true
  try {
    await loadMore()
    await nextTick()
    if (el) {
      el.scrollTop = el.scrollHeight - prevHeight
      pinned = el.scrollHeight - el.clientHeight - el.scrollTop < 48
    }
  } finally {
    loadingOlder = false
  }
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
  display: flex;
  flex-direction: column;
  background: $bg-chat;
  --gutter: clamp(18px, 2.5vw, 42px);
}
.chat-header {
  min-height: 76px;
  padding: 0 var(--gutter);
  background: $bg-white;
  border-bottom: 1px solid $border-light;
  justify-content: space-between;
  flex: none;
}
.chat-header, .header-left, .header-title {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.header-meta { min-width: 0; }
.header-title {
  font-size: 17px;
  font-weight: 600;
  gap: 8px;
  > span:first-child { @include truncate; }
}
.header-sub {
  @include truncate;
  color: $text-muted;
  font-size: 12px;
  margin-top: 2px;
}
.ws-indicator {
  &::before {
    content: '';
    display: inline-block;
    border-radius: 50%;
    width: 7px;
    height: 7px;
    margin: 0 6px 1px 0;
    background: $brand-warning;
  }
  &.connected::before { background: #1bb583; }
  &.disconnected::before { background: $brand-danger; }
}
.message-viewport {
  flex: 1;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 14px var(--gutter) 8px;
}
.load-more-wrap { text-align: center; margin: 0 0 12px; }
.empty-messages, .no-session {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  color: $text-muted;
  gap: 10px;
  h2 { margin: 0; color: $text-primary; font-size: 20px; }
}
.no-session { flex: 1; }
.empty-messages { min-height: 80%; }
@media (max-width: $mobile) {
  .chat-window { --gutter: 12px; }
  .chat-header { min-height: 64px; padding-left: 4px; gap: 6px; }
  .header-title { font-size: 15px; }
  .header-left { gap: 7px; }
  .header-actions .el-button { padding-inline: 8px; font-size: 13px; }
}
</style>
