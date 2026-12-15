import { request } from '@/utils/request'
import type { MessageResponse as Message } from '@/types/message'

const root = '/api/message'
function post<T>(path: string, data: unknown, silentError = false, signal?: AbortSignal) {
  return request<T>({ url: root + path, method: 'POST', data, silentError, signal })
}

export interface ControlFrame {
  event: string
  sessionId: string
  seq?: string | number
  message?: Message
  messageId?: string
  clientMessageId?: string
  reason?: string
  retryable?: boolean
  runId?: string
  answerMessageId?: string
  attempt?: number
  part?: number
  text?: string
  code?: string
}
export interface Delta {
  sessionId: string
  status: 'OK' | 'RESET' | 'REMOVED' | 'BASELINE'
  events: ControlFrame[]
  hasMore: boolean
  nextSeq: string
  snapshot: Message[]
}
interface Ticket { sessionId: string; clientMessageId: string }
interface Receipt extends Ticket { state: 'PERSISTED' | 'UNKNOWN'; message?: Message }
export const receipts = (items: Ticket[]) => post<Receipt[]>('/receipts', { items }, true)
export const syncChanges = (cursors: { sessionId: string; afterSeq?: string; includeRecent?: boolean }[]) =>
  post<Delta[]>('/sync', { cursors, limit: 100 }, true)

export interface Page { items: Message[]; nextCursor?: string; hasMore: boolean }
export interface SearchQuery {
  sessionId?: string
  keyword: string
  types?: number[]
  from?: string
  toExclusive?: string
  cursor?: string
}
export const searchMessages = (query: SearchQuery, signal: AbortSignal) =>
  post<Page>('/search', query, true, signal)
export const getFavorites = (cursor?: string, signal?: AbortSignal) =>
  request<Page>({ url: root + '/favorites', params: { cursor }, signal, silentError: true })
export const isFavorite = (id: string) =>
  request<boolean>({ url: root + '/favorites/' + id, silentError: true })
export const setFavorite = (id: string, enabled: boolean) =>
  request<boolean>({ url: root + '/favorites/' + id, method: enabled ? 'PUT' : 'DELETE' })
export const recallMessage = (sessionId: string, messageId: string) =>
  post<boolean>('/recall', { sessionId, messageId })
export const forwardMessage = (sourceSessionId: string, sourceMessageId: string, targetSessionId: string, clientMessageId: string) =>
  post<{ messageId: string }>('/forward', { sourceSessionId, sourceMessageId, targetSessionId, clientMessageId })
export const getContext = (sessionId: string, messageId: string, before = 15, after = 15) =>
  post<{ items: Message[]; hasBefore: boolean; hasAfter: boolean }>('/context', { sessionId, messageId, before, after })

export interface AiRun {
  runId: string
  sessionId: string
  attempt: number
  state: 'QUEUED' | 'RUNNING' | 'FAILED' | 'CANCELLED' | 'DONE'
  part: number
  text: string
  code?: string
  answer?: Message
}
export const getRuns = (sessionId: string, questionMessageId?: string) =>
  post<AiRun[]>('/ai/status', { sessionId, questionMessageId }, true)
export const changeRun = (run: AiRun, action: 'retry' | 'cancel') =>
  post<boolean>('/ai/' + action, { sessionId: run.sessionId, questionMessageId: run.runId, attempt: run.attempt })
