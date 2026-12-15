import { toRaw } from 'vue'
import type { ChatMessage } from '@/types/message'

// Persist only the short-lived sender outbox, never history, credentials, signed URLs or image data.
let opening: Promise<IDBDatabase> | undefined
function database() {
  return opening ??= new Promise((resolve, reject) => {
    const request = indexedDB.open('pulsetalk-outbox', 1)
    request.onupgradeneeded = () => request.result.createObjectStore('pending')
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error)
  })
}

async function withStore<T>(fn: (s: IDBObjectStore) => IDBRequest<T>) {
  try {
    const db = await database()
    return await new Promise<T>((resolve, reject) => {
      const request = fn(db.transaction('pending', 'readwrite').objectStore('pending'))
      request.onsuccess = () => resolve(request.result)
      request.onerror = () => reject(request.error)
    })
  } catch {
    // Browsers without storage still reconcile the in-memory queue.
    return undefined
  }
}
const range = (user: string) => IDBKeyRange.bound(user + '/', user + '/\uffff')
export function savePending(msg: ChatMessage) {
  const snapshot = JSON.parse(JSON.stringify(toRaw(msg))) as ChatMessage
  delete snapshot.avatar
  delete snapshot.localImage
  delete snapshot.nickname
  delete snapshot.replyPreview
  delete snapshot.replySenderId
  void withStore((s) => s.put(snapshot, msg.senderId + '/' + msg.clientMessageId))
}
export function dropPending(uid: string, key?: string) {
  if (key) void withStore((s) => s.delete(uid + '/' + key))
}
export function clearPending(uid: string) {
  if (uid) void withStore((s) => s.delete(range(uid)))
}
export async function restorePending(user: string) {
  const rows: ChatMessage[] = (await withStore((s) => s.getAll(range(user)))) || []
  return rows.filter((msg) => {
    if (msg.senderId === user && Date.now() - msg.timestamp < 86400000) return true
    dropPending(user, msg.clientMessageId)
    return false
  })
}
