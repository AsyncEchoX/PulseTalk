import type { Ref } from 'vue'
import { receipts, syncChanges, type ControlFrame } from '@/api/conversation'
import { restorePending, dropPending, clearPending } from '@/utils/pending'
import type { ChatMessage, MessageResponse } from '@/types/message'
import type { ChatSession } from '@/types/session'
import { useUserStore } from '@/stores/user'
import { useWebSocketStore } from '@/stores/websocket'

interface StoreCallbacks {
  sessions: Ref<ChatSession[]>
  activeSessionId: Ref<string>
  baseline: (sid: string, rows: MessageResponse[]) => void
  messages: Ref<Record<string, ChatMessage[]>>
  upsert: (sid: string, msg: ChatMessage) => void
  incoming: (msg: MessageResponse) => void
  clearTimer: (key: string) => void
  restartTimer: (sid: string, key: string) => void
  snapshot: (sid: string, rows: MessageResponse[]) => void
  removed: (sid: string) => void
}

export function useDelivery(store: StoreCallbacks) {
  const cursors = new Map<string, string>()
  let owner = ''
  let running = false
  let again = false
  let epoch = 0
  let initialized = false

  function pending() {
    return Object.values(store.messages.value).flat().filter((m) =>
      m.clientMessageId && !m.messageId && m.senderId === owner && m.rawPayload && m.retryable !== false && m.sendStatus !== 'sent')
  }

  function match(sid: string, key: string) {
    return store.messages.value[sid]?.find((m) => m.clientMessageId === key && m.senderId === owner)
  }

  async function verify(list = pending(), final = false) {
    const version = epoch
    for (let i = 0; i < list.length; i += 50) {
      const items = list.slice(i, i + 50).map((m) => ({ sessionId: m.sessionId, clientMessageId: m.clientMessageId! }))
      const rows = await receipts(items).catch(() => [])
      if (epoch !== version) return
      for (const item of items) {
        const msg = match(item.sessionId, item.clientMessageId)
        if (!msg || msg.sendStatus === 'sent' || msg.retryable === false) continue
        const row = rows.find((r) => String(r.sessionId) === item.sessionId && r.clientMessageId === item.clientMessageId)
        if (row?.message) {
          store.incoming(row.message)
        } else if (final) {
          store.upsert(msg.sessionId, { ...msg, sendStatus: 'failed', failure: '暂未确认，可重试' })
        } else if (msg.sendStatus === 'confirming') {
          store.restartTimer(msg.sessionId, item.clientMessageId)
        }
      }
    }
  }

  function handle(event: ControlFrame) {
    const sid = String(event.sessionId)
    const key = event.clientMessageId
    if (event.event === 'server.hello') {
      void sync()
      return
    }
    if (key && (event.event === 'msg.ack' || event.event === 'msg.rejected')) {
      const msg = match(sid, key)
      if (!msg || msg.sendStatus === 'sent') return
      store.clearTimer(key)
      if (event.event === 'msg.ack') {
        store.upsert(sid, { ...msg, sendStatus: 'sent', messageId: String(event.messageId), rawPayload: undefined, failure: undefined })
      } else {
        if (!event.retryable) dropPending(owner, key)
        store.upsert(sid, { ...msg, sendStatus: 'failed', failure: event.reason, retryable: event.retryable })
      }
      return
    }
    if (!event.message) return
    if (event.seq != null) {
      const seq = BigInt(event.seq)
      const prior = cursors.get(sid)
      if (prior != null) {
        if (seq <= BigInt(prior)) return
        if (seq !== BigInt(prior) + 1n) { void sync(); return }
        cursors.set(sid, String(seq))
      }
    }
    store.incoming(event.message)
  }

  async function sync() {
    const uid = useUserStore().userId
    if (!uid || !useWebSocketStore().reliable || !store.sessions.value.length) return
    if (running) { again = true; return }
    const version = epoch
    running = true
    owner = uid
    try {
      if (!initialized) {
        const pendingRows = await restorePending(uid)
        if (epoch !== version) return
        for (const msg of pendingRows) {
          if (!msg.clientMessageId || match(msg.sessionId, msg.clientMessageId) ||
              !store.sessions.value.some((s) => s.sessionId === msg.sessionId)) continue
          store.upsert(msg.sessionId, { ...msg, sendStatus: 'confirming' })
        }
        initialized = true
      }
      await verify()
      if (epoch !== version) return
      const ids = store.sessions.value.map((s) => s.sessionId)
      for (let i = 0; i < ids.length; i += 50) {
        let batch = ids.slice(i, i + 50)
        while (batch.length) {
          const results = await syncChanges(batch.map((sessionId) => ({
            sessionId,
            afterSeq: cursors.get(sessionId),
            includeRecent: store.activeSessionId.value === sessionId
          })))
          if (epoch !== version) return
          batch = []
          for (const delta of results) {
            const sid = String(delta.sessionId)
            if (delta.status === 'REMOVED') {
              forget(sid)
              store.removed(sid)
              continue
            }
            if (delta.status === 'BASELINE') store.baseline(sid, delta.snapshot)
            if (delta.status === 'RESET') store.snapshot(sid, delta.snapshot)
            if (delta.status === 'BASELINE' || delta.status === 'RESET') cursors.set(sid, String(delta.nextSeq))
            for (const evt of delta.events) handle({ ...evt, sessionId: sid })
            if (delta.hasMore) batch.push(sid)
          }
        }
      }
    } catch {
      // Network recovery, visibility changes and the heartbeat trigger reconciliation again.
    } finally {
      if (epoch === version) {
        running = false
        if (again) { again = false; void sync() }
      }
    }
  }

  function reset() {
    clearPending(owner)
    cursors.clear()
    epoch++
    owner = ''
    initialized = false
    running = again = false
  }

  function forget(sid: string) {
    cursors.delete(sid)
    for (const msg of store.messages.value[sid] || []) {
      if (msg.senderId !== owner || !msg.clientMessageId || msg.messageId) continue
      store.clearTimer(msg.clientMessageId)
      dropPending(owner, msg.clientMessageId)
    }
  }

  return { handle, verify, sync, reset, forget, hasCursor: (sid: string) => cursors.has(sid) }
}
