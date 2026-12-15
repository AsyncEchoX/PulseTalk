import { computed } from 'vue'
import { MessageType, type ChatMessage } from '@/types/message'
import type { ChatSession } from '@/types/session'
import { useChatStore } from '@/stores/chat'

export function useMessage() {
  const chatStore = useChatStore()

  const currentSession = computed(() => chatStore.activeSession)
  const messages = computed(() => chatStore.activeMessages)
  const loading = computed(() => chatStore.loadingMessages)
  const loadingMore = computed(() => chatStore.loadingMore)
  const hasMore = computed(() => {
    const sid = chatStore.activeSessionId
    return sid ? Boolean(chatStore.hasMoreMap[sid]) : false
  })

  function sendText(session: ChatSession, text: string, reply?: ChatMessage): boolean {
    const trimmed = text.trim()
    if (!trimmed) return false
    return chatStore.sendChatMessage(session, MessageType.TEXT, trimmed, reply?.messageId, undefined, reply)
  }

  function sendEmoji(session: ChatSession, emoji: string): boolean {
    return chatStore.sendChatMessage(session, MessageType.EMOJI, emoji)
  }

  return {
    currentSession,
    messages,
    loading,
    loadingMore,
    hasMore,
    sendText,
    sendEmoji,
    sendImage: chatStore.sendImageMessage,
    sendRedPacket: chatStore.sendRedPacketMessage,
    retryMessage: chatStore.retryMessage,
    loadMore: () =>
      chatStore.activeSessionId ? chatStore.loadMoreHistory(chatStore.activeSessionId) : Promise.resolve(0)
  }
}
