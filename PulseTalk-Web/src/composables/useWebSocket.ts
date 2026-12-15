import { computed } from 'vue'
import { useChatStore } from '@/stores/chat'
import { useWebSocketStore } from '@/stores/websocket'

let stopControl: (() => void) | null = null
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
    const control = wsStore.onControl(chatStore.handleControl)
    const check = () => {
      if (!document.hidden && wsStore.isConnected) chatStore.checkUpdates()
    }
    const interval = window.setInterval(check, 20_000)
    document.addEventListener('visibilitychange', check)
    stopControl = () => {
      control()
      window.clearInterval(interval)
      document.removeEventListener('visibilitychange', check)
    }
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
    stopControl?.()
    stopControl = null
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
