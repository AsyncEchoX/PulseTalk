export interface RedPacketBody {
  redPacketType: number // 0: 普通红包, 1: 拼手气红包
  totalAmount: number
  totalCount: number
  redPacketWrapperText: string
}

export interface RedPacketSendRequest {
  sessionId: string
  receiverId?: string
  senderId: string
  type: number // 3
  sessionType: number // 0 单聊, 1 群聊
  body: RedPacketBody
  clientMessageId: string
}

export interface RedPacketSendVO {
  redPacketId: string
  messageId: string
}

export interface RedPacketReceiveRequest {
  userId: string
  redPacketId: string
}

export interface ReceiveResultVO {
  status: number // 0 未领完, 1 已领完, 2 已过期, -1 不存在
  message: string
  amount: number | null
}

export interface RedPacketReceiveVO {
  receiverId: string
  receiverNickname: string
  receiverAvatar: string | null
  amount: number
  receivedAt: string
}

export interface RedPacketDetailVO {
  redPacketId: string
  senderId: string
  senderNickname: string
  senderAvatar: string | null
  sessionId: string
  sessionType: number
  redPacketWrapperText: string
  redPacketType: number
  totalAmount: number
  totalCount: number
  receivedCount: number
  receivedAmount: number
  status: number
  createdTime: string
  receiveRecords: RedPacketReceiveVO[]
}
