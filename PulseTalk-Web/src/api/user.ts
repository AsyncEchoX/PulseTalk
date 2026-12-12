import axios from 'axios'
import type {
  LoginAndRegisterResponse,
  TokenResponse,
  UpdateAvatarRequest,
  UploadUrlResponse,
  UserLoginPasswordRequest,
  UserRegisterRequest
} from '@/types/user'
import { request } from '@/utils/request'

/**
 * 邮箱密码登录
 */
export function loginByPassword(data: UserLoginPasswordRequest): Promise<LoginAndRegisterResponse> {
  return request<LoginAndRegisterResponse>({
    url: '/api/user/login/password',
    method: 'POST',
    data
  })
}

/**
 * 邮箱无验证码快速注册
 */
export function registerByEmail(data: UserRegisterRequest): Promise<LoginAndRegisterResponse> {
  return request<LoginAndRegisterResponse>({
    url: '/api/user/register',
    method: 'POST',
    data
  })
}

/**
 * 退出登录
 */
export function logoutApi(): Promise<boolean> {
  return request<boolean>({
    url: '/api/user/logout',
    method: 'GET'
  })
}

/**
 * 刷新双 Token
 */
export function refreshTokenApi(): Promise<TokenResponse> {
  return request<TokenResponse>({
    url: '/api/user/refresh',
    method: 'POST'
  })
}

/**
 * 重新定位 Netty WebSocket 地址
 */
export function refreshNettyUri(userId: string): Promise<string> {
  return request<string>({
    url: '/api/user/refresh/uri',
    method: 'GET',
    params: { userId }
  })
}

/**
 * 获取 MinIO 预签名上传 URL
 */
export function getUploadUrl(fileName: string): Promise<UploadUrlResponse> {
  return request<UploadUrlResponse>({
    url: '/api/user/uploadUrl',
    method: 'GET',
    params: { fileName }
  })
}

export function getMediaReadUrl(reference: string, sessionId?: string, messageId?: string) {
  return request<{ url: string; expiresInSeconds: number } | null>({
    url: '/api/user/media/read-url',
    method: 'POST',
    data: { reference, sessionId, messageId }
  })
}

/**
 * 直接向 MinIO 预签名地址 PUT 上传文件（不走网关拦截器）
 */
export async function uploadFileToMinio(uploadUrl: string, file: File): Promise<void> {
  await axios.put(uploadUrl, file, {
    headers: {
      'Content-Type': file.type || 'application/octet-stream'
    },
    timeout: 60000
  })
}

/**
 * 更新当前用户头像
 */
export function updateAvatar(data: UpdateAvatarRequest): Promise<boolean> {
  return request<boolean>({
    url: '/api/user/update/avatar',
    method: 'POST',
    data
  })
}
