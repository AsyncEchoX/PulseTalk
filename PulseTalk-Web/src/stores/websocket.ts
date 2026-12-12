import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import type { MessageRequestPayload, MessageResponse, SystemNotificationMessage } from '@/types/message'
import { MessageType } from '@/types/message'
import { getAccessToken } from '@/utils/auth'
import { parseBigIntJson } from '@/utils/json'
import { useUserStore } from '@/stores/user'

export type WsStatus = 'disconnected' | 'connecting' | 'connected' | 'reconnecting'

type ChatMessageHandler = (msg: MessageResponse) => void
type SystemNotificationHandler = (notice: SystemNotificationMessage) => void

export const useWebSocketStore = defineStore('websocket', () => {
  const status = ref<WsStatus>('disconnected')
  const lastError = ref<string>('')
  const connectedUrl = ref<string>('')
  const reconnectAttempt = ref<number>(0)

  let socket: WebSocket | null = null
  let heartbeatTimer: number | null = null
  let reconnectTimer: number | null = null
  let manualClose = false

  const chatListeners = new Set<ChatMessageHandler>()
  const notificationListeners = new Set<SystemNotificationHandler>()

  const isConnected = computed(() => status.value === 'connected')

  function buildWsUrl(rawUri?: string | null): string {
    const fallback = import.meta.env.VITE_WS_FALLBACK_URL || 'ws://127.0.0.1:19101/ws/netty'
    if (!rawUri) return fallback
    if (rawUri.startsWith('ws://') || rawUri.startsWith('wss://')) {
      return rawUri
    }
    const protocol = window.location.protocol === 'https:' ? 'wss://' : 'ws://'
    return `${protocol}${rawUri}`
  }

  function clearTimers() {
    if (heartbeatTimer !== null) {
      window.clearInterval(heartbeatTimer)
      heartbeatTimer = null
    }
    if (reconnectTimer !== null) {
      window.clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
  }

  function startHeartbeat() {
    if (heartbeatTimer !== null) {
      window.clearInterval(heartbeatTimer)
    }
    heartbeatTimer = window.setInterval(() => {
      if (socket && socket.readyState === WebSocket.OPEN) {
        socket.send('ping')
      }
    }, 25000)
  }

  function scheduleReconnect() {
    if (manualClose) return
    const token = getAccessToken()
    if (!token) return
    if (reconnectTimer !== null) return

    reconnectAttempt.value += 1
    const delay = Math.min(2000 * Math.pow(2, reconnectAttempt.value - 1), 30000)
    status.value = 'reconnecting'
    reconnectTimer = window.setTimeout(async () => {
      reconnectTimer = null
      const userStore = useUserStore()
      const freshUri = await userStore.getLatestNettyUri()
      connect(freshUri)
    }, delay)
  }

  function handleRawMessage(raw: string) {
    if (raw === 'pong') {
      return
    }
    let parsed: Record<string, unknown>
    try {
      parsed = parseBigIntJson<Record<string, unknown>>(raw)
    } catch {
      return
    }
    if (!parsed || typeof parsed !== 'object') return

    const msgType = Number(parsed.type)
    if (
      msgType === MessageType.SYSTEM_NEW_APPLY ||
      msgType === MessageType.SYSTEM_NEW_SESSION ||
      msgType === MessageType.SYSTEM_NEW_GROUP_SESSION ||
      msgType === MessageType.SYSTEM_GROUP_KICK
    ) {
      const notice = parsed as unknown as SystemNotificationMessage
      notificationListeners.forEach((fn) => fn(notice))
      return
    }

    const chatMsg = parsed as unknown as MessageResponse
    chatListeners.forEach((fn) => fn(chatMsg))
  }

  function connect(rawNettyUri?: string | null) {
    const token = getAccessToken()
    if (!token) {
      status.value = 'disconnected'
      return
    }

    if (socket && (socket.readyState === WebSocket.OPEN || socket.readyState === WebSocket.CONNECTING)) {
      return
    }

    manualClose = false
    clearTimers()
    const targetUrl = buildWsUrl(rawNettyUri || useUserStore().userInfo?.nettyUri)
    connectedUrl.value = targetUrl
    lastError.value = ''
    status.value = reconnectAttempt.value > 0 ? 'reconnecting' : 'connecting'

    try {
      // 通过 Sec-WebSocket-Protocol 传递 JWT，避免暴露在 URL 中
      const ws = new WebSocket(targetUrl, ['pulsetalk', `auth.${token}`])
      socket = ws

      ws.onopen = () => {
        if (socket !== ws) return
        status.value = 'connected'
        reconnectAttempt.value = 0
        lastError.value = ''
        startHeartbeat()
      }

      ws.onmessage = (event: MessageEvent) => {
        if (typeof event.data === 'string') {
          handleRawMessage(event.data)
        }
      }

      ws.onerror = () => {
        if (socket !== ws) return
        lastError.value = 'WebSocket 连接异常'
      }

      ws.onclose = (event: CloseEvent) => {
        if (socket !== ws) return
        socket = null
        clearTimers()
        if (manualClose) {
          status.value = 'disconnected'
          return
        }
        lastError.value = event.reason || `连接已断开 (code=${event.code})`
        status.value = 'disconnected'
        scheduleReconnect()
      }
    } catch (err) {
      lastError.value = err instanceof Error ? err.message : 'WebSocket 创建失败'
      status.value = 'disconnected'
      scheduleReconnect()
    }
  }

  function disconnect() {
    manualClose = true
    reconnectAttempt.value = 0
    clearTimers()
    if (socket) {
      try {
        socket.close(1000, 'client logout')
      } catch {
        // ignore
      }
      socket = null
    }
    status.value = 'disconnected'
  }

  function sendJson(payload: MessageRequestPayload): boolean {
    if (!socket || socket.readyState !== WebSocket.OPEN) {
      return false
    }
    socket.send(JSON.stringify(payload))
    return true
  }

  function onChatMessage(handler: ChatMessageHandler): () => void {
    chatListeners.add(handler)
    return () => {
      chatListeners.delete(handler)
    }
  }

  function onSystemNotification(handler: SystemNotificationHandler): () => void {
    notificationListeners.add(handler)
    return () => {
      notificationListeners.delete(handler)
    }
  }

  return {
    status,
    lastError,
    connectedUrl,
    reconnectAttempt,
    isConnected,
    connect,
    disconnect,
    sendJson,
    onChatMessage,
    onSystemNotification
  }
})
