import type { PageResponse } from '@/types/common'
import type { FriendDTO, FriendDetailVO } from '@/types/friend'
import { request } from '@/utils/request'

/**
 * 按手机号或邮箱搜索用户
 */
export function searchUser(userId: string, keyword: string): Promise<FriendDetailVO> {
  return request<FriendDetailVO>({
    url: `/api/contact/${userId}/user/search`,
    method: 'GET',
    params: { keyword }
  })
}

/**
 * 分页获取好友列表
 */
export function getFriendList(
  userId: string,
  pageNum = 1,
  pageSize = 100,
  key = ''
): Promise<PageResponse<FriendDTO>> {
  return request<PageResponse<FriendDTO>>({
    url: `/api/contact/${userId}/friend`,
    method: 'GET',
    params: { pageNum, pageSize, key }
  })
}

/**
 * 获取好友/用户详情
 */
export function getFriendDetail(userId: string, friendId: string): Promise<FriendDetailVO> {
  return request<FriendDetailVO>({
    url: `/api/contact/${userId}/friend/${friendId}`,
    method: 'GET'
  })
}

/**
 * 删除好友
 */
export function deleteFriend(userId: string, friendId: string): Promise<boolean> {
  return request<boolean>({
    url: `/api/contact/${userId}/friend/${friendId}`,
    method: 'DELETE'
  })
}

/**
 * 拉黑好友
 */
export function blockFriend(userId: string, friendId: string): Promise<boolean> {
  return request<boolean>({
    url: `/api/contact/${userId}/block/${friendId}`,
    method: 'POST'
  })
}

/**
 * 取消拉黑好友
 */
export function unblockFriend(userId: string, friendId: string): Promise<boolean> {
  return request<boolean>({
    url: `/api/contact/${userId}/block/${friendId}`,
    method: 'DELETE'
  })
}
