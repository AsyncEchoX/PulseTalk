import { ref, watch } from 'vue'
import { getMediaReadUrl } from '@/api/user'

const privateImage = /^https?:\/\/[^/]+\/+pulsetalk\//i
const EXPIRY_MARGIN_MS = 15_000

interface CachedUrl {
  url: string
  expiresAt: number
}

const urlCache = new Map<string, CachedUrl>()
const inflightRequests = new Map<string, Promise<CachedUrl | null>>()

export function clearMediaUrlCache() {
  urlCache.clear()
  inflightRequests.clear()
}

function cacheKey(source: string, sessionId?: string, messageId?: string) {
  return `${source}|${sessionId ?? ''}|${messageId ?? ''}`
}

async function fetchSignedUrl(
  source: string,
  sessionId?: string,
  messageId?: string
): Promise<CachedUrl | null> {
  const key = cacheKey(source, sessionId, messageId)
  const existing = inflightRequests.get(key)
  if (existing) return existing

  const task = getMediaReadUrl(source, sessionId, messageId)
    .then((signed) => {
      if (!signed?.url) return null
      const entry: CachedUrl = {
        url: signed.url,
        expiresAt: Date.now() + signed.expiresInSeconds * 1000
      }
      urlCache.set(key, entry)
      return entry
    })
    .finally(() => {
      inflightRequests.delete(key)
    })

  inflightRequests.set(key, task)
  return task
}

export function useMediaUrl(
  reference: () => string | null | undefined,
  scope?: () => { sessionId: string; messageId?: string }
) {
  const url = ref('')
  let expiresAt = 0
  let retriedImageError = false
  let lastSource: string | null | undefined
  let currentSessionId: string | undefined
  let currentMessageId: string | undefined
  let refresh: ((force?: boolean) => void) | undefined

  watch(
    [reference, () => scope?.().sessionId, () => scope?.().messageId],
    ([source, sessionId, messageId], _, onCleanup) => {
      const sourceChanged = source !== lastSource
      lastSource = source
      currentSessionId = sessionId
      currentMessageId = messageId

      const managed = source && privateImage.test(source)
      if (!source || !managed) {
        url.value = source ?? ''
        expiresAt = 0
        retriedImageError = false
        refresh = undefined
        return
      }

      // 同一张图片刚上传时已有有效预签名 URL，仅补齐 messageId 时不清空已加载视图
      if (!sourceChanged && url.value && expiresAt && Date.now() < expiresAt - EXPIRY_MARGIN_MS) {
        return
      }

      const key = cacheKey(source, sessionId, messageId)
      const cached = urlCache.get(key)
      if (cached && Date.now() < cached.expiresAt - EXPIRY_MARGIN_MS) {
        url.value = cached.url
        expiresAt = cached.expiresAt
        retriedImageError = false
      } else {
        url.value = ''
        expiresAt = 0
        retriedImageError = false
      }

      let active = true
      let pending = false
      onCleanup(() => {
        active = false
      })

      async function resolve(targetSource: string, force = false) {
        const sid = currentSessionId
        const mid = currentMessageId
        const targetKey = cacheKey(targetSource, sid, mid)
        if (!force) {
          const hit = urlCache.get(targetKey)
          if (hit && Date.now() < hit.expiresAt - EXPIRY_MARGIN_MS) {
            url.value = hit.url
            expiresAt = hit.expiresAt
            return
          }
        } else {
          urlCache.delete(targetKey)
        }

        // WebSocket 推送可能先于 Kafka 消费入库。在实时图片到达时短暂等待消息引用可查。
        const delays = mid ? [0, 150, 400, 1000] : [0]
        for (const delay of delays) {
          if (delay) await new Promise((done) => window.setTimeout(done, delay))
          if (!active) return
          const entry = await fetchSignedUrl(targetSource, sid, mid)
          if (!active) return
          if (entry?.url) {
            url.value = entry.url
            expiresAt = entry.expiresAt
            retriedImageError = false
            return
          }
        }
      }

      refresh = (force = false) => {
        if (pending) return
        pending = true
        void resolve(source, force)
          .catch(() => {})
          .finally(() => {
            pending = false
          })
      }

      if (!url.value) {
        refresh(false)
      }
    },
    { immediate: true }
  )

  function onImageLoad() {
    retriedImageError = false
  }

  function retrySignedUrl() {
    if (retriedImageError) return
    retriedImageError = true
    refresh?.(true)
  }

  function refreshIfExpired() {
    if (!expiresAt || Date.now() >= expiresAt - EXPIRY_MARGIN_MS) {
      retriedImageError = false
      refresh?.(true)
    }
  }

  return { url, retrySignedUrl, refreshIfExpired, onImageLoad }
}
