import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import {
  getHistoryMessages,
  getOfflineMessages,
  getSessionNicknames,
  getSessionReceivers,
  getSessionSummary,
  getUploadUrl,
  getUserSessionIds,
  sendRedPacket,
  uploadFileToMinio
} from '@/api'
import { AI_ASSISTANT_ID } from '@/config/demoAccounts'
import {
  MessageType,
  type ChatMessage,
  type HistoryMessageRequest,
  type MessageRequestPayload,
  type MessageResponse,
  type SystemNotificationMessage
} from '@/types/message'
import type { RedPacketBody } from '@/types/redPacket'
import { SessionType, type ChatSession } from '@/types/session'
import {
  assistantPreview,
  createClientMessageId,
  formatMessagePreview,
  parseTimestamp
} from '@/utils/format'
import { parseBigIntJson } from '@/utils/json'
import { useDelivery } from '@/composables/useDelivery'
import { useAssistant } from '@/composables/useAssistant'
import { clearMediaUrlCache } from '@/composables/useMediaUrl'
import { dropPending, savePending } from '@/utils/pending'
import type { ControlFrame } from '@/api/conversation'
import { useFriendStore } from '@/stores/friend'
import { useUserStore } from '@/stores/user'
import { useWebSocketStore } from '@/stores/websocket'

export const useChatStore = defineStore('chat', () => {
  const sessions = ref<ChatSession[]>([])
  const activeSessionId = ref<string>('')
  const messagesMap = ref<Record<string, ChatMessage[]>>({})
  const hasMoreMap = ref<Record<string, boolean>>({})
  const imageRequests = ref<Record<string, string>>({})
  const imageRequestTimes = new Map<string, number>()
  const imageTimers = new Map<string, number>()
  const sendingTimers = new Map<string, number>()

  const assistant = useAssistant(activeSessionId, handleIncomingChatMessage, finishImageRequest)
  const recalledIds = ref<Record<string, boolean>>({})
  const delivery = useDelivery({
    sessions, activeSessionId, messages: messagesMap, upsert: upsertMessageIntoList, incoming: handleIncomingChatMessage,
    clearTimer: clearSendingTimer, restartTimer: trackSendingTimeout,
    baseline: (sid, rows) => {
      const session = sessions.value.find((s) => s.sessionId === sid)
      if (!session || !rows.length) return
      updatePreview(session, normalizeMessage(rows[0]))
      if (activeSessionId.value === sid) {
        for (const row of rows) upsertMessageIntoList(sid, normalizeMessage(row))
      }
    },
    snapshot: (sid, rows) => {
      const pending = (messagesMap.value[sid] || []).filter((m) => !m.messageId)
      messagesMap.value[sid] = rows.map(normalizeMessage).sort(compareMessages)
      for (const msg of pending) {
        const found = rows.some((row) => msg.clientMessageId && row.clientMessageId === msg.clientMessageId &&
          String(row.senderId) === msg.senderId)
        if (found) {
          clearSendingTimer(msg.clientMessageId)
          dropPending(msg.senderId, msg.clientMessageId)
        } else upsertMessageIntoList(sid, msg)
      }
      rememberHistoryCursor(sid, rows)
      hasMoreMap.value[sid] = rows.length >= 30
      const session = sessions.value.find((s) => s.sessionId === sid)
      if (session && rows.length) updatePreview(session, normalizeMessage(rows[0]))
    },
    removed: (sid) => {
      assistant.forget(sid)
      delete hasMoreMap.value[sid]
      delete historyCursors[sid]
      delete messagesMap.value[sid]
      sessions.value = sessions.value.filter((s) => s.sessionId !== sid)
      if (activeSessionId.value === sid) activeSessionId.value = ''
      clearMediaUrlCache()
    }
  })
  function checkUpdates() {
    void delivery.sync()
    assistant.check()
  }
  function handleControl(frame: ControlFrame) {
    if (frame.event.startsWith('ai.')) assistant.frame(frame)
    else {
      if (frame.event === 'msg.rejected' && imageRequests.value[frame.sessionId] === frame.clientMessageId)
        finishImageRequest(frame.sessionId)
      delivery.handle(frame)
    }
  }

  function finishImageRequest(sessionId: string) {
    window.clearTimeout(imageTimers.get(sessionId))
    imageTimers.delete(sessionId)
    imageRequestTimes.delete(sessionId)
    delete imageRequests.value[sessionId]
  }

  function trackImageRequest(sessionId: string, clientId: string) {
    finishImageRequest(sessionId)
    imageRequests.value[sessionId] = clientId
    imageRequestTimes.set(sessionId, Date.now())
    imageTimers.set(sessionId, window.setTimeout(() => finishImageRequest(sessionId), 130_000))
  }

  function clearSendingTimer(clientMessageId?: string) {
    if (!clientMessageId) return
    const timer = sendingTimers.get(clientMessageId)
    if (timer !== undefined) {
      window.clearTimeout(timer)
      sendingTimers.delete(clientMessageId)
    }
  }

  function trackSendingTimeout(sessionId: string, clientMessageId?: string) {
    if (!clientMessageId) return
    clearSendingTimer(clientMessageId)
    const timer = window.setTimeout(() => {
      sendingTimers.delete(clientMessageId)
      const list = messagesMap.value[sessionId]
      if (!list) return
      const target = list.find((m) => m.clientMessageId === clientMessageId && (m.sendStatus === 'sending' || m.sendStatus === 'confirming'))
      if (target) {
        if (useWebSocketStore().reliable) {
          const final = target.sendStatus === 'confirming'
          upsertMessageIntoList(sessionId, { ...target, sendStatus: 'confirming' })
          void delivery.verify([target], final)
        } else upsertMessageIntoList(sessionId, { ...target, sendStatus: 'failed' })
      }
    }, useWebSocketStore().reliable ? 5000 : 15_000)
    sendingTimers.set(clientMessageId, timer)
  }

  function failPendingSendingMessages() {
    Object.entries(messagesMap.value).forEach(([sid, list]) => {
      let changed = false
      const updated = list.map((m) => {
        if (m.sendStatus === 'sending') {
          clearSendingTimer(m.clientMessageId)
          changed = true
          return { ...m, sendStatus: useWebSocketStore().reliable ? 'confirming' as const : 'failed' as const }
        }
        return m
      })
      if (changed) {
        messagesMap.value = { ...messagesMap.value, [sid]: updated }
      }
    })
  }

  const loadingSessions = ref(false)
  const loadingMessages = ref(false)
  const loadingMore = ref(false)
  const historyCursors: Record<string, Pick<HistoryMessageRequest, 'beforeTime' | 'beforeMessageId'>> = {}

  // 会话切换与列表初始化竞态防护令牌
  let activeFetchSeq = 0
  let sessionsInitSeq = 0

  const activeSession = computed(
    () => sessions.value.find((s) => s.sessionId === activeSessionId.value) || null
  )

  const activeMessages = computed<ChatMessage[]>(() => {
    if (!activeSessionId.value) return []
    return messagesMap.value[activeSessionId.value] || []
  })

  const totalUnreadCount = computed(() =>
    sessions.value.reduce((sum, s) => sum + (s.unreadCount || 0), 0)
  )

  function normalizeMessage(raw: MessageResponse): ChatMessage {
    const ts = parseTimestamp(raw.createdTime)
    const senderId = String(raw.senderId ?? '')
    const sessionId = String(raw.sessionId ?? '')
    const messageId = raw.messageId != null ? String(raw.messageId) : undefined
    const isAi = senderId === AI_ASSISTANT_ID
    const localKey = messageId || raw.clientMessageId || `${senderId}_${ts}_${Math.random()}`
    let body = raw.body || { content: '' }
    if (body.replyId != null) body = { ...body, replyId: String(body.replyId) }
    if (raw.recalled && messageId) recalledIds.value[messageId] = true
    if (messageId && recalledIds.value[messageId]) {
      raw = { ...raw, recalled: true, replyPreview: undefined }
      body = { content: '' }
    }
    if (body.replyId && recalledIds.value[body.replyId]) raw = { ...raw, replyPreview: '原消息已撤回' }
    if (
      raw.type === MessageType.RED_PACKET &&
      body?.content?.startsWith('{') &&
      (!body.redPacketId || !body.redPacketWrapperText)
    ) {
      try {
        const parsedBody = parseBigIntJson<{
          redPacketId?: string
          redPacketWrapperText?: string
        }>(body.content)
        body = {
          ...body,
          redPacketId: body.redPacketId || (parsedBody.redPacketId != null ? String(parsedBody.redPacketId) : undefined),
          redPacketWrapperText: body.redPacketWrapperText || parsedBody.redPacketWrapperText
        }
      } catch {
        // ignore malformed red packet JSON
      }
    }
    return {
      ...raw,
      sessionId,
      senderId,
      messageId,
      body,
      nickname: isAi ? '脉语AI助手' : raw.nickname,
      avatar: isAi ? '' : raw.avatar,
      localKey,
      timestamp: ts,
      sendStatus: 'sent'
    }
  }

  function compareMessages(a: ChatMessage, b: ChatMessage): number {
    const aIsAi = a.senderId === AI_ASSISTANT_ID
    const bIsAi = b.senderId === AI_ASSISTANT_ID

    // 同一条前端发起的请求及其 AI 实时回推共用 clientMessageId，始终确保提问在前、回复在后
    if (
      a.clientMessageId &&
      b.clientMessageId &&
      a.clientMessageId === b.clientMessageId &&
      aIsAi !== bIsAi
    ) {
      return aIsAi ? 1 : -1
    }

    // Match the server's (created_time, message_id) history cursor.
    if (a.timestamp !== b.timestamp) {
      return a.timestamp - b.timestamp
    }

    if (a.messageId && b.messageId && a.messageId !== b.messageId) {
      if (a.messageId.length !== b.messageId.length) {
        return a.messageId.length - b.messageId.length
      }
      return a.messageId.localeCompare(b.messageId)
    }

    if (aIsAi !== bIsAi) {
      return aIsAi ? 1 : -1
    }
    return 0
  }

  function updatePreview(session: ChatSession, msg: ChatMessage) {
    const prev = session.lastMessageId
    const id = msg.messageId
    const sameRequest = msg.clientMessageId && session.lastClientMessageId === msg.clientMessageId &&
      msg.senderId === useUserStore().userId
    if (!sameRequest && !(prev && prev === id)) {
      if (session.lastTimestamp > msg.timestamp) return
      if (session.lastTimestamp === msg.timestamp && id && prev &&
          (id.length < prev.length || (id.length === prev.length && id < prev))) return
    }
    session.lastMessage = msg.recalled ? '消息已撤回'
      : msg.senderId === AI_ASSISTANT_ID && msg.type === MessageType.TEXT
        ? assistantPreview(msg.body?.content || '')
        : formatMessagePreview(msg.type, msg.body?.content || '', msg.body?.redPacketWrapperText)
    session.lastMessageTime = msg.createdTime
    session.lastTimestamp = msg.timestamp
    session.lastMessageId = id
    session.lastClientMessageId = msg.clientMessageId
  }

  function sortSessions() {
    sessions.value.sort((a, b) => (b.lastTimestamp || 0) - (a.lastTimestamp || 0))
  }

  function upsertSession(session: ChatSession) {
    const idx = sessions.value.findIndex((s) => s.sessionId === session.sessionId)
    if (idx >= 0) {
      sessions.value[idx] = { ...sessions.value[idx], ...session }
    } else {
      sessions.value.push(session)
    }
    sortSessions()
  }

  function upsertMessageIntoList(sessionId: string, incoming: ChatMessage) {
    if (incoming.sendStatus === 'sent' && incoming.clientMessageId) {
      if (incoming.senderId === useUserStore().userId) {
        clearSendingTimer(incoming.clientMessageId)
        dropPending(incoming.senderId, incoming.clientMessageId)
        incoming.rawPayload = undefined
        incoming.localImage = undefined
        incoming.failure = undefined
      }
    }
    const list = messagesMap.value[sessionId] ? [...messagesMap.value[sessionId]] : []
    const existingIdx = list.findIndex(
      (m) =>
        (incoming.messageId && m.messageId === incoming.messageId) ||
        (incoming.clientMessageId &&
          m.clientMessageId &&
          m.clientMessageId === incoming.clientMessageId &&
          String(m.senderId) === String(incoming.senderId))
    )
    if (existingIdx >= 0) {
      const existing = list[existingIdx]
      if (existing.recalled || (existing.messageId && !incoming.messageId && existing.sendStatus === 'sent')) return
      list[existingIdx] = {
        ...existing,
        ...incoming,
        localKey: existing.localKey
      }
    } else {
      list.push(incoming)
    }
    list.sort(compareMessages)
    messagesMap.value = {
      ...messagesMap.value,
      [sessionId]: list
    }
  }

  function rememberHistoryCursor(sessionId: string, page: MessageResponse[]) {
    const oldest = page[page.length - 1]
    if (oldest) {
      historyCursors[sessionId] = {
        beforeTime: parseTimestamp(oldest.createdTime),
        beforeMessageId: oldest.messageId != null ? String(oldest.messageId) : undefined
      }
    }
  }

  async function initSessions(): Promise<void> {
    const userStore = useUserStore()
    const friendStore = useFriendStore()
    const uid = userStore.userId
    if (!uid) return

    const initSeq = ++sessionsInitSeq
    loadingSessions.value = true
    try {
      const [friendList, sessionIds] = await Promise.all([
        friendStore.fetchFriends(),
        getUserSessionIds(uid).catch(() => [] as string[])
      ])
      if (initSeq !== sessionsInitSeq) return

      const built: ChatSession[] = []
      const friendBySession = new Map<string, typeof friendList[number]>()

      for (const f of friendList) {
        if (f.sessionId) {
          friendBySession.set(f.sessionId, f)
          built.push({
            sessionId: f.sessionId,
            sessionType: SessionType.SINGLE,
            name: f.nickname || `用户 ${f.userId}`,
            avatar: f.avatar,
            peerUserId: f.userId,
            signature: f.signature,
            lastMessage: '暂无消息，打个招呼吧',
            lastMessageTime: '',
            lastTimestamp: 0,
            unreadCount: 0
          })
        }
      }

      // 识别 AI 会话与群聊会话
      const extraSessionIds = (sessionIds || []).map(String).filter((sid) => !friendBySession.has(sid))
      await Promise.all(
        extraSessionIds.map(async (sid) => {
          try {
            const [rawReceivers, nicknameMap] = await Promise.all([
              getSessionReceivers(sid).catch(() => [] as Array<string | number>),
              getSessionNicknames(sid).catch(() => ({} as Record<string, string>))
            ])
            const receivers = (rawReceivers || []).map(String)
            const isAi = receivers.includes(AI_ASSISTANT_ID)
            if (isAi) {
              built.push({
                sessionId: sid,
                sessionType: SessionType.ROBOT,
                name: nicknameMap[AI_ASSISTANT_ID] || '脉语 AI 助手',
                avatar: null,
                peerUserId: AI_ASSISTANT_ID,
                memberIds: receivers,
                memberMap: nicknameMap,
                lastMessage: '我是脉语 AI 助手，随时为你解答',
                lastMessageTime: '',
                lastTimestamp: 0,
                unreadCount: 0
              })
            } else if (receivers.length > 0) {
              const memberNames = Object.values(nicknameMap).filter(Boolean).slice(0, 3)
              built.push({
                sessionId: sid,
                sessionType: SessionType.GROUP,
                name: memberNames.length > 0 ? `群聊 (${memberNames.join('、')})` : `群聊 ${sid.slice(-4)}`,
                avatar: null,
                memberIds: receivers,
                memberMap: nicknameMap,
                lastMessage: `群成员 ${receivers.length} 人`,
                lastMessageTime: '',
                lastTimestamp: 0,
                unreadCount: 0
              })
            }
          } catch {
            // 忽略单个会话解析异常
          }
        })
      )
      if (initSeq !== sessionsInitSeq) return

      // 保留原有未读与预览状态
      const existingMap = new Map(sessions.value.map((s) => [s.sessionId, s]))
      sessions.value = built.map((s) => {
        const prev = existingMap.get(s.sessionId)
        return prev
          ? {
              ...s,
              lastMessage: prev.lastTimestamp ? prev.lastMessage : s.lastMessage,
              lastMessageTime: prev.lastMessageTime || s.lastMessageTime,
              lastTimestamp: prev.lastTimestamp || s.lastTimestamp,
              lastMessageId: prev.lastMessageId,
              lastClientMessageId: prev.lastClientMessageId,
              unreadCount: prev.unreadCount
            }
          : s
      })

      // 清理已被移除会话的残留状态与游标
      const validSessionSet = new Set(sessions.value.map((s) => s.sessionId))
      Object.keys(messagesMap.value).forEach((sid) => {
        if (!validSessionSet.has(sid)) {
          delivery.forget(sid)
          assistant.forget(sid)
          delete messagesMap.value[sid]
          delete hasMoreMap.value[sid]
          delete historyCursors[sid]
        }
      })
      if (activeSessionId.value && !validSessionSet.has(activeSessionId.value)) {
        activeSessionId.value = ''
      }

      await delivery.sync()
      if (initSeq !== sessionsInitSeq) return
      // Legacy clients or an unavailable sync endpoint still have a summary fallback.
      await Promise.all(
        sessions.value.filter((s) => !delivery.hasCursor(s.sessionId)).map(async (s) => {
          try {
            const latest = await getHistoryMessages({
              sessionId: s.sessionId,
              beforeTime: Date.now() + 60000,
              limit: 1
            })
            if (initSeq !== sessionsInitSeq) return
            if (latest && latest.length > 0) {
              const msg = normalizeMessage(latest[0])
              updatePreview(s, msg)
            }
          } catch {
            // 忽略历史消息拉取失败
          }
        })
      )
      if (initSeq !== sessionsInitSeq) return

      // 若本次登录带回 offlineTime，拉取离线期间未读消息并在完成后清除 offlineTime
      const offlineTime = userStore.userInfo?.offlineTime
      if (offlineTime) {
        try {
          const offlineMap = await getOfflineMessages({ userId: uid, offlineTime })
          if (initSeq !== sessionsInitSeq) return
          Object.entries(offlineMap || {}).forEach(([sid, list]) => {
            if (!list || list.length === 0) return
            const session = sessions.value.find((s) => s.sessionId === sid)
            const existingIds = new Set(
              (messagesMap.value[sid] || []).map((m) => m.messageId).filter(Boolean)
            )
            let newUnread = 0
            list.forEach((raw) => {
              const normalized = normalizeMessage(raw)
              if (
                normalized.senderId !== uid && !normalized.recalled &&
                (!normalized.messageId || !existingIds.has(normalized.messageId))
              ) {
                newUnread += 1
              }
              upsertMessageIntoList(sid, normalized)
            })
            const newest = normalizeMessage(list[list.length - 1])
            if (session) updatePreview(session, newest)
            if (session && activeSessionId.value !== sid && newUnread > 0) {
              session.unreadCount += newUnread
            }
          })
          userStore.clearOfflineTime()
        } catch {
          // 离线拉取失败不阻塞会话加载
        }
      }

      sortSessions()

      if (!activeSessionId.value && sessions.value.length > 0) {
        await selectSession(sessions.value[0].sessionId)
      }
    } finally {
      if (initSeq === sessionsInitSeq) {
        loadingSessions.value = false
      }
    }
  }

  async function selectSession(sessionId: string, preserveUnread = false): Promise<void> {
    if (!sessionId) return
    activeSessionId.value = sessionId
    const target = sessions.value.find((s) => s.sessionId === sessionId)
    if (target) {
      if (!preserveUnread) target.unreadCount = 0
      // 如果群聊没有成员名称缓存，按需拉取
      if (target.sessionType === SessionType.GROUP && !target.memberMap) {
        getSessionNicknames(sessionId)
          .then((map) => {
            target.memberMap = map
          })
          .catch(() => {})
      }
    }

    if (target?.sessionType === SessionType.ROBOT) void assistant.restore(sessionId)
    const seq = ++activeFetchSeq
    const fetchStartedAt = Date.now()
    loadingMessages.value = true
    try {
      const rawList = await getHistoryMessages({
        sessionId,
        beforeTime: Date.now() + 60000,
        limit: 20
      })
      if (seq !== activeFetchSeq || activeSessionId.value !== sessionId) {
        return
      }
      const list = (rawList || []).map(normalizeMessage).sort(compareMessages)
      const previous = messagesMap.value[sessionId] || []
      const preserved = previous.filter((m) => {
        if (m.clientMessageId && list.some((h) =>
          h.senderId === m.senderId && h.clientMessageId === m.clientMessageId)) {
          clearSendingTimer(m.clientMessageId)
          dropPending(m.senderId, m.clientMessageId)
          return false
        }
        if (m.sendStatus && m.sendStatus !== 'sent') return true
        // 保留拉取历史期间刚到达或刚发送的实时消息
        return m.timestamp >= fetchStartedAt - 2000
      })
      messagesMap.value = {
        ...messagesMap.value,
        [sessionId]: list
      }
      preserved.forEach((m) => upsertMessageIntoList(sessionId, m))
      rememberHistoryCursor(sessionId, rawList || [])
      hasMoreMap.value = {
        ...hasMoreMap.value,
        [sessionId]: (rawList || []).length >= 20
      }

      const trackedAt = imageRequestTimes.get(sessionId)
      if (trackedAt !== undefined) {
        const hasAiReply = (messagesMap.value[sessionId] || []).some(
          (m) => m.senderId === AI_ASSISTANT_ID && m.timestamp >= trackedAt - 1000
        )
        if (hasAiReply) {
          finishImageRequest(sessionId)
        }
      }

      const mergedList = messagesMap.value[sessionId] || list
      if (mergedList.length > 0 && target) {
        const last = mergedList[mergedList.length - 1]
        updatePreview(target, last)
      }
    } catch {
      // 错误提示已在拦截器中处理
    } finally {
      if (seq === activeFetchSeq) {
        loadingMessages.value = false
      }
    }
  }

  async function loadMoreHistory(sessionId: string): Promise<number> {
    const cursor = historyCursors[sessionId]
    if (!cursor || loadingMore.value || !hasMoreMap.value[sessionId]) return 0
    const seq = activeFetchSeq
    loadingMore.value = true
    try {
      const rawList = await getHistoryMessages({
        sessionId,
        ...cursor,
        limit: 20
      })
      if (seq !== activeFetchSeq || activeSessionId.value !== sessionId) return 0
      rememberHistoryCursor(sessionId, rawList || [])
      const list = (rawList || []).map(normalizeMessage)
      list.forEach((m) => upsertMessageIntoList(sessionId, m))
      hasMoreMap.value = {
        ...hasMoreMap.value,
        [sessionId]: (rawList || []).length >= 20
      }
      return list.length
    } finally {
      loadingMore.value = false
    }
  }

  function sendChatMessage(
    session: ChatSession,
    type: number,
    content: string,
    replyId?: string | null,
    caption?: string,
    reply?: ChatMessage,
    localImage?: File
  ): boolean {
    const userStore = useUserStore()
    const wsStore = useWebSocketStore()
    const uid = userStore.userId
    if (!uid) return false

    const clientMessageId = createClientMessageId('msg')
    const payload: MessageRequestPayload = {
      sessionId: session.sessionId,
      receiverId:
        session.sessionType === SessionType.SINGLE || session.sessionType === SessionType.ROBOT
          ? session.peerUserId
          : undefined,
      senderId: uid,
      type,
      sessionType: session.sessionType,
      body: {
        content,
        caption,
        replyId: replyId ?? null,
        imageContextMessageId: type === MessageType.TEXT && session.sessionType === SessionType.ROBOT &&
          assistant.selectedImage.value?.sessionId === session.sessionId ? assistant.selectedImage.value.messageId : undefined
      },
      clientMessageId
    }

    const now = Date.now()
    const optimistic: ChatMessage = {
      sessionId: session.sessionId,
      senderId: uid,
      type,
      sessionType: session.sessionType,
      createdTime: new Date(now).toISOString(),
      clientMessageId,
      nickname: userStore.userInfo?.nickname,
      avatar: userStore.userInfo?.avatar,
      body: payload.body,
      replyPreview: reply ? (reply.type === MessageType.IMAGE ? '[图片]' : reply.body.content.slice(0, 80)) : undefined,
      replySenderId: reply?.senderId,
      localKey: clientMessageId,
      timestamp: now,
      sendStatus: 'sending',
      localImage,
      rawPayload: payload
    }

    upsertMessageIntoList(session.sessionId, optimistic)

    if (wsStore.reliable) savePending(optimistic)
    const ok = wsStore.sendJson(payload)
    if (!ok) {
      optimistic.sendStatus = 'failed'
      upsertMessageIntoList(session.sessionId, optimistic)
      return false
    }

    // Legacy assistants only echo their answer. V2 always waits for the committed question.
    if (session.sessionType === SessionType.ROBOT && !wsStore.reliable) {
      optimistic.sendStatus = 'sent'
      upsertMessageIntoList(session.sessionId, optimistic)
    } else {
      trackSendingTimeout(session.sessionId, clientMessageId)
    }

    if (!wsStore.reliable && session.sessionType === SessionType.ROBOT && type === MessageType.IMAGE) {
      trackImageRequest(session.sessionId, clientMessageId)
    }
    session.lastMessage = formatMessagePreview(type, content)
    session.lastMessageTime = '刚刚'
    session.lastTimestamp = now
    session.lastMessageId = undefined
    session.lastClientMessageId = clientMessageId
    sortSessions()
    return true
  }

  function retryMessage(msg: ChatMessage): boolean {
    const current = messagesMap.value[msg.sessionId]?.find((item) => item.localKey === msg.localKey)
    if (current?.sendStatus !== 'failed' || !current.rawPayload) return false
    const wsStore = useWebSocketStore()
    if (current.retryable === false) return false
    if (wsStore.reliable) savePending(current)
    const ok = wsStore.sendJson(current.rawPayload)
    const session = sessions.value.find((s) => s.sessionId === msg.sessionId)
    const isRobot = session?.sessionType === SessionType.ROBOT && !wsStore.reliable
    const now = Date.now()
    const updated: ChatMessage = {
      ...current,
      failure: undefined,
      sendStatus: ok ? (isRobot ? 'sent' : 'sending') : 'failed',
      ...(ok && isRobot ? { timestamp: now, createdTime: new Date(now).toISOString() } : {})
    }
    if (ok && !isRobot) {
      trackSendingTimeout(msg.sessionId, current.clientMessageId)
    }
    if (ok && isRobot && msg.type === MessageType.IMAGE && msg.clientMessageId) {
      trackImageRequest(msg.sessionId, msg.clientMessageId)
    }
    upsertMessageIntoList(msg.sessionId, updated)
    if (ok && session) {
      session.lastMessage = formatMessagePreview(
        current.type,
        current.body?.content || '',
        current.body?.redPacketWrapperText
      )
      session.lastMessageTime = '刚刚'
      session.lastTimestamp = now
      session.lastMessageId = undefined
      session.lastClientMessageId = current.clientMessageId
      sortSessions()
    }
    return ok
  }

  async function sendImageMessage(session: ChatSession, file: File, caption?: string, reply?: ChatMessage): Promise<boolean> {
    const uid = useUserStore().userId
    if (!uid) return false
    const rawName = (file.name || 'image.png').replace(/[/\\\x00-\x1f\x7f]+/g, '_').trim() || 'image.png'
    const safeName = `chat_${uid}_${Date.now()}_${rawName}`
    const { uploadUrl, downloadUrl } = await getUploadUrl(safeName)
    await uploadFileToMinio(uploadUrl, file)
    return sendChatMessage(session, MessageType.IMAGE, downloadUrl, reply?.messageId,
      session.sessionType === SessionType.ROBOT ? caption?.trim() || undefined : undefined, reply, file)
  }

  async function sendRedPacketMessage(
    session: ChatSession,
    body: RedPacketBody
  ): Promise<void> {
    const userStore = useUserStore()
    const uid = userStore.userId
    if (!uid) throw new Error('用户未登录')
    if (session.sessionType === SessionType.ROBOT) {
      throw new Error('AI 会话不支持发送红包')
    }
    const clientMessageId = createClientMessageId('rp')
    const sent = await sendRedPacket({
      sessionId: session.sessionId,
      receiverId: session.sessionType === SessionType.SINGLE ? session.peerUserId : undefined,
      senderId: uid,
      type: MessageType.RED_PACKET,
      sessionType: session.sessionType,
      body,
      clientMessageId
    })
    const now = Date.now()
    const msgId = sent?.messageId != null ? String(sent.messageId) : undefined
    const rpId = sent?.redPacketId != null ? String(sent.redPacketId) : undefined
    upsertMessageIntoList(session.sessionId, {
      messageId: msgId,
      sessionId: session.sessionId,
      senderId: uid,
      type: MessageType.RED_PACKET,
      sessionType: session.sessionType,
      createdTime: new Date(now).toISOString(),
      clientMessageId,
      nickname: userStore.userInfo?.nickname,
      avatar: userStore.userInfo?.avatar,
      body: {
        content: '',
        redPacketId: rpId,
        redPacketWrapperText: body.redPacketWrapperText
      },
      localKey: msgId || clientMessageId,
      timestamp: now,
      sendStatus: 'sent'
    })
    session.lastMessage = formatMessagePreview(MessageType.RED_PACKET, '', body.redPacketWrapperText)
    session.lastMessageTime = '刚刚'
    session.lastTimestamp = now
    session.lastMessageId = msgId
    session.lastClientMessageId = clientMessageId
    sortSessions()
  }

  async function summarizeSession(sessionId: string, hours = 24): Promise<string> {
    const uid = useUserStore().userId
    if (!uid) throw new Error('用户未登录')
    return getSessionSummary({ sessionId, senderId: uid, hours })
  }

  function handleIncomingChatMessage(raw: MessageResponse) {
    const normalized = normalizeMessage(raw)
    const sid = normalized.sessionId
    const known = normalized.messageId && messagesMap.value[sid]?.some((m) => m.messageId === normalized.messageId)
    if (normalized.recalled && normalized.messageId) {
      clearMediaUrlCache()
      for (const m of messagesMap.value[sid] || []) {
        if (m.body?.replyId === normalized.messageId) m.replyPreview = '原消息已撤回'
      }
    } else if (useWebSocketStore().reliable) assistant.committed(normalized)
    if (normalized.senderId === AI_ASSISTANT_ID && normalized.clientMessageId &&
        imageRequests.value[normalized.sessionId] === normalized.clientMessageId) {
      finishImageRequest(normalized.sessionId)
    }

    upsertMessageIntoList(normalized.sessionId, normalized)

    const session = sessions.value.find((s) => s.sessionId === normalized.sessionId)
    if (session) {
      updatePreview(session, normalized)
      if (!known && !normalized.recalled && activeSessionId.value !== normalized.sessionId && normalized.senderId !== useUserStore().userId) {
        session.unreadCount += 1
      }
      sortSessions()
    } else {
      // 收到未知会话的新消息时重新拉取一次会话列表
      initSessions().catch(() => {})
    }
  }

  async function syncAfterReconnect(): Promise<void> {
    await initSessions()
    checkUpdates()
    if (activeSessionId.value) {
      await selectSession(activeSessionId.value)
    }
  }

  function handleIncomingSystemNotification(notice: SystemNotificationMessage) {
    const friendStore = useFriendStore()
    const sid = notice.sessionId != null ? String(notice.sessionId) : ''
    const senderId = notice.senderId != null ? String(notice.senderId) : undefined
    if (notice.type === MessageType.SYSTEM_NEW_APPLY) {
      friendStore.fetchUnreadCount()
      friendStore.fetchApplications()
    } else if (
      notice.type === MessageType.SYSTEM_NEW_SESSION &&
      sid
    ) {
      const body = notice.body || {}
      upsertSession({
        sessionId: sid,
        sessionType: SessionType.SINGLE,
        name: String(body.sessionName || '新会话'),
        avatar: body.avatar ? String(body.avatar) : null,
        peerUserId: senderId,
        lastMessage: '你们已成为好友，开始聊天吧',
        lastMessageTime: '刚刚',
        lastTimestamp: notice.timestamp || Date.now(),
        unreadCount: activeSessionId.value === sid ? 0 : 1
      })
      friendStore.fetchFriends()
    } else if (
      notice.type === MessageType.SYSTEM_NEW_GROUP_SESSION &&
      sid
    ) {
      const body = notice.body || {}
      upsertSession({
        sessionId: sid,
        sessionType: SessionType.GROUP,
        name: String(body.sessionName || '新群聊'),
        avatar: body.avatar ? String(body.avatar) : null,
        lastMessage: '你已被邀请加入群聊',
        lastMessageTime: '刚刚',
        lastTimestamp: notice.timestamp || Date.now(),
        unreadCount: activeSessionId.value === sid ? 0 : 1
      })
    }
  }

  function reset() {
    delivery.reset()
    assistant.reset()
    recalledIds.value = {}
    imageTimers.forEach((_, id) => finishImageRequest(id))
    sendingTimers.forEach((timer) => window.clearTimeout(timer))
    sendingTimers.clear()
    sessions.value = []
    activeSessionId.value = ''
    messagesMap.value = {}
    hasMoreMap.value = {}
    Object.keys(historyCursors).forEach((sessionId) => delete historyCursors[sessionId])
    activeFetchSeq += 1
    sessionsInitSeq += 1
  }

  return {
    sessions,
    activeSessionId,
    activeSession,
    activeMessages,
    messagesMap,
    imageRequests,
    hasMoreMap,
    loadingSessions,
    loadingMessages,
    loadingMore,
    totalUnreadCount,
    initSessions,
    selectSession,
    loadMoreHistory,
    sendChatMessage,
    retryMessage,
    sendImageMessage,
    sendRedPacketMessage,
    summarizeSession,
    handleIncomingChatMessage,
    handleControl,
    checkUpdates,
    recalledIds,
    aiRuns: assistant.current,
    aiAction: assistant.action,
    selectedImage: assistant.selectedImage,
    selectImage: assistant.selectImage,
    normalizeMessage,
    handleIncomingSystemNotification,
    syncAfterReconnect,
    failPendingSendingMessages,
    upsertSession,
    reset
  }
})
