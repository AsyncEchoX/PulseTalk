import { computed } from 'vue'
import { useChatStore } from '@/stores/chat'
import { useWebSocketStore } from '@/stores/websocket'

let stopChatSub: (() => void) | null = null
let stopNoticeSub: (() => void) | null = null
let stopReconnectSub: (() => void) | null = null
let stopDisconnectSub: (() => void) | null = null

/**
 * 在主布局挂载时初始化 WebSocket 连接与消息订阅，确保全局仅注册一次监听
 */
export function useWebSocket() {
  const wsStore = useWebSocketStore()
  const chatStore = useChatStore()

  function setup(nettyUri?: string | null) {
    teardownListeners()
    stopChatSub = wsStore.onChatMessage((msg) => {
      chatStore.handleIncomingChatMessage(msg)
    })
    stopNoticeSub = wsStore.onSystemNotification((notice) => {
      chatStore.handleIncomingSystemNotification(notice)
    })
    stopReconnectSub = wsStore.onReconnect(() => {
      void chatStore.syncAfterReconnect()
    })
    stopDisconnectSub = wsStore.onDisconnect(() => {
      chatStore.failPendingSendingMessages()
    })
    wsStore.connect(nettyUri)
  }

  function teardownListeners() {
    if (stopChatSub) {
      stopChatSub()
      stopChatSub = null
    }
    if (stopNoticeSub) {
      stopNoticeSub()
      stopNoticeSub = null
    }
    if (stopReconnectSub) {
      stopReconnectSub()
      stopReconnectSub = null
    }
    if (stopDisconnectSub) {
      stopDisconnectSub()
      stopDisconnectSub = null
    }
  }

  function disconnect() {
    teardownListeners()
    wsStore.disconnect()
  }

  return {
    status: computed(() => wsStore.status),
    isConnected: computed(() => wsStore.isConnected),
    lastError: computed(() => wsStore.lastError),
    connectedUrl: computed(() => wsStore.connectedUrl),
    setup,
    disconnect
  }
}
