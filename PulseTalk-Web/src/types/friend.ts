/**
 * 好友关系状态（与后端 FriendStatusEnum 严格一致）
 */
export enum FriendStatusEnum {
  NON_FRIEND = -1,
  NORMAL = 0,
  BLOCKED = 1,
  DELETED = 2
}

/**
 * 好友申请状态（与后端 FriendApplicationStatusEnum 严格一致）
 */
export enum FriendApplicationStatusEnum {
  UNREAD = 0,
  ACCEPTED = 1,
  REJECTED = 2,
  READ = 3,
  EXPIRED = 4
}

export const APPLICATION_STATUS_TEXT: Record<number, string> = {
  [FriendApplicationStatusEnum.UNREAD]: '未读',
  [FriendApplicationStatusEnum.ACCEPTED]: '已通过',
  [FriendApplicationStatusEnum.REJECTED]: '已拒绝',
  [FriendApplicationStatusEnum.READ]: '已读',
  [FriendApplicationStatusEnum.EXPIRED]: '已过期'
}

export interface FriendDTO {
  userId: string
  nickname: string
  avatar: string | null
  status: number
  signature: string | null
  sessionId: string | null
}

export interface FriendDetailVO {
  userId: string
  nickname: string
  avatar: string | null
  email: string | null
  phone: string | null
  signature: string | null
  gender: number | null
  sessionId: string | null
  status: number
}

export interface ApplyFriendDTO {
  userId: string
  nickname: string
  avatar: string | null
  msg: string
  status: number
  time: string
  isReceiver: number // 0: 发送者 1: 接收者
}

export interface AddFriendRequest {
  msg: string
}

export interface ModifyFriendApplicationRequest {
  receiveuserIds: string[]
}

export interface ModifyFriendApplicationResponse {
  userId: string
  sessionId: string
  sessionType: number
  sessionName: string
  avatar: string | null
}

export interface CreateGroupRequest {
  creatorId: string
  memberIds: string[]
}

export interface CreateGroupResponse {
  creatorId: string
  sessionId: string
  sessionName: string
  sessionType: number
  avatar: string | null
  failedMemberIds: string[]
}

export interface InviteGroupRequest {
  sessionId: string
  inviterId: string
  inviteeIds: string[]
}

export interface InviteGroupResponse {
  successIds: string[]
  failedIds: string[]
}
