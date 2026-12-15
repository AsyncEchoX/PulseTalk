import { ref } from 'vue'
import { defineStore } from 'pinia'
import {
  blockFriend,
  createGroup,
  deleteFriend,
  getApplyList,
  getFriendDetail,
  getFriendList,
  getUnreadApplyCount,
  modifyApplicationStatus,
  searchUser,
  sendFriendRequest,
  unblockFriend
} from '@/api'
import {
  FriendApplicationStatusEnum,
  type ApplyFriendDTO,
  type CreateGroupResponse,
  type FriendDTO,
  type FriendDetailVO,
  type ModifyFriendApplicationResponse
} from '@/types/friend'
import { useUserStore } from '@/stores/user'

export const useFriendStore = defineStore('friend', () => {
  const friends = ref<FriendDTO[]>([])
  const loadingFriends = ref(false)
  const selectedFriendDetail = ref<FriendDetailVO | null>(null)
  const loadingDetail = ref(false)

  const applications = ref<ApplyFriendDTO[]>([])
  const loadingApplies = ref(false)
  const unreadApplyCount = ref(0)
  let detailFetchSeq = 0

  async function fetchFriends(key = ''): Promise<FriendDTO[]> {
    const uid = useUserStore().userId
    if (!uid) return []
    loadingFriends.value = true
    try {
      const page = await getFriendList(uid, 1, 100, key)
      friends.value = page.list || []
      return friends.value
    } finally {
      loadingFriends.value = false
    }
  }

  async function fetchFriendDetail(friendId: string): Promise<FriendDetailVO | null> {
    const uid = useUserStore().userId
    if (!uid || !friendId) return null
    const seq = ++detailFetchSeq
    loadingDetail.value = true
    try {
      const detail = await getFriendDetail(uid, friendId)
      if (seq !== detailFetchSeq) return null
      selectedFriendDetail.value = detail
      return detail
    } finally {
      if (seq === detailFetchSeq) {
        loadingDetail.value = false
      }
    }
  }

  async function searchUserByKeyword(keyword: string): Promise<FriendDetailVO> {
    const uid = useUserStore().userId
    if (!uid) throw new Error('用户未登录')
    return searchUser(uid, keyword.trim())
  }

  async function applyFriend(receiverId: string, msg: string): Promise<boolean> {
    const uid = useUserStore().userId
    if (!uid) throw new Error('用户未登录')
    return sendFriendRequest(uid, receiverId, { msg: msg.trim() || '请求添加好友' })
  }

  async function fetchApplications(): Promise<ApplyFriendDTO[]> {
    const uid = useUserStore().userId
    if (!uid) return []
    loadingApplies.value = true
    try {
      const page = await getApplyList(uid, 1, 50)
      applications.value = page.list || []
      return applications.value
    } finally {
      loadingApplies.value = false
    }
  }

  async function fetchUnreadCount(): Promise<number> {
    const uid = useUserStore().userId
    if (!uid) return 0
    try {
      const res = await getUnreadApplyCount(uid)
      unreadApplyCount.value = res?.count ?? 0
      return unreadApplyCount.value
    } catch {
      return unreadApplyCount.value
    }
  }

  async function handleApplication(
    senderIds: string[],
    status: FriendApplicationStatusEnum
  ): Promise<ModifyFriendApplicationResponse | boolean> {
    const uid = useUserStore().userId
    if (!uid) throw new Error('用户未登录')
    const result = await modifyApplicationStatus(uid, status, { receiveuserIds: senderIds })
    await Promise.all([fetchApplications(), fetchUnreadCount()])
    if (status === FriendApplicationStatusEnum.ACCEPTED) {
      await fetchFriends()
    }
    return result
  }

  async function removeFriend(friendId: string): Promise<boolean> {
    const uid = useUserStore().userId
    if (!uid) throw new Error('用户未登录')
    const ok = await deleteFriend(uid, friendId)
    if (ok) {
      friends.value = friends.value.filter((f) => f.userId !== friendId)
      if (selectedFriendDetail.value?.userId === friendId) {
        selectedFriendDetail.value = null
      }
    }
    return ok
  }

  async function toggleBlockFriend(friendId: string, currentlyBlocked: boolean): Promise<boolean> {
    const uid = useUserStore().userId
    if (!uid) throw new Error('用户未登录')
    const ok = currentlyBlocked
      ? await unblockFriend(uid, friendId)
      : await blockFriend(uid, friendId)
    if (ok) {
      await Promise.all([fetchFriends(), fetchFriendDetail(friendId)])
    }
    return ok
  }

  async function createGroupSession(memberIds: string[]): Promise<CreateGroupResponse> {
    const uid = useUserStore().userId
    if (!uid) throw new Error('用户未登录')
    return createGroup({ creatorId: uid, memberIds })
  }

  function reset() {
    detailFetchSeq += 1
    friends.value = []
    selectedFriendDetail.value = null
    applications.value = []
    unreadApplyCount.value = 0
  }

  return {
    friends,
    loadingFriends,
    selectedFriendDetail,
    loadingDetail,
    applications,
    loadingApplies,
    unreadApplyCount,
    fetchFriends,
    fetchFriendDetail,
    searchUserByKeyword,
    applyFriend,
    fetchApplications,
    fetchUnreadCount,
    handleApplication,
    removeFriend,
    toggleBlockFriend,
    createGroupSession,
    reset
  }
})
