export interface BaseResponse<T = unknown> {
  code: number
  data: T
  message: string
}

export interface PageRequest {
  pageNum?: number
  pageSize?: number
}

export interface PageResponse<T> {
  list: T[]
  total: number
  pageSize: number
  pageNum: number
  pages: number
  hasNext: boolean
  hasPrevious: boolean
}

export const API_SUCCESS_CODE = 200
export const ERROR_CODE_NOT_LOGIN = 40100
export const ERROR_CODE_TOKEN_EXPIRED = 40103
export const ERROR_CODE_TOKEN_INVALID = 40104
