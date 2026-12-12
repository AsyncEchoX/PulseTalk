import type { LoginAndRegisterResponse } from '@/types/user'

const ACCESS_TOKEN_KEY = 'pulsetalk_access_token'
const REFRESH_TOKEN_KEY = 'pulsetalk_refresh_token'
const USER_INFO_KEY = 'pulsetalk_user_info'

/**
 * 使用 sessionStorage 进行标签页级隔离：
 * 同一浏览器打开两个标签页即可分别登录 demo1 和 demo2 进行真实双人互聊测试
 */
const storage = window.sessionStorage

export function getAccessToken(): string {
  return storage.getItem(ACCESS_TOKEN_KEY) || ''
}

export function getRefreshToken(): string {
  return storage.getItem(REFRESH_TOKEN_KEY) || ''
}

export function setTokens(accessToken: string, refreshToken: string): void {
  storage.setItem(ACCESS_TOKEN_KEY, accessToken)
  storage.setItem(REFRESH_TOKEN_KEY, refreshToken)
}

export function getStoredUser(): LoginAndRegisterResponse | null {
  const raw = storage.getItem(USER_INFO_KEY)
  if (!raw) return null
  try {
    return JSON.parse(raw) as LoginAndRegisterResponse
  } catch {
    return null
  }
}

export function setStoredUser(user: LoginAndRegisterResponse): void {
  storage.setItem(USER_INFO_KEY, JSON.stringify(user))
}

export function clearAuthStorage(): void {
  storage.removeItem(ACCESS_TOKEN_KEY)
  storage.removeItem(REFRESH_TOKEN_KEY)
  storage.removeItem(USER_INFO_KEY)
}
