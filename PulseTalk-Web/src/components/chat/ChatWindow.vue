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
          <el-button text circle :icon="Search" title="搜索聊天记录" aria-label="搜索当前聊天记录" @click="emit('search', session.sessionId)" />
          <el-button
            v-if="session.sessionType !== SessionType.ROBOT"
            :icon="MagicStick"
            aria-label="AI 总结"
            plain
            :loading="summarizing"
            @click="handleSummary"
          >
            AI 总结
          </el-button>
        </div>
      </header>

      <div ref="msgScrollRef" v-loading="loading" class="message-viewport">
        <div v-if="history && history.hasBefore" class="load-more-wrap">
          <el-button link type="primary" :loading="loadingWindow" @click="extend(true)">加载更早消息</el-button>
        </div>
        <div v-if="!history && hasMore" class="load-more-wrap">
          <el-button link type="primary" :loading="loadingMore" @click="handleLoadMore">
            加载更早消息
          </el-button>
        </div>

        <div v-if="!loading && messages.length === 0" class="empty-messages">
          <el-empty description="暂无聊天记录，发一条消息吧" :image-size="76" />
        </div>

        <div ref="messageListRef">
          <template v-for="(msg, idx) in messages" :key="msg.localKey">
            <MessageBubble
              :message="msg"
              :recall-count="msg.recallCount"
              :expanded="expandedRecalls.has(msg.localKey)"
              @toggle-recalls="toggleRecalls(msg.localKey)"
              :class="{ highlighted: highlighted && highlighted === msg.messageId }"
              :quote-name="msg.replySenderId ? resolveSenderName(String(msg.replySenderId)) : undefined"
              @menu="openMenu" @locate="locate"
              :is-self="msg.senderId === userStore.userId"
              :compact="isCompact(idx)"
              :show-time-divider="shouldShowTimeDivider(messages[idx - 1]?.timestamp, msg.timestamp)"
              :show-sender-name="session.sessionType === SessionType.GROUP && msg.senderId !== userStore.userId"
              :sender-name="resolveSenderName(msg.senderId, msg.nickname)"
              :sender-avatar="resolveSenderAvatar(msg.senderId, msg.avatar)"
              @retry="handleRetry"
              @open-red-packet="openRedPacketDetail"
            />
            <RunBubble v-if="!history && msg.messageId && runByQuestion[msg.messageId]"
              :run="runByQuestion[msg.messageId]" />
          </template>
          <RunBubble v-for="run in waitingForQuestion" :key="run.runId" :run="run" />
          <div v-if="history?.hasAfter" class="load-more-wrap">
            <el-button link type="primary" :loading="loadingWindow" @click="extend(false)">加载更新消息</el-button>
          </div>
        </div>
      </div>
      <div v-if="history" class="history-toolbar">
        <el-button v-if="history.fromSearch" text :icon="ArrowLeft" @click="emit('results')">返回结果</el-button>
        <span v-else>正在浏览历史消息</span>
        <el-button text type="primary" :icon="Bottom" @click="latest">回到最新</el-button>
      </div>
      <MessageMenu v-if="menu" :msg="menu.msg" :anchor-x="menu.x" :anchor-y="menu.y" @action="action" @close="menu = undefined" />
      <ForwardDialog v-if="forwarding" :msg="forwarding" @close="forwarding = undefined" />

      <MessageInput
        ref="composer"
        :reply="reply"
        :reply-name="reply ? resolveSenderName(reply.senderId, reply.nickname) : ''"
        :image-context="chatStore.selectedImage"
        @clear-reply="reply = undefined"
        @clear-image-context="chatStore.selectImage()"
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
import { getContext, recallMessage } from '@/api/conversation'
import { copyText } from '@/utils/clipboard'
import MessageMenu, { type BubbleAction } from './MessageMenu.vue'
import ForwardDialog from './ForwardDialog.vue'
import RunBubble from './RunBubble.vue'
import ChatAvatar from './ChatAvatar.vue'
import { ArrowLeft, MagicStick, Bottom, Search } from '@element-plus/icons-vue'
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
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

const emit = defineEmits<{ back: []; search: [sessionId: string]; results: [] }>()
const composer = ref<InstanceType<typeof MessageInput>>()
const menu = ref<{ msg: ChatMessage; x: number; y: number }>()
const forwarding = ref<ChatMessage>()
const reply = ref<ChatMessage>()
const history = ref<{ rows: ChatMessage[]; hasBefore: boolean; hasAfter: boolean; fromSearch: boolean }>()
const highlighted = ref('')
const loadingWindow = ref(false)
let focusTimer: number | undefined
let navigation = 0
onBeforeUnmount(() => { navigation++; window.clearTimeout(focusTimer) })

const uploadingImage = ref(false)
const userStore = useUserStore()
const wsStore = useWebSocketStore()
const chatStore = useChatStore()
const {
  currentSession: session,
  messages: latestMessages,
  loading,
  loadingMore,
  hasMore,
  sendText,
  sendImage,
  sendRedPacket,
  retryMessage,
  loadMore
} = useMessage()

const expandedRecalls = ref(new Set<string>())
function toggleRecalls(key: string) {
  const expanded = expandedRecalls.value
  if (expanded.has(key)) expanded.delete(key)
  else expanded.add(key)
}
// 只折叠最新视图中的连续撤回，定位和翻页仍使用逐条历史记录。
type VisibleMessage = ChatMessage & { recallCount?: number }
const messages = computed<VisibleMessage[]>(() => {
  if (history.value) return history.value.rows
  const source = latestMessages.value
  const result: VisibleMessage[] = []
  for (let i = 0; i < source.length; i++) {
    const row = source[i]!
    if (!row.recalled) {
      result.push(row)
      continue
    }
    let end = i + 1
    while (source[end]?.recalled && source[end]!.senderId === row.senderId &&
      !shouldShowTimeDivider(row.timestamp, source[end]!.timestamp)) end++
    if (end === i + 1) result.push(row)
    else {
      result.push({ ...row, recallCount: end - i })
      if (expandedRecalls.value.has(row.localKey)) result.push(...source.slice(i + 1, end))
      i = end - 1
    }
  }
  return result
})
const runByQuestion = computed(() => Object.fromEntries(chatStore.aiRuns.map((run) => [run.runId, run])))
const waitingForQuestion = computed(() => {
  if (history.value) return []
  const ids = new Set(messages.value.map((m) => m.messageId))
  return chatStore.aiRuns.filter((run) => !ids.has(run.runId) && ['QUEUED', 'RUNNING'].includes(run.state))
})
const messageListRef = ref<HTMLElement>()
const msgScrollRef = ref<HTMLElement>()
const summarizing = ref(false)
const rpSendVisible = ref(false)
const rpDetailVisible = ref(false)
const activeRedPacketId = ref('')
let pinned = true
let previousTop = 0
let loadingOlder = false

function scrollToBottom() {
  nextTick(() => {
    const el = msgScrollRef.value
    if (el && pinned && !loadingOlder && !history.value) {
      el.scrollTop = el.scrollHeight
      previousTop = el.scrollTop
    }
  })
}

watch(
  () => session.value?.sessionId,
  () => {
    expandedRecalls.value.clear()
    menu.value = undefined
    forwarding.value = undefined
    reply.value = undefined
    history.value = undefined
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
watch([msgScrollRef, messageListRef], ([el, list], _, onCleanup) => {
  if (!el || !list) return
  previousTop = el.scrollTop
  const updatePosition = () => {
    if (history.value || loadingOlder) return
    const remaining = el.scrollHeight - el.clientHeight - el.scrollTop
    // An image can grow between setting scrollTop and the browser's scroll event.
    // Only moving upward should release the bottom-following position.
    if (remaining < 48) pinned = true
    else if (el.scrollTop < previousTop - 1) pinned = false
    previousTop = el.scrollTop
  }
  const observer = new ResizeObserver(() => {
    if (!loadingOlder && pinned && el.clientHeight) scrollToBottom()
  })
  observer.observe(el)
  observer.observe(list)
  el.addEventListener('scroll', updatePosition, { passive: true })
  onCleanup(() => {
    observer.disconnect()
    el.removeEventListener('scroll', updatePosition)
  })
}, { flush: 'post' })

function openMenu(msg: ChatMessage, x: number, y: number) {
  menu.value = { msg, x, y }
}

async function action(cmd: BubbleAction, msg: ChatMessage) {
  menu.value = undefined
  if (!msg.messageId || msg.recalled) return
  if (cmd === 'copy') return copyText(msg.type === 1 ? msg.body.caption || '' : msg.body.content)
  if (cmd === 'forward') forwarding.value = msg
  if (cmd === 'reply') reply.value = msg
  if (cmd === 'ask') {
    chatStore.selectImage(msg)
    await nextTick()
    composer.value?.focus()
  }
  if (cmd === 'recall') {
    try {
      await ElMessageBox.confirm('撤回后，会话中的原消息会被替换为撤回提示。', '撤回这条消息？', {
        confirmButtonText: '撤回', cancelButtonText: '取消', type: 'warning'
      })
      await recallMessage(msg.sessionId, msg.messageId)
      chatStore.handleIncomingChatMessage({ ...msg, recalled: true, body: { content: '' } })
      ElMessage.success('已撤回')
    } catch { /* cancellation or API error */ }
  }
}

watch(() => chatStore.recalledIds, (removed) => {
  if (reply.value?.messageId && removed[reply.value.messageId]) reply.value = undefined
  if (forwarding.value?.messageId && removed[forwarding.value.messageId]) forwarding.value = undefined
  if (menu.value?.msg.messageId && removed[menu.value.msg.messageId]) menu.value = undefined
  if (history.value) history.value.rows = history.value.rows.map((m) => {
    if (m.messageId && removed[m.messageId]) return { ...m, recalled: true, body: { content: '' } }
    if (m.body.replyId && removed[m.body.replyId]) return { ...m, replyPreview: '原消息已撤回' }
    return m
  })
}, { deep: true })

async function locate(id: string, sid = chatStore.activeSessionId, fromSearch = false) {
  const ticket = ++navigation
  const origin = chatStore.activeSessionId
  try {
    const page = await getContext(sid, id)
    if (ticket !== navigation || chatStore.activeSessionId !== origin) return
    if (sid !== chatStore.activeSessionId) await chatStore.selectSession(sid, true)
    await nextTick()
    if (ticket !== navigation || sid !== chatStore.activeSessionId) return
    pinned = false
    history.value = {
      rows: page.items.map(chatStore.normalizeMessage), hasBefore: page.hasBefore, hasAfter: page.hasAfter,
      fromSearch: fromSearch || !!history.value?.fromSearch
    }
    highlighted.value = String(id)
    window.clearTimeout(focusTimer)
    await nextTick()
    messageListRef.value?.querySelector('[data-message-id="' + CSS.escape(String(id)) + '"]')
      ?.scrollIntoView({ block: 'center', behavior: 'instant' })
    focusTimer = window.setTimeout(() => { highlighted.value = '' }, 2100)
  } catch { /* unavailable targets are reported by the interceptor */ }
}
defineExpose({ locate })

async function extend(earlier: boolean) {
  const page = history.value
  const el = msgScrollRef.value
  if (!page || !el || loadingWindow.value) return
  const anchor = earlier ? page.rows[0] : page.rows.at(-1)
  if (!anchor?.messageId) return
  loadingWindow.value = true
  try {
    const result = await getContext(anchor.sessionId, anchor.messageId, earlier ? 25 : 0, earlier ? 0 : 25)
    if (page !== history.value) return
    const fresh = result.items.filter((m) => String(m.messageId) !== anchor.messageId).map(chatStore.normalizeMessage)
    const height = el.scrollHeight
    if (earlier) {
      page.rows.unshift(...fresh)
      page.hasBefore = result.hasBefore
      await nextTick()
      el.scrollTop += el.scrollHeight - height
    } else {
      page.rows.push(...fresh)
      page.hasAfter = result.hasAfter
    }
  } catch { /* reported by interceptor */ }
  finally { loadingWindow.value = false }
}
function latest() {
  navigation++
  history.value = undefined
  if (session.value) session.value.unreadCount = 0
  pinned = true
  scrollToBottom()
}

function isCompact(idx: number): boolean {
  if (idx <= 0) return false
  const prev = messages.value[idx - 1]
  const curr = messages.value[idx]
  if (!prev || !curr || prev.recalled || curr.recalled) return false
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
  const ok = sendText(session.value, text, reply.value)
  reply.value = undefined
  latest()
  if (!ok) {
    ElMessage.warning('消息尚未发送，连接恢复后可在消息旁重试')
  }
}

async function handleSendImage(file: File, caption?: string) {
  if (!session.value || uploadingImage.value) return false
  uploadingImage.value = true
  try {
    const sid = session.value.sessionId
    const ok = await sendImage(session.value, file, caption, reply.value)
    if (sid === session.value?.sessionId) {
      reply.value = undefined
      latest()
    }
    if (!ok) {
      ElMessage.error('图片已上传，连接恢复后可在消息旁重试')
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
    ElMessage.warning('暂时无法重发，请稍后再试')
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
.header-actions { flex: none; display: flex; align-items: center; gap: 5px; .el-button + .el-button { margin-left: 0; } }
.history-toolbar {
  display: flex; align-items: center; justify-content: space-between;
  margin: 2px var(--gutter) 8px; color: $text-secondary; font-size: 13px;
  background: #e6f1ef; border-radius: 10px; padding: 3px 7px;
}
.highlighted { background: #d5eee7; border-radius: 12px; outline: 5px solid #d5eee7; }
.bubble-wrapper { transition: background .22s; }
@media (max-width: 460px) {
  .header-title .el-tag { display: none; }
  .header-actions .el-button.is-plain :deep(span) { display: none; }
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
  overflow-anchor: none;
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
