<template>
  <div class="session-panel list-panel">
    <div class="panel-header">
      <h1>消息</h1>
      <div class="inbox-actions">
        <el-button text circle :icon="Clock" title="搜索聊天记录" aria-label="搜索全部聊天记录" @click="emit('search')" />
        <el-button text circle :icon="Star" title="我的收藏" aria-label="我的收藏" @click="emit('favorites')" />
      <el-dropdown trigger="click" @command="handleAction">
        <el-button :icon="Plus" type="primary" aria-label="新建对话或群聊" title="新建对话/群聊" />
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="addFriend">添加好友</el-dropdown-item>
            <el-dropdown-item command="createGroup">发起群聊</el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
      </div>
    </div>

    <div class="panel-search">
      <el-input
        v-model="keyword"
        placeholder="搜索会话或好友"
        aria-label="搜索会话或好友"
        clearable
        size="default"
        :prefix-icon="Search"
      />
    </div>

    <button v-if="keyword.trim()" type="button" class="full-search" @click="emit('search', keyword.trim())">
      <el-icon><Search /></el-icon><span>在聊天记录中搜索“{{ keyword.trim() }}”</span>
    </button>

    <div v-loading="chatStore.loadingSessions" class="session-list panel-items">
      <button
        type="button"
        v-for="item in filteredSessions"
        :key="item.sessionId"
        class="session-item panel-item"
        :class="{ active: item.sessionId === chatStore.activeSessionId }"
        :aria-pressed="item.sessionId === chatStore.activeSessionId"
        @click="select(item.sessionId)"
      >
        <div class="avatar-box">
          <ChatAvatar
            :size="46"
            :name="item.name"
            :src="item.avatar"
            :is-ai="item.sessionType === SessionType.ROBOT"
            :is-group="item.sessionType === SessionType.GROUP"
          />
          <span v-if="item.unreadCount > 0" class="unread-badge">
            {{ item.unreadCount > 99 ? '99+' : item.unreadCount }}
          </span>
        </div>

        <div class="item-meta">
          <div class="session-top">
            <div class="item-name">
              <span class="name">{{ item.name }}</span>
              <span v-if="item.sessionType === SessionType.ROBOT" class="tag ai">AI</span>
              <span v-else-if="item.sessionType === SessionType.GROUP" class="tag group">群</span>
            </div>
            <span class="time">{{ item.lastTimestamp ? formatShortTime(item.lastTimestamp) : '' }}</span>
          </div>
          <div class="item-preview">{{ item.lastMessage || '暂无消息' }}</div>
        </div>
      </button>

      <div v-if="!chatStore.loadingSessions && filteredSessions.length === 0" class="empty-tip">
        <el-empty :description="keyword ? '没有匹配的会话' : '暂无会话，点击 + 添加好友'" :image-size="68" />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import ChatAvatar from './ChatAvatar.vue'
import { computed, ref } from 'vue'
import { Plus, Search, Clock, Star } from '@element-plus/icons-vue'
import { useChatStore } from '@/stores/chat'
import { SessionType } from '@/types/session'
import { formatShortTime } from '@/utils/format'

const emit = defineEmits<{
  search: [keyword?: string]
  favorites: []
  select: []
  addFriend: []
  createGroup: []
}>()

const chatStore = useChatStore()
const keyword = ref('')

const filteredSessions = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  if (!q) return chatStore.sessions
  return chatStore.sessions.filter(
    (s) => s.name.toLowerCase().includes(q) || s.lastMessage.toLowerCase().includes(q)
  )
})

function select(id: string) {
  emit('select')
  chatStore.selectSession(id)
}

function handleAction(cmd: string) {
  if (cmd === 'addFriend') emit('addFriend')
  if (cmd === 'createGroup') emit('createGroup')
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.full-search { display: flex; gap: 7px; align-items: center; padding: 10px; min-width: 0; border: none; color: $brand-primary; background: $bg-list-hover; border-radius: 9px; margin: 0 14px 6px; cursor: pointer;
  span { @include truncate; }
  &:hover { background: $bg-list-active; }
}
.inbox-actions { display: flex; align-items: center; gap: 3px;
  .el-button { margin-left: 0; font-size: 17px; }
  .el-dropdown { margin-left: 5px; }
}
.avatar-box {
  position: relative;
  flex: none;
  .unread-badge {
    position: absolute;
    top: -4px;
    right: -4px;
    min-width: 18px;
    height: 18px;
    padding: 0 5px;
    border-radius: 9px;
    background: $brand-danger;
    color: #fff;
    font-size: 11px;
    font-weight: 600;
    line-height: 18px;
    text-align: center;
    box-shadow: 0 0 0 2px $bg-list;
  }
}

.session-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.tag {
  font-size: 11px;
  padding: 1px 5px;
  border-radius: 5px;
  flex: none;
  &.ai { color: #6552b7; background: #eeeaff; }
  &.group { color: #3462a3; background: #e4eeff; }
}
.time { font-size: 12px; color: $text-muted; flex: none; }
.empty-tip { padding-top: 40px; }
</style>
