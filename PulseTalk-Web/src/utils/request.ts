import axios, { type AxiosError, type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import router from '@/router'
import {
  API_SUCCESS_CODE,
  ERROR_CODE_NOT_LOGIN,
  ERROR_CODE_TOKEN_EXPIRED,
  ERROR_CODE_TOKEN_INVALID,
  type BaseResponse
} from '@/types/common'
import type { TokenResponse } from '@/types/user'
import { clearAuthStorage, getAccessToken, getRefreshToken, setTokens } from '@/utils/auth'
import { parseBigIntJson } from '@/utils/json'

const baseURL = import.meta.env.VITE_API_BASE_URL || ''

const service = axios.create({
  baseURL,
  timeout: 30000,
  transformResponse: [
    (data: unknown) => {
      if (typeof data !== 'string') return data
      const trimmed = data.trim()
      if (!trimmed) return data
      if (trimmed.startsWith('{') || trimmed.startsWith('[')) {
        try {
          return parseBigIntJson(trimmed)
        } catch {
          return data
        }
      }
      return data
    }
  ]
})

let isRefreshing = false
let pendingQueue: Array<{
  resolve: (token: string) => void
  reject: (err: unknown) => void
}> = []

function processQueue(error: unknown, newToken: string | null) {
  pendingQueue.forEach((p) => {
    if (error || !newToken) {
      p.reject(error)
    } else {
      p.resolve(newToken)
    }
  })
  pendingQueue = []
}

async function doRefreshToken(): Promise<string> {
  const refreshToken = getRefreshToken()
  if (!refreshToken) {
    throw new Error('缺少 Refresh-Token')
  }
  const resp = await axios.post<BaseResponse<TokenResponse>>(
    `${baseURL}/api/user/refresh`,
    null,
    {
      headers: {
        'Refresh-Token': refreshToken
      },
      transformResponse: service.defaults.transformResponse
    }
  )
  const payload = resp.data
  if (payload && payload.code === API_SUCCESS_CODE && payload.data?.accessToken) {
    setTokens(payload.data.accessToken, payload.data.refreshToken)
    return payload.data.accessToken
  }
  throw new Error(payload?.message || '刷新令牌失败')
}

function redirectToLogin(message?: string) {
  clearAuthStorage()
  if (message) {
    ElMessage.error(message)
  }
  if (router.currentRoute.value.path !== '/login') {
    router.replace('/login')
  }
}

service.interceptors.request.use(
  (config: InternalAxiosRequestConfig) => {
    const accessToken = getAccessToken()
    const refreshToken = getRefreshToken()
    if (accessToken) {
      config.headers.set('Access-Token', accessToken)
    }
    if (refreshToken) {
      config.headers.set('Refresh-Token', refreshToken)
    }
    return config
  },
  (error) => Promise.reject(error)
)

service.interceptors.response.use(
  (response) => {
    const data = response.data as BaseResponse<unknown> | unknown
    if (data && typeof data === 'object' && 'code' in data && 'data' in data) {
      const baseResp = data as BaseResponse<unknown>
      if (baseResp.code === API_SUCCESS_CODE) {
        return baseResp.data as never
      }
      if (baseResp.code === ERROR_CODE_NOT_LOGIN || baseResp.code === ERROR_CODE_TOKEN_INVALID) {
        redirectToLogin(baseResp.message || '登录状态已失效，请重新登录')
        return Promise.reject(new Error(baseResp.message || '未登录'))
      }
      const errMsg = baseResp.message || '请求失败'
      ElMessage.error(errMsg)
      return Promise.reject(new Error(errMsg))
    }
    return data as never
  },
  async (error: AxiosError<BaseResponse<unknown>>) => {
    const originalConfig = error.config as (AxiosRequestConfig & { _retry?: boolean }) | undefined
    const status = error.response?.status
    const body = error.response?.data

    // GateWay 在 Access-Token 失效且 Refresh-Token 有效时返回 401 + code=40103
    if (status === 401 && body?.code === ERROR_CODE_TOKEN_EXPIRED && originalConfig && !originalConfig._retry) {
      if (isRefreshing) {
        return new Promise((resolve, reject) => {
          pendingQueue.push({
            resolve: (newToken: string) => {
              originalConfig.headers = {
                ...originalConfig.headers,
                'Access-Token': newToken
              }
              resolve(service.request(originalConfig))
            },
            reject
          })
        })
      }

      originalConfig._retry = true
      isRefreshing = true
      try {
        const newToken = await doRefreshToken()
        processQueue(null, newToken)
        originalConfig.headers = {
          ...originalConfig.headers,
          'Access-Token': newToken
        }
        return service.request(originalConfig)
      } catch (refreshErr) {
        processQueue(refreshErr, null)
        redirectToLogin('登录凭证已过期，请重新登录')
        return Promise.reject(refreshErr)
      } finally {
        isRefreshing = false
      }
    }

    if (status === 401) {
      redirectToLogin(body?.message || '未登录或登录已过期')
      return Promise.reject(new Error(body?.message || '未登录'))
    }

    const msg = body?.message || error.message || '网络请求异常，请检查后端服务是否启动'
    ElMessage.error(msg)
    return Promise.reject(new Error(msg))
  }
)

export function request<T>(config: AxiosRequestConfig): Promise<T> {
  return service.request(config) as unknown as Promise<T>
}

export default service
