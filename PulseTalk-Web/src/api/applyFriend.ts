import type { PageResponse } from '@/types/common'
import type {
  AddFriendRequest,
  ApplyFriendDTO,
  ModifyFriendApplicationRequest,
  ModifyFriendApplicationResponse
} from '@/types/friend'
import { request } from '@/utils/request'

/**
 * 发送好友申请
 */
export function sendFriendRequest(
  userId: string,
  receiverId: string,
  data: AddFriendRequest
): Promise<boolean> {
  return request<boolean>({
    url: `/api/contact/${userId}/friend/${receiverId}`,
    method: 'POST',
    data
  })
}

/**
 * 获取好友申请列表（分页）
 */
export function getApplyList(
  userId: string,
  pageNum = 1,
  pageSize = 50
): Promise<PageResponse<ApplyFriendDTO>> {
  return request<PageResponse<ApplyFriendDTO>>({
    url: `/api/contact/${userId}/apply`,
    method: 'GET',
    params: { pageNum, pageSize }
  })
}

/**
 * 获取未读好友申请数量
 */
export function getUnreadApplyCount(userId: string): Promise<{ count: number }> {
  return request<{ count: number }>({
    url: `/api/contact/${userId}/applyCount`,
    method: 'GET'
  })
}

/**
 * 修改好友申请状态（1=通过，2=拒绝，3=已读）
 */
export function modifyApplicationStatus(
  userId: string,
  status: number,
  data: ModifyFriendApplicationRequest
): Promise<ModifyFriendApplicationResponse | boolean> {
  return request<ModifyFriendApplicationResponse | boolean>({
    url: `/api/contact/${userId}/application/${status}`,
    method: 'POST',
    data
  })
}
