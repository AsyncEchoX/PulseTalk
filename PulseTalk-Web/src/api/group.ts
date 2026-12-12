import type {
  CreateGroupRequest,
  CreateGroupResponse,
  InviteGroupRequest,
  InviteGroupResponse
} from '@/types/friend'
import { request } from '@/utils/request'

/**
 * 创建群聊
 */
export function createGroup(data: CreateGroupRequest): Promise<CreateGroupResponse> {
  return request<CreateGroupResponse>({
    url: '/api/group',
    method: 'POST',
    data
  })
}

/**
 * 邀请好友加入群聊
 */
export function inviteGroup(data: InviteGroupRequest): Promise<InviteGroupResponse> {
  return request<InviteGroupResponse>({
    url: '/api/group/invite',
    method: 'POST',
    data
  })
}
