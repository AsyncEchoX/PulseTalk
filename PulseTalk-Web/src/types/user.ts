export interface UserLoginPasswordRequest {
  email: string
  password: string
}

export interface UserRegisterRequest {
  email: string
  password: string
  confirmPassword: string
  nickname: string
}

export interface LoginAndRegisterResponse {
  userId: string
  email: string
  nickname: string
  avatar: string | null
  gender: number | null
  description: string | null
  accessToken: string
  refreshToken: string
  nettyUri: string | null
  offlineTime: number | null
}

export interface TokenResponse {
  accessToken: string
  refreshToken: string
}

export interface UploadUrlResponse {
  uploadUrl: string
  downloadUrl: string
}

export interface UpdateAvatarRequest {
  uri: string
  userId: string
}

export interface UserInfosResponse {
  userId: string
  nickname: string
  avatar: string | null
}
