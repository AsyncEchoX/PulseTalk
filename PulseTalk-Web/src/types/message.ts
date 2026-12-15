/**
 * 消息与系统通知类型（与后端 MessageTypeConstant 严格一致）
 */
export enum MessageType {
  TEXT = 0,
  IMAGE = 1,
  EMOJI = 2,
  RED_PACKET = 3,
  SYSTEM_NEW_APPLY = 101,
  SYSTEM_NEW_SESSION = 102,
  SYSTEM_NEW_GROUP_SESSION = 103,
  SYSTEM_GROUP_KICK = 104
}

export interface MessageBody {
  content: string
  caption?: string
  imageContextMessageId?: string
  replyId?: string | null
  redPacketId?: string | null
  redPacketWrapperText?: string | null
}

export interface MessageRequestPayload {
  sessionId: string
  receiverId?: string
  senderId: string
  type: number
  sessionType: number
  body: MessageBody
  clientMessageId: string
}

export interface MessageResponse {
  recalled?: boolean
  replyPreview?: string
  replySenderId?: string
  questionMessageId?: string
  sessionId: string
  senderId: string
  type: number
  sessionType: number
  createdTime: string
  messageId?: string
  clientMessageId?: string
  nickname?: string | null
  avatar?: string | null
  role?: number | null
  body: MessageBody
}

export type LocalSendStatus = 'sending' | 'confirming' | 'sent' | 'failed'

export interface ChatMessage extends MessageResponse {
  localKey: string
  timestamp: number
  sendStatus?: LocalSendStatus
  failure?: string
  retryable?: boolean
  rawPayload?: MessageRequestPayload
  localImage?: File
}

export interface SystemNotificationMessage {
  messageId: string
  sessionId: string | null
  senderId: string
  receiverId: string
  type: number
  sessionType: number | null
  timestamp: number
  body: Record<string, unknown>
}

export interface OfflineMessageRequest {
  userId: string
  offlineTime: number
}

export interface HistoryMessageRequest {
  sessionId: string
  beforeTime: number
  beforeMessageId?: string
  limit?: number
}

export interface SessionSummaryRequest {
  hours: number
  sessionId: string
  senderId: string
}
