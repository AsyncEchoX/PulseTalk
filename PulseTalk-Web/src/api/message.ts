import type {
  HistoryMessageRequest,
  MessageResponse,
  OfflineMessageRequest,
  SessionSummaryRequest
} from '@/types/message'
import { request } from '@/utils/request'

/**
 * 获取离线消息（按 sessionId 分组）
 */
export function getOfflineMessages(
  data: OfflineMessageRequest
): Promise<Record<string, MessageResponse[]>> {
  return request<Record<string, MessageResponse[]>>({
    url: '/api/message/offline',
    method: 'POST',
    data
  })
}

/**
 * 分页向上翻页获取历史消息
 */
export function getHistoryMessages(data: HistoryMessageRequest): Promise<MessageResponse[]> {
  return request<MessageResponse[]>({
    url: '/api/message/history',
    method: 'POST',
    data
  })
}

/**
 * 生成指定会话近 N 小时的 AI 摘要
 */
export function getSessionSummary(data: SessionSummaryRequest): Promise<string> {
  return request<string>({
    url: '/api/message/summary',
    method: 'POST',
    data
  })
}
