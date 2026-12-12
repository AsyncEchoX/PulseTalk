import { request } from '@/utils/request'

/**
 * 获取用户加入的全部会话 ID 列表
 */
export function getUserSessionIds(userId: string): Promise<string[]> {
  return request<string[]>({
    url: '/api/user/get/sessions',
    method: 'GET',
    params: { userId }
  })
}

/**
 * 获取会话内的全部成员 ID
 */
export function getSessionReceivers(sessionId: string): Promise<string[]> {
  return request<string[]>({
    url: '/api/user/get/receivers',
    method: 'GET',
    params: { sessionId }
  })
}

/**
 * 获取会话成员 userId -> nickname 映射
 */
export function getSessionNicknames(sessionId: string): Promise<Record<string, string>> {
  return request<Record<string, string>>({
    url: '/api/user/get/nickname',
    method: 'GET',
    params: { sessionId }
  })
}
