import { MessageType } from '@/types/message'

export function parseTimestamp(value: string | number | Date | undefined | null): number {
  if (value === undefined || value === null || value === '') return Date.now()
  if (typeof value === 'number') return value
  if (value instanceof Date) return value.getTime()
  const trimmed = value.trim()
  if (/^\d+$/.test(trimmed)) return Number(trimmed)
  if (/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/.test(trimmed)) {
    return Date.parse(`${trimmed.replace(' ', 'T')}+08:00`)
  }
  const normalized = trimmed.includes('T') ? trimmed : trimmed.replace(' ', 'T')
  const parsed = Date.parse(normalized)
  return Number.isNaN(parsed) ? Date.now() : parsed
}

export function formatShortTime(ts: number): string {
  if (!ts) return ''
  const d = new Date(ts)
  const now = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`

  const sameDay =
    d.getFullYear() === now.getFullYear() &&
    d.getMonth() === now.getMonth() &&
    d.getDate() === now.getDate()
  if (sameDay) return hm

  const yesterday = new Date(now)
  yesterday.setDate(now.getDate() - 1)
  const isYesterday =
    d.getFullYear() === yesterday.getFullYear() &&
    d.getMonth() === yesterday.getMonth() &&
    d.getDate() === yesterday.getDate()
  if (isYesterday) return `昨天 ${hm}`

  if (d.getFullYear() === now.getFullYear()) {
    return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${hm}`
  }
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

export function formatDividerTime(ts: number): string {
  const d = new Date(ts)
  const pad = (n: number) => String(n).padStart(2, '0')
  const now = new Date()
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`
  const sameDay =
    d.getFullYear() === now.getFullYear() &&
    d.getMonth() === now.getMonth() &&
    d.getDate() === now.getDate()
  if (sameDay) return hm
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${hm}`
}

export function shouldShowTimeDivider(prevTs: number | undefined, currentTs: number): boolean {
  if (!prevTs) return true
  return Math.abs(currentTs - prevTs) >= 5 * 60 * 1000
}

export function getAvatarInitial(name?: string | null): string {
  if (!name) return '千'
  return name.trim().slice(0, 1).toUpperCase()
}

export function formatMessagePreview(type: number, content: string, wrapperText?: string | null): string {
  switch (type) {
    case MessageType.IMAGE:
      return '[图片]'
    case MessageType.EMOJI:
      return '[表情]'
    case MessageType.RED_PACKET:
      return wrapperText ? `[红包] ${wrapperText}` : '[红包]'
    default:
      return content || ''
  }
}

/** Keep Markdown tables, headings and code fences out of the one-line conversation summary. */
export function assistantPreview(content: string): string {
  return content.slice(0, 320)
    .replace(/^```[^\n]*/gm, ' ')
    .replace(/^\s*\|[ |:-]+\|\s*$/gm, ' ')
    .replace(/^\s*#{1,6}\s+/gm, '')
    .replace(/[|`]|\*\*/g, ' ')
    .replace(/\s+/g, ' ').trim().slice(0, 100) || '[AI 回答]'
}

export function createClientMessageId(prefix = 'msg'): string {
  if (typeof globalThis.crypto?.randomUUID === 'function') return prefix + '_' + crypto.randomUUID()
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  return prefix + '_' + Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
}
