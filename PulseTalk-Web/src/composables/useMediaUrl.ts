import { ref, watch } from 'vue'
import { getMediaReadUrl } from '@/api/user'

const privateImage = /^https?:\/\/[^/]+\/+pulsetalk\//i

export function useMediaUrl(
  reference: () => string | null | undefined,
  scope?: () => { sessionId: string; messageId?: string }
) {
  const url = ref('')
  let expiresAt = 0
  let retriedImageError = false
  let refresh: (() => void) | undefined

  watch([reference, () => scope?.().sessionId, () => scope?.().messageId], ([source, sessionId, messageId], _, onCleanup) => {
    const managed = source && privateImage.test(source)
    url.value = managed ? '' : (source ?? '')
    expiresAt = 0
    retriedImageError = false
    refresh = undefined
    if (!source || !managed) return

    let active = true
    let pending = false
    onCleanup(() => { active = false })

    async function resolve(source: string) {
      // WebSocket 推送可能先于 Kafka 消费入库。在实时图片到达时短暂等待消息引用可查。
      const delays = messageId ? [0, 150, 400, 1000] : [0]
      for (const delay of delays) {
        if (delay) await new Promise((done) => window.setTimeout(done, delay))
        if (!active) return
        const signed = await getMediaReadUrl(source, sessionId, messageId)
        if (!active) return
        if (signed?.url) {
          url.value = signed.url
          expiresAt = Date.now() + signed.expiresInSeconds * 1000
          return
        }
      }
    }

    refresh = () => {
      if (pending) return
      pending = true
      void resolve(source).catch(() => {}).finally(() => { pending = false })
    }
    refresh()
  }, { immediate: true })

  function retrySignedUrl() {
    if (!expiresAt || retriedImageError) return
    retriedImageError = true
    refresh?.()
  }

  function refreshIfExpired() {
    if (expiresAt && Date.now() >= expiresAt - 1000) {
      retriedImageError = false
      refresh?.()
    }
  }

  return { url, retrySignedUrl, refreshIfExpired }
}
