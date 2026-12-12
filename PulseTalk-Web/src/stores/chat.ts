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
  createClientMessageId,
  formatMessagePreview,
  parseTimestamp
} from '@/utils/format'
import { useFriendStore } from '@/stores/friend'
import { useUserStore } from '@/stores/user'
import { useWebSocketStore } from '@/stores/websocket'

export const useChatStore = defineStore('chat', () => {
  const sessions = ref<ChatSession[]>([])
  const activeSessionId = ref<string>('')
  const messagesMap = ref<Record<string, ChatMessage[]>>({})
  const hasMoreMap = ref<Record<string, boolean>>({})
  const imageRequests = ref<Record<string, string>>({})
  const imageTimers = new Map<string, number>()

  function finishImageRequest(sessionId: string) {
    window.clearTimeout(imageTimers.get(sessionId))
    imageTimers.delete(sessionId)
    delete imageRequests.value[sessionId]
  }

  function trackImageRequest(sessionId: string, clientId: string) {
    finishImageRequest(sessionId)
    imageRequests.value[sessionId] = clientId
    imageTimers.set(sessionId, window.setTimeout(() => finishImageRequest(sessionId), 130_000))
  }

  const loadingSessions = ref(false)
  const loadingMessages = ref(false)
  const loadingMore = ref(false)
  const historyCursors: Record<string, Pick<HistoryMessageRequest, 'beforeTime' | 'beforeMessageId'>> = {}

  // 会话切换竞态防护令牌
  let activeFetchSeq = 0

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
    return {
      ...raw,
      sessionId,
      senderId,
      messageId,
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

    // 2 秒窗口内的消息优先按单调递增的 Snowflake messageId 排序，规避秒级截断/MySQL 四舍五入误差
    if (
      a.messageId &&
      b.messageId &&
      a.messageId !== b.messageId &&
      Math.abs(a.timestamp - b.timestamp) <= 2000
    ) {
      if (a.messageId.length !== b.messageId.length) {
        return a.messageId.length - b.messageId.length
      }
      return a.messageId.localeCompare(b.messageId)
    }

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

    loadingSessions.value = true
    try {
      const [friendList, sessionIds] = await Promise.all([
        friendStore.fetchFriends(),
        getUserSessionIds(uid).catch(() => [] as string[])
      ])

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
              unreadCount: prev.unreadCount
            }
          : s
      })

      // 并行拉取各会话最新一条历史消息以填充会话摘要
      await Promise.all(
        sessions.value.map(async (s) => {
          try {
            const latest = await getHistoryMessages({
              sessionId: s.sessionId,
              beforeTime: Date.now() + 60000,
              limit: 1
            })
            if (latest && latest.length > 0) {
              const msg = normalizeMessage(latest[0])
              s.lastMessage = formatMessagePreview(
                msg.type,
                msg.body?.content || '',
                msg.body?.redPacketWrapperText
              )
              s.lastMessageTime = msg.createdTime
              s.lastTimestamp = msg.timestamp
            }
          } catch {
            // 忽略历史消息拉取失败
          }
        })
      )

      // 若本次登录带回 offlineTime，拉取离线期间未读消息
      const offlineTime = userStore.userInfo?.offlineTime
      if (offlineTime) {
        try {
          const offlineMap = await getOfflineMessages({ userId: uid, offlineTime })
          Object.entries(offlineMap || {}).forEach(([sid, list]) => {
            if (!list || list.length === 0) return
            const session = sessions.value.find((s) => s.sessionId === sid)
            list.forEach((raw) => {
              const normalized = normalizeMessage(raw)
              upsertMessageIntoList(sid, normalized)
            })
            const newest = normalizeMessage(list[list.length - 1])
            if (session) {
              session.lastMessage = formatMessagePreview(
                newest.type,
                newest.body?.content || '',
                newest.body?.redPacketWrapperText
              )
              session.lastMessageTime = newest.createdTime
              session.lastTimestamp = newest.timestamp
              if (activeSessionId.value !== sid) {
                session.unreadCount += list.length
              }
            }
          })
        } catch {
          // 离线拉取失败不阻塞会话加载
        }
      }

      sortSessions()

      if (!activeSessionId.value && sessions.value.length > 0) {
        await selectSession(sessions.value[0].sessionId)
      }
    } finally {
      loadingSessions.value = false
    }
  }

  async function selectSession(sessionId: string): Promise<void> {
    if (!sessionId) return
    activeSessionId.value = sessionId
    const target = sessions.value.find((s) => s.sessionId === sessionId)
    if (target) {
      target.unreadCount = 0
      // 如果群聊没有成员名称缓存，按需拉取
      if (target.sessionType === SessionType.GROUP && !target.memberMap) {
        getSessionNicknames(sessionId)
          .then((map) => {
            target.memberMap = map
          })
          .catch(() => {})
      }
    }

    const seq = ++activeFetchSeq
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
      // 保留当前已有的失败乐观消息
      const existingFailed = (messagesMap.value[sessionId] || []).filter(
        (m) => m.sendStatus === 'failed' || m.sendStatus === 'sending'
      )
      messagesMap.value = {
        ...messagesMap.value,
        [sessionId]: list
      }
      existingFailed.forEach((m) => upsertMessageIntoList(sessionId, m))
      rememberHistoryCursor(sessionId, rawList || [])
      hasMoreMap.value = {
        ...hasMoreMap.value,
        [sessionId]: (rawList || []).length >= 20
      }

      if (list.length > 0 && target) {
        const last = list[list.length - 1]
        target.lastMessage = formatMessagePreview(
          last.type,
          last.body?.content || '',
          last.body?.redPacketWrapperText
        )
        target.lastMessageTime = last.createdTime
        target.lastTimestamp = last.timestamp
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
    caption?: string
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
        replyId: replyId ?? null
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
      localKey: clientMessageId,
      timestamp: now,
      sendStatus: 'sending',
      rawPayload: payload
    }

    upsertMessageIntoList(session.sessionId, optimistic)

    const ok = wsStore.sendJson(payload)
    if (!ok) {
      optimistic.sendStatus = 'failed'
      upsertMessageIntoList(session.sessionId, optimistic)
      return false
    }

    // AI 会话中后端只回推 AI 回复，不回推用户提问，因此本地发送成功后即标记为 sent
    if (session.sessionType === SessionType.ROBOT) {
      optimistic.sendStatus = 'sent'
      upsertMessageIntoList(session.sessionId, optimistic)
    }

    if (session.sessionType === SessionType.ROBOT && type === MessageType.IMAGE) {
      trackImageRequest(session.sessionId, clientMessageId)
    }
    session.lastMessage = formatMessagePreview(type, content)
    session.lastMessageTime = '刚刚'
    session.lastTimestamp = now
    sortSessions()
    return true
  }

  function retryMessage(msg: ChatMessage): boolean {
    const current = messagesMap.value[msg.sessionId]?.find((item) => item.localKey === msg.localKey)
    if (current?.sendStatus !== 'failed' || !current.rawPayload) return false
    const wsStore = useWebSocketStore()
    const ok = wsStore.sendJson(current.rawPayload)
    const session = sessions.value.find((s) => s.sessionId === msg.sessionId)
    const updated: ChatMessage = {
      ...current,
      sendStatus: ok ? (session?.sessionType === SessionType.ROBOT ? 'sent' : 'sending') : 'failed'
    }
    if (ok && session?.sessionType === SessionType.ROBOT && msg.type === MessageType.IMAGE && msg.clientMessageId) {
      trackImageRequest(msg.sessionId, msg.clientMessageId)
    }
    upsertMessageIntoList(msg.sessionId, updated)
    return ok
  }

  async function sendImageMessage(session: ChatSession, file: File, caption?: string): Promise<boolean> {
    const uid = useUserStore().userId
    if (!uid) return false
    const rawName = (file.name || 'image.png').replace(/[/\\\x00-\x1f\x7f]+/g, '_').trim() || 'image.png'
    const safeName = `chat_${uid}_${Date.now()}_${rawName}`
    const { uploadUrl, downloadUrl } = await getUploadUrl(safeName)
    await uploadFileToMinio(uploadUrl, file)
    return sendChatMessage(session, MessageType.IMAGE, downloadUrl, null,
      session.sessionType === SessionType.ROBOT ? caption?.trim() || undefined : undefined)
  }

  async function sendRedPacketMessage(
    session: ChatSession,
    body: RedPacketBody
  ): Promise<void> {
    const uid = useUserStore().userId
    if (!uid) throw new Error('用户未登录')
    if (session.sessionType === SessionType.ROBOT) {
      throw new Error('AI 会话不支持发送红包')
    }
    const clientMessageId = createClientMessageId('rp')
    await sendRedPacket({
      sessionId: session.sessionId,
      receiverId: session.sessionType === SessionType.SINGLE ? session.peerUserId : undefined,
      senderId: uid,
      type: MessageType.RED_PACKET,
      sessionType: session.sessionType,
      body,
      clientMessageId
    })
  }

  async function summarizeSession(sessionId: string, hours = 24): Promise<string> {
    const uid = useUserStore().userId
    if (!uid) throw new Error('用户未登录')
    return getSessionSummary({ sessionId, senderId: uid, hours })
  }

  function handleIncomingChatMessage(raw: MessageResponse) {
    const normalized = normalizeMessage(raw)
    if (normalized.senderId === AI_ASSISTANT_ID && normalized.clientMessageId &&
        imageRequests.value[normalized.sessionId] === normalized.clientMessageId) {
      finishImageRequest(normalized.sessionId)
    }
    // 如果收到红包消息的 content 是 JSON 字符串，顺便提取展示字段
    if (normalized.type === MessageType.RED_PACKET && normalized.body?.content?.startsWith('{')) {
      try {
        const parsedBody = JSON.parse(normalized.body.content) as {
          redPacketId?: string
          redPacketWrapperText?: string
        }
        normalized.body = {
          ...normalized.body,
          redPacketId: normalized.body.redPacketId || parsedBody.redPacketId,
          redPacketWrapperText: normalized.body.redPacketWrapperText || parsedBody.redPacketWrapperText
        }
      } catch {
        // ignore
      }
    }

    upsertMessageIntoList(normalized.sessionId, normalized)

    const session = sessions.value.find((s) => s.sessionId === normalized.sessionId)
    if (session) {
      session.lastMessage = formatMessagePreview(
        normalized.type,
        normalized.body?.content || '',
        normalized.body?.redPacketWrapperText
      )
      session.lastMessageTime = normalized.createdTime
      session.lastTimestamp = normalized.timestamp
      if (activeSessionId.value !== normalized.sessionId && normalized.senderId !== useUserStore().userId) {
        session.unreadCount += 1
      }
      sortSessions()
    } else {
      // 收到未知会话的新消息时重新拉取一次会话列表
      initSessions().catch(() => {})
    }
  }

  function handleIncomingSystemNotification(notice: SystemNotificationMessage) {
    const friendStore = useFriendStore()
    if (notice.type === MessageType.SYSTEM_NEW_APPLY) {
      friendStore.fetchUnreadCount()
      friendStore.fetchApplications()
    } else if (
      notice.type === MessageType.SYSTEM_NEW_SESSION &&
      notice.sessionId
    ) {
      const body = notice.body || {}
      upsertSession({
        sessionId: notice.sessionId,
        sessionType: SessionType.SINGLE,
        name: String(body.sessionName || '新会话'),
        avatar: body.avatar ? String(body.avatar) : null,
        peerUserId: notice.senderId,
        lastMessage: '你们已成为好友，开始聊天吧',
        lastMessageTime: '刚刚',
        lastTimestamp: notice.timestamp || Date.now(),
        unreadCount: activeSessionId.value === notice.sessionId ? 0 : 1
      })
      friendStore.fetchFriends()
    } else if (
      notice.type === MessageType.SYSTEM_NEW_GROUP_SESSION &&
      notice.sessionId
    ) {
      const body = notice.body || {}
      upsertSession({
        sessionId: notice.sessionId,
        sessionType: SessionType.GROUP,
        name: String(body.sessionName || '新群聊'),
        avatar: body.avatar ? String(body.avatar) : null,
        lastMessage: '你已被邀请加入群聊',
        lastMessageTime: '刚刚',
        lastTimestamp: notice.timestamp || Date.now(),
        unreadCount: activeSessionId.value === notice.sessionId ? 0 : 1
      })
    }
  }

  function reset() {
    imageTimers.forEach((_, id) => finishImageRequest(id))
    sessions.value = []
    activeSessionId.value = ''
    messagesMap.value = {}
    hasMoreMap.value = {}
    Object.keys(historyCursors).forEach((sessionId) => delete historyCursors[sessionId])
    activeFetchSeq += 1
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
    handleIncomingSystemNotification,
    upsertSession,
    reset
  }
})
