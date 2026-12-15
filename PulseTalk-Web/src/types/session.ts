/**
 * 会话类型（与后端 SessionTypeConstant 严格一致）
 */
export enum SessionType {
  SINGLE = 0,
  GROUP = 1,
  ROBOT = 2
}

export interface ChatSession {
  sessionId: string
  sessionType: SessionType
  name: string
  avatar: string | null
  peerUserId?: string
  signature?: string | null
  memberIds?: string[]
  memberMap?: Record<string, string>
  lastMessage: string
  lastMessageTime: string
  lastTimestamp: number
  lastMessageId?: string
  lastClientMessageId?: string
  unreadCount: number
}
