import { computed, ref, type Ref } from 'vue'
import { changeRun, getRuns, type AiRun, type ControlFrame } from '@/api/conversation'
import type { MessageResponse } from '@/types/message'
import { SessionType } from '@/types/session'
import { AI_ASSISTANT_ID } from '@/config/demoAccounts'
import { useUserStore } from '@/stores/user'

export function useAssistant(
  activeId: Ref<string>,
  accept: (msg: MessageResponse) => void,
  finishImage: (sessionId: string) => void
) {
  const runs = ref<Record<string, AiRun>>({})
  const images = ref<Record<string, MessageResponse>>({})
  const current = computed(() => Object.values(runs.value).filter((r) => r.sessionId === activeId.value))
  const selectedImage = computed(() => images.value[activeId.value])
  const finished = new Set<string>()
  let epoch = 0

  function selectImage(image?: MessageResponse) {
    if (!image) {
      delete images.value[activeId.value]
    } else if (image.messageId && image.senderId === useUserStore().userId &&
        image.sessionType === SessionType.ROBOT && image.type === 1 && !image.recalled) {
      images.value[image.sessionId] = image
    }
  }

  function done(id: string, sid: string) {
    finished.add(id)
    delete runs.value[id]
    finishImage(sid)
  }

  function committed(msg: MessageResponse) {
    const id = msg.messageId
    if (msg.sessionType !== SessionType.ROBOT || !id) return
    if (msg.senderId === AI_ASSISTANT_ID) {
      if (msg.questionMessageId) done(String(msg.questionMessageId), msg.sessionId)
      return
    }
    if (msg.senderId !== useUserStore().userId || finished.has(id)) return
    if (msg.type === 1) selectImage(msg)
    // ai.start can arrive before the question's commit event.
    if (runs.value[id]) return
    runs.value[id] = { runId: id, sessionId: msg.sessionId, attempt: 1, part: 0, text: '', state: 'QUEUED' }
  }

  async function restore(sessionId: string, id?: string) {
    const version = epoch
    const rows = await getRuns(sessionId, id).catch(() => [])
    if (version !== epoch) return
    for (const row of rows) {
      const key = String(row.runId)
      if (finished.has(key)) continue
      const existing = runs.value[key]
      if (existing && existing.attempt === row.attempt && row.state === 'QUEUED' && existing.state !== 'QUEUED') continue
      if (existing && (existing.attempt > row.attempt ||
          (existing.attempt === row.attempt && row.state === 'RUNNING' &&
           (existing.part > row.part || ['FAILED', 'CANCELLED'].includes(existing.state))))) continue
      if (row.state === 'DONE' && row.answer) {
        accept(row.answer)
        done(key, sessionId)
      } else {
        if (row.state === 'FAILED' || row.state === 'CANCELLED') finishImage(sessionId)
        runs.value[key] = { ...row, runId: key, sessionId, text: row.text || (existing?.attempt === row.attempt ? existing.text : '') }
      }
    }
  }

  function frame(event: ControlFrame) {
    const id = String(event.runId)
    const sid = String(event.sessionId)
    if (!event.runId || finished.has(id)) return
    if (event.event === 'ai.done') {
      void restore(sid, id)
      return
    }
    const prev = runs.value[id]
    const attempt = event.attempt ?? 1
    if (prev && (prev.attempt > attempt ||
      (prev.attempt === attempt && ['CANCELLED', 'FAILED'].includes(prev.state)))) return
    if (!prev || prev.attempt < attempt) {
      runs.value[id] = { runId: id, sessionId: sid, state: 'RUNNING', attempt, part: 0, text: '' }
    }
    const run = runs.value[id]!
    if (event.event === 'ai.delta') {
      if (!event.part || event.part <= run.part) return
      if (event.part !== run.part + 1) { void restore(sid, id); return }
      run.part = event.part
      run.text += event.text || ''
      run.state = 'RUNNING'
    } else if (event.event === 'ai.start') {
      run.state = 'RUNNING'
    } else if (event.event === 'ai.error' || event.event === 'ai.cancelled') {
      run.state = event.event === 'ai.error' ? 'FAILED' : 'CANCELLED'
      run.code = event.code
      finishImage(sid)
    }
  }

  async function action(id: string, type: 'retry' | 'cancel') {
    const run = runs.value[id]
    if (!run) return
    const version = epoch
    await changeRun(run, type)
    if (version === epoch) await restore(run.sessionId, id)
  }

  function check() {
    for (const run of Object.values(runs.value)) {
      if (run.state === 'QUEUED' || run.state === 'RUNNING') void restore(run.sessionId, run.runId)
    }
  }

  function forget(sid: string) {
    delete images.value[sid]
    for (const run of Object.values(runs.value)) {
      if (run.sessionId === sid) done(run.runId, sid)
    }
  }

  function reset() {
    epoch++
    finished.clear()
    runs.value = {}
    images.value = {}
  }

  return { current, selectedImage, selectImage, committed, frame, restore, action, check, forget, reset }
}
