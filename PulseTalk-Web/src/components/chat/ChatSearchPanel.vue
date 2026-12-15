<template>
  <el-drawer v-model="visible" append-to-body size="min(430px, 100vw)" class="conversation-search"
    :title="favorites ? '我的收藏' : '聊天记录'" @opened="onOpened" @close="stop">
    <div v-if="!favorites" class="filters">
      <el-input ref="queryInput" v-model="word" placeholder="搜索消息正文或图片附言" aria-label="搜索聊天记录"
        :prefix-icon="Search" clearable @keydown.enter="refresh" />
      <div class="filter-row">
        <el-select v-model="scope" filterable aria-label="会话范围" placeholder="全部会话">
          <el-option label="全部会话" value="*" />
          <el-option v-for="s in chat.sessions" :key="s.sessionId" :value="s.sessionId" :label="s.name" />
        </el-select>
        <el-button :icon="Calendar" :type="datesVisible || start || end ? 'primary' : 'default'"
          :plain="datesVisible || !!start || !!end" @click="datesVisible = !datesVisible">日期</el-button>
      </div>
      <div v-if="datesVisible || start || end" class="dates">
        <input v-model="start" type="date" aria-label="开始日期" :max="end" />
        <span>至</span>
        <input v-model="end" type="date" aria-label="结束日期" :min="start" />
        <el-button text circle :icon="Close" aria-label="清除日期" @click="start = end = ''; datesVisible = false" />
      </div>
      <div class="types" aria-label="消息类型">
        <button type="button" v-for="(label, i) in labels" :key="label" :aria-pressed="i === kind"
          :class="{ chosen: i === kind }" @click="kind = i">{{ label }}</button>
      </div>
    </div>

    <div class="caption">
      <span>{{ favorites ? '收藏的消息仅自己可见' : filtered ? '搜索结果' : '最近的消息' }}</span>
      <el-button v-if="!favorites && filtered" text size="small" @click="clearFilters">清空筛选</el-button>
    </div>
    <div ref="scroll" class="hits">
      <div v-if="error" class="empty" role="alert">
        <el-icon><Warning /></el-icon><p>{{ error }}</p>
        <el-button v-if="retryable" @click="refresh">重新加载</el-button>
      </div>
      <div v-else-if="loading && !rows.length" class="skeleton">
        <el-skeleton :rows="4" animated />
      </div>
      <div v-else-if="!results.length" class="empty">
        <el-icon><Star v-if="favorites" /><Search v-else /></el-icon>
        <strong>{{ favorites ? '尚未收藏消息' : '没有找到相关消息' }}</strong>
        <p>{{ favorites ? '在消息菜单中选择“收藏”，即可在这里查看。' : '试试更短的关键词，或调整日期和类型。' }}</p>
      </div>
      <div v-for="item in results" :key="item.msg.messageId" class="hit">
        <button type="button" class="open-hit" @click="locate(item.msg)">
          <ChatAvatar :size="36" :name="item.name" :src="item.session?.avatar"
            :is-ai="item.session?.sessionType === 2" :is-group="item.session?.sessionType === 1" />
          <span class="details">
            <span class="hit-top"><b>{{ item.name }}</b><time>{{ item.date }}</time></span>
            <span class="snippet">{{ item.author }} · {{ item.before }}<mark v-if="item.match">{{ item.match }}</mark>{{ item.after }}</span>
          </span>
        </button>
        <el-button v-if="favorites" text circle class="star" :icon="StarFilled" title="取消收藏"
          aria-label="取消收藏" @click="remove(item.msg)" />
      </div>
      <div class="more" v-if="hasMore && !error">
        <el-button link type="primary" :loading="loading" @click="load(true)">加载更多</el-button>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { Calendar, Close, Search, Star, StarFilled, Warning } from '@element-plus/icons-vue'
import { ElMessage, type ElInput } from 'element-plus'
import { useChatStore } from '@/stores/chat'
import { useUserStore } from '@/stores/user'
import { AI_ASSISTANT_ID } from '@/config/demoAccounts'
import { getFavorites, searchMessages, setFavorite } from '@/api/conversation'
import { assistantPreview, parseTimestamp } from '@/utils/format'
import type { MessageResponse } from '@/types/message'
import ChatAvatar from './ChatAvatar.vue'

const emit = defineEmits<{ locate: [id: string, sessionId: string] }>()
const chat = useChatStore()
const user = useUserStore()
const visible = ref(false)
const favorites = ref(false)
const queryInput = ref<InstanceType<typeof ElInput>>()
const scroll = ref<HTMLElement>()
const scope = ref('*')
const word = ref('')
const kind = ref(0)
const start = ref('')
const end = ref('')
const labels = ['全部', '文本', '图片', '表情', '红包']
const datesVisible = ref(false)
const filtered = computed(() => !!(word.value.trim() || kind.value || start.value || end.value))
const loading = ref(false)
const error = ref('')
const retryable = ref(false)
const rows = ref<MessageResponse[]>([])
const hasMore = ref(false)
let cursor: string | undefined
let lastPosition = 0
let timer: number | undefined
let controller: AbortController | undefined

const results = computed(() => {
  const byId = new Map(chat.sessions.map((s) => [s.sessionId, s]))
  return rows.value.filter((m) => m.messageId && !chat.recalledIds[m.messageId] && byId.has(String(m.sessionId))).map((msg) => {
    const session = byId.get(String(msg.sessionId))
    const author = msg.senderId === user.userId ? '我' : String(msg.senderId) === AI_ASSISTANT_ID ? '脉语 AI' :
      session?.memberMap?.[msg.senderId] || (session?.sessionType === 0 ? session.name : msg.nickname || '群成员')
    const raw = (msg.type === 1 ? '[图片] ' + (msg.body.caption || '') :
      msg.type === 3 ? '[红包] ' + (msg.body.redPacketWrapperText || '') : msg.body.content || '').replace(/\s+/g, ' ')
    const query = favorites.value ? '' : word.value.trim()
    const text = !query && String(msg.senderId) === AI_ASSISTANT_ID ? assistantPreview(raw) : raw
    const at = query ? text.toLowerCase().indexOf(query.toLowerCase()) : -1
    const left = Math.max(0, at - 16)
    const before = at < 0 ? text.slice(0,180) : (left ? '…' : '') + text.slice(left, at)
    const match = at < 0 ? '' : text.slice(at, at + query.length)
    const after = at < 0 ? '' : text.slice(at + query.length, at + query.length + 110)
    const date = new Date(parseTimestamp(msg.createdTime)).toLocaleString('zh-CN', {
      timeZone: 'Asia/Shanghai', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit'
    })
    return { msg, name: session?.name || '聊天记录', session, author, before, match, after, date }
  })
})

function stop() { window.clearTimeout(timer); controller?.abort(); loading.value = false }
function clearFilters() { word.value = start.value = end.value = ''; kind.value = 0; datesVisible.value = false }
function open(sessionId?: string, saved = false, query = '') {
  stop()
  favorites.value = saved
  clearFilters()
  scope.value = sessionId || '*'
  word.value = query
  lastPosition = 0
  visible.value = true
  refresh()
}
function resume() { visible.value = true }
function onOpened() {
  if (scroll.value) scroll.value.scrollTop = lastPosition
  if (!lastPosition) queryInput.value?.focus()
}
function refresh() {
  stop()
  rows.value = []
  cursor = undefined
  hasMore.value = false
  error.value = ''
  loading.value = true
  timer = window.setTimeout(() => load(false), 150)
}
watch([word, scope, kind, start, end], () => {
  if (visible.value && !favorites.value) {
    lastPosition = 0
    if (scroll.value) scroll.value.scrollTop = 0
    refresh()
  }
})
watch(() => chat.recalledIds, (ids) => { rows.value = rows.value.filter((m) => !m.messageId || !ids[m.messageId]) }, { deep: true })
watch(() => new Set(chat.sessions.map((s) => s.sessionId)), (allowed) => {
  rows.value = rows.value.filter((m) => allowed.has(String(m.sessionId)))
  if (scope.value !== '*' && !allowed.has(scope.value)) scope.value = '*'
})
onBeforeUnmount(stop)
defineExpose({ open, resume })

async function load(append: boolean) {
  if (append && loading.value) return
  loading.value = true
  retryable.value = false
  const request = new AbortController()
  controller = request
  const query = word.value.trim()
  try {
    if (!favorites.value) {
      if (Array.from(query).length === 1 && scope.value === '*') throw new Error('搜索单个字时，请先选择一个会话。')
      if (start.value && end.value && end.value < start.value) throw new Error('请检查日期范围。')
    }
    retryable.value = true
    const time = (day: string) => Date.parse(day + 'T00:00:00+08:00')
    const page = favorites.value ? await getFavorites(cursor, request.signal) : await searchMessages({
      sessionId: scope.value === '*' ? undefined : scope.value, keyword: query,
      types: kind.value ? [kind.value - 1] : undefined, cursor,
      from: start.value ? new Date(time(start.value)).toISOString() : undefined,
      toExclusive: end.value ? new Date(time(end.value) + 86400000).toISOString() : undefined
    }, request.signal)
    if (request.signal.aborted) return
    rows.value = append ? [...rows.value, ...page.items] : page.items
    cursor = page.nextCursor
    hasMore.value = page.hasMore
  } catch (e) {
    if (!request.signal.aborted) error.value = e instanceof Error ? e.message : '加载失败，请重试'
  } finally { if (!request.signal.aborted && controller === request) loading.value = false }
}
function locate(msg: MessageResponse) {
  lastPosition = scroll.value?.scrollTop || 0
  visible.value = false
  emit('locate', String(msg.messageId), String(msg.sessionId))
}
async function remove(msg: MessageResponse) {
  try {
    await setFavorite(String(msg.messageId), false)
    rows.value = rows.value.filter((r) => r.messageId !== msg.messageId)
    if (!rows.value.length && hasMore.value) await nextTick(refresh)
    ElMessage.success('已取消收藏')
  } catch { /* HTTP error is reported by the shared interceptor */ }
}
</script>

<style lang="scss">
@use '@/assets/styles/variables.scss' as *;
.conversation-search {
  .el-drawer__header { margin: 0; padding: 21px 22px 15px; color: $text-primary; }
  .el-drawer__title { font-weight: 600; font-size: 19px; }
  .el-drawer__body { display: flex; flex-direction: column; min-height: 0; padding: 0; }
}
</style>
<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;
.filters { display: grid; padding: 0 20px 15px; gap: 12px; border-bottom: 1px solid $border-light; }
.filter-row, .dates, .types, .caption, .hit, .open-hit, .hit-top { display: flex; align-items: center; gap: 9px; min-width: 0; }
.filter-row .el-select { min-width: 0; }
.dates {
  color: $text-muted; font-size: 12px; gap: 6px;
  input { width: 0; min-width: 0; flex: 1; color: $text-primary; border: 1px solid $border-light; border-radius: 7px; padding: 7px 4px; font: inherit; }
}
.types { background: $bg-chat; padding: 4px; border-radius: 10px; gap: 2px;
  button { cursor: pointer; font: inherit; font-size: 13px; color: $text-secondary; padding: 6px 0; border-radius: 7px; border: 0; background: transparent; flex: 1;
    &:hover { color: $brand-primary; }
    &.chosen { background: white; color: $brand-primary; font-weight: 600; box-shadow: 0 1px 3px #13363217; }
  }
}
.caption { color: $text-muted; font-size: 12px; padding: 10px 21px 4px; justify-content: space-between; min-height: 40px; }
.hits { flex: 1; min-height: 0; overflow-y: auto; padding: 0 10px 20px; }
.hit { margin-block: 3px; border-radius: $radius; &:hover { background: $bg-list-hover; } }
.open-hit {
  flex: 1; border: 0; background: transparent; text-align: left; padding: 13px 11px; cursor: pointer;
  align-items: flex-start; color: $text-primary; border-radius: $radius;
  .details { flex: 1; min-width: 0; }
  .hit-top {
    justify-content: space-between; gap: 7px;
    b { @include truncate; font-size: 14px; font-weight: 600; }
    time { white-space: nowrap; font-size: 11px; color: $text-muted; }
  }
  .snippet { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; word-break: break-word; font-size: 13px; color: $text-secondary; line-height: 1.6; margin-top: 4px; }
  mark { background: #cef5ea; color: #026457; }
}
.star { color: $brand-warning; margin-right: 6px; font-size: 20px; }
.skeleton { padding: 16px; }
.empty {
  color: $text-secondary; text-align: center; padding: 12vh 14px;
  .el-icon { font-size: 24px; color: $brand-primary; background: $bg-list-active; border-radius: 50%; width: 54px; height: 54px; }
  strong { margin-top: 12px; display: block; font-size: 16px; color: $text-primary; }
  p { font-size: 13px; margin-top: 7px; }
}
.more { padding: 12px; text-align: center; }
</style>
