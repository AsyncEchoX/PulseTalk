import type { AiChatRequest } from '@/types/ai'
import { request } from '@/utils/request'

/**
 * 同步调用 AI 聊天接口
 */
export function sendAiChat(data: AiChatRequest): Promise<string> {
  return request<string>({
    url: '/api/ai/chat',
    method: 'POST',
    data,
    timeout: 60000
  })
}
