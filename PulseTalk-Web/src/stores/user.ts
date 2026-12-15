import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import {
  getFriendDetail,
  getUploadUrl,
  loginByPassword,
  logoutApi,
  refreshNettyUri,
  registerByEmail,
  updateAvatar,
  uploadFileToMinio
} from '@/api'
import type {
  LoginAndRegisterResponse,
  UserLoginPasswordRequest,
  UserRegisterRequest
} from '@/types/user'
import {
  clearAuthStorage,
  getAccessToken,
  getRefreshToken,
  getStoredUser,
  setStoredUser,
  setTokens
} from '@/utils/auth'

export const useUserStore = defineStore('user', () => {
  const userInfo = ref<LoginAndRegisterResponse | null>(getStoredUser())
  const accessToken = ref<string>(getAccessToken())
  const refreshToken = ref<string>(getRefreshToken())
  const loggingIn = ref(false)

  const isLoggedIn = computed(() => Boolean(accessToken.value && userInfo.value?.userId))
  const userId = computed(() => (userInfo.value?.userId != null ? String(userInfo.value.userId) : ''))

  async function login(payload: UserLoginPasswordRequest): Promise<LoginAndRegisterResponse> {
    loggingIn.value = true
    try {
      const resp = await loginByPassword(payload)
      userInfo.value = resp
      accessToken.value = resp.accessToken
      refreshToken.value = resp.refreshToken
      setTokens(resp.accessToken, resp.refreshToken)
      setStoredUser(resp)
      return resp
    } finally {
      loggingIn.value = false
    }
  }

  async function register(payload: UserRegisterRequest): Promise<LoginAndRegisterResponse> {
    loggingIn.value = true
    try {
      const resp = await registerByEmail(payload)
      userInfo.value = resp
      accessToken.value = resp.accessToken
      refreshToken.value = resp.refreshToken
      setTokens(resp.accessToken, resp.refreshToken)
      setStoredUser(resp)
      return resp
    } finally {
      loggingIn.value = false
    }
  }

  async function logout(notifyServer = true): Promise<void> {
    try {
      if (notifyServer && accessToken.value) {
        await logoutApi()
      }
    } catch {
      // 忽略服务端退出失败，确保本地登录态被清理
    } finally {
      userInfo.value = null
      accessToken.value = ''
      refreshToken.value = ''
      clearAuthStorage()
    }
  }

  async function refreshProfile(): Promise<void> {
    if (!userId.value) return
    try {
      const detail = await getFriendDetail(userId.value, userId.value)
      if (userInfo.value) {
        userInfo.value = {
          ...userInfo.value,
          nickname: detail.nickname ?? userInfo.value.nickname,
          avatar: detail.avatar ?? userInfo.value.avatar,
          email: detail.email ?? userInfo.value.email,
          description: detail.signature ?? userInfo.value.description,
          gender: detail.gender ?? userInfo.value.gender
        }
        setStoredUser(userInfo.value)
      }
    } catch {
      // 保留当前缓存资料
    }
  }

  async function changeAvatar(file: File): Promise<string> {
    if (!userId.value) throw new Error('用户未登录')
    const rawName = (file.name || 'avatar.png').replace(/[/\\\x00-\x1f\x7f]+/g, '_').trim() || 'avatar.png'
    const safeName = `${userId.value}_${Date.now()}_${rawName}`
    const { uploadUrl, downloadUrl } = await getUploadUrl(safeName)
    await uploadFileToMinio(uploadUrl, file)
    const ok = await updateAvatar({ uri: downloadUrl, userId: userId.value })
    if (!ok) {
      throw new Error('头像更新失败')
    }
    if (userInfo.value) {
      userInfo.value = { ...userInfo.value, avatar: downloadUrl }
      setStoredUser(userInfo.value)
    }
    return downloadUrl
  }

  function clearOfflineTime() {
    if (userInfo.value && userInfo.value.offlineTime != null) {
      userInfo.value = { ...userInfo.value, offlineTime: null }
      setStoredUser(userInfo.value)
    }
  }

  async function getLatestNettyUri(): Promise<string> {
    if (userId.value) {
      try {
        const uri = await refreshNettyUri(userId.value)
        if (uri && userInfo.value) {
          userInfo.value = { ...userInfo.value, nettyUri: uri }
          setStoredUser(userInfo.value)
          return uri
        }
      } catch {
        // 退回到已有 nettyUri 或环境变量兜底地址
      }
    }
    return userInfo.value?.nettyUri || ''
  }

  function syncTokenFromStorage() {
    accessToken.value = getAccessToken()
    refreshToken.value = getRefreshToken()
  }

  return {
    userInfo,
    accessToken,
    refreshToken,
    loggingIn,
    isLoggedIn,
    userId,
    login,
    register,
    logout,
    refreshProfile,
    changeAvatar,
    clearOfflineTime,
    getLatestNettyUri,
    syncTokenFromStorage
  }
})
