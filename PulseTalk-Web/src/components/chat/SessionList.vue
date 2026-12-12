<template>
  <div class="session-panel">
    <div class="panel-header">
      <el-input
        v-model="keyword"
        placeholder="搜索会话或好友"
        clearable
        size="default"
        :prefix-icon="Search"
      />
      <el-dropdown trigger="click" @command="handleAction">
        <el-button :icon="Plus" circle size="default" title="新建对话/群聊" />
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="addFriend">添加好友</el-dropdown-item>
            <el-dropdown-item command="createGroup">发起群聊</el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </div>

    <div v-loading="chatStore.loadingSessions" class="session-list">
      <div
        v-for="item in filteredSessions"
        :key="item.sessionId"
        class="session-item"
        :class="{ active: item.sessionId === chatStore.activeSessionId }"
        @click="chatStore.selectSession(item.sessionId)"
      >
        <div class="avatar-box">
          <MediaAvatar
            :size="42"
            :src="item.avatar || undefined"
            :class="{
              'ai-avatar': item.sessionType === SessionType.ROBOT,
              'group-avatar': item.sessionType === SessionType.GROUP
            }"
          >
            {{ item.sessionType === SessionType.ROBOT ? 'AI' : getAvatarInitial(item.name) }}
          </MediaAvatar>
          <span v-if="item.unreadCount > 0" class="unread-badge">
            {{ item.unreadCount > 99 ? '99+' : item.unreadCount }}
          </span>
        </div>

        <div class="session-body">
          <div class="session-top">
            <div class="session-title">
              <span class="name">{{ item.name }}</span>
              <span v-if="item.sessionType === SessionType.ROBOT" class="tag ai">AI</span>
              <span v-else-if="item.sessionType === SessionType.GROUP" class="tag group">群</span>
            </div>
            <span class="time">{{ item.lastTimestamp ? formatShortTime(item.lastTimestamp) : '' }}</span>
          </div>
          <div class="session-preview">{{ item.lastMessage || '暂无消息' }}</div>
        </div>
      </div>

      <div v-if="!chatStore.loadingSessions && filteredSessions.length === 0" class="empty-tip">
        <el-empty description="暂无匹配的会话" :image-size="68" />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import MediaAvatar from '@/components/MediaAvatar.vue'
import { computed, ref } from 'vue'
import { Plus, Search } from '@element-plus/icons-vue'
import { useChatStore } from '@/stores/chat'
import { SessionType } from '@/types/session'
import { formatShortTime, getAvatarInitial } from '@/utils/format'

const emit = defineEmits<{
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

function handleAction(cmd: string) {
  if (cmd === 'addFriend') emit('addFriend')
  if (cmd === 'createGroup') emit('createGroup')
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.session-panel {
  width: 296px;
  flex-shrink: 0;
  background: $bg-list;
  border-right: 1px solid $border-light;
  display: flex;
  flex-direction: column;
  height: 100%;
}

.panel-header {
  padding: 14px 12px;
  border-bottom: 1px solid $border-light;
  background: $bg-white;
  display: flex;
  align-items: center;
  gap: 8px;
}

.session-list {
  flex: 1;
  overflow-y: auto;
  padding: 6px;
}

.session-item {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 10px 10px;
  border-radius: 10px;
  cursor: pointer;
  transition: background-color 0.15s ease;

  &:hover {
    background: $bg-list-hover;
  }

  &.active {
    background: $bg-list-active;
  }
}

.avatar-box {
  position: relative;
  flex-shrink: 0;

  .ai-avatar {
    background: linear-gradient(135deg, #6366f1, #3b82f6);
    color: #fff;
    font-weight: 700;
  }

  .group-avatar {
    background: linear-gradient(135deg, #10b981, #059669);
    color: #fff;
    font-weight: 600;
  }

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

.session-body {
  flex: 1;
  min-width: 0;
}

.session-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.session-title {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;

  .name {
    font-size: 14px;
    font-weight: 600;
    color: $text-primary;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .tag {
    font-size: 10px;
    padding: 1px 5px;
    border-radius: 4px;
    font-weight: 600;
    flex-shrink: 0;

    &.ai {
      background: #eef2ff;
      color: #4f46e5;
    }

    &.group {
      background: #ecfdf5;
      color: #059669;
    }
  }
}

.time {
  font-size: 11.5px;
  color: $text-muted;
  flex-shrink: 0;
}

.session-preview {
  margin-top: 4px;
  font-size: 12.5px;
  color: $text-secondary;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.empty-tip {
  padding-top: 48px;
}
</style>
