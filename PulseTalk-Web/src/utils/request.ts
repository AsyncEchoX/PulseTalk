import axios, { AxiosHeaders, type AxiosError, type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios'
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
import { clearMediaUrlCache } from '@/composables/useMediaUrl'
import { useChatStore } from '@/stores/chat'
import { useFriendStore } from '@/stores/friend'
import { useUserStore } from '@/stores/user'
import { useWebSocketStore } from '@/stores/websocket'

export interface AppRequestConfig extends AxiosRequestConfig {
  silentError?: boolean
  _retry?: boolean
}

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
let isRedirecting = false
let pendingQueue: Array<{
  resolve: (token: string) => void
  reject: (err: unknown) => void
}> = []

function getHeaderToken(headers: unknown, name: string): string {
  if (!headers || typeof headers !== 'object') return ''
  if (typeof (headers as AxiosHeaders).get === 'function') {
    const v = (headers as AxiosHeaders).get(name)
    return typeof v === 'string' ? v : ''
  }
  const record = headers as Record<string, unknown>
  const found = record[name] ?? record[name.toLowerCase()]
  return typeof found === 'string' ? found : ''
}

function setHeaderToken(config: AxiosRequestConfig, name: string, value: string) {
  const headers = AxiosHeaders.from((config.headers || {}) as Record<string, string>)
  headers.set(name, value)
  config.headers = headers
}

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
      timeout: 15000,
      headers: {
        'Refresh-Token': refreshToken
      },
      transformResponse: service.defaults.transformResponse
    }
  )
  const payload = resp.data
  if (payload && payload.code === API_SUCCESS_CODE && payload.data?.accessToken) {
    setTokens(payload.data.accessToken, payload.data.refreshToken)
    useUserStore().syncTokenFromStorage()
    return payload.data.accessToken
  }
  throw new Error(payload?.message || '刷新令牌失败')
}

function redirectToLogin(message?: string) {
  if (isRedirecting) return
  isRedirecting = true
  window.setTimeout(() => {
    isRedirecting = false
  }, 1500)

  try {
    useWebSocketStore().disconnect()
    void useUserStore().logout(false)
    useChatStore().reset()
    useFriendStore().reset()
  } catch {
    // 兜底清理存储
  }
  clearMediaUrlCache()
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
    const config = response.config as AppRequestConfig | undefined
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
      if (!config?.silentError) {
        ElMessage.error(errMsg)
      }
      return Promise.reject(new Error(errMsg))
    }
    return data as never
  },
  async (error: AxiosError<BaseResponse<unknown>>) => {
    const originalConfig = error.config as AppRequestConfig | undefined
    const status = error.response?.status
    const body = error.response?.data

    // 并发请求中若已有其他请求完成了令牌轮转，直接用最新令牌重放，避免误踢下线或重复刷新
    if (status === 401 && originalConfig && !originalConfig._retry) {
      const sentToken = getHeaderToken(originalConfig.headers, 'Access-Token')
      const latestToken = getAccessToken()
      if (sentToken && latestToken && sentToken !== latestToken) {
        originalConfig._retry = true
        setHeaderToken(originalConfig, 'Access-Token', latestToken)
        return service.request(originalConfig)
      }
    }

    // GateWay 在 Access-Token 失效且 Refresh-Token 有效时返回 401 + code=40103
    if (status === 401 && body?.code === ERROR_CODE_TOKEN_EXPIRED && originalConfig && !originalConfig._retry) {
      originalConfig._retry = true
      if (isRefreshing) {
        return new Promise((resolve, reject) => {
          pendingQueue.push({
            resolve: (newToken: string) => {
              setHeaderToken(originalConfig, 'Access-Token', newToken)
              resolve(service.request(originalConfig))
            },
            reject
          })
        })
      }

      isRefreshing = true
      try {
        const newToken = await doRefreshToken()
        processQueue(null, newToken)
        setHeaderToken(originalConfig, 'Access-Token', newToken)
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
    if (!originalConfig?.silentError) {
      ElMessage.error(msg)
    }
    return Promise.reject(new Error(msg))
  }
)

export function request<T>(config: AppRequestConfig): Promise<T> {
  return service.request(config) as unknown as Promise<T>
}

export default service
