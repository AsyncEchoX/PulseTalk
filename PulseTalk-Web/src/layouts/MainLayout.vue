<template>
  <div class="main-layout">
    <aside class="nav-rail">
      <div class="nav-top">
        <div
          class="self-avatar-wrap"
          :title="`${userStore.userInfo?.nickname || '我'} (${wsStatusText})`"
          @click="router.push('/settings')"
        >
          <MediaAvatar
            :size="42"
            :src="userStore.userInfo?.avatar || undefined"
            class="self-avatar"
          >
            {{ getAvatarInitial(userStore.userInfo?.nickname) }}
          </MediaAvatar>
          <span class="ws-dot" :class="ws.status.value" />
        </div>

        <nav class="nav-items">
          <button
            type="button"
            class="nav-btn"
            :class="{ active: route.path.startsWith('/chat') }"
            title="消息"
            @click="router.push('/chat')"
          >
            <el-badge
              :value="chatStore.totalUnreadCount"
              :hidden="chatStore.totalUnreadCount <= 0"
              :max="99"
            >
              <el-icon :size="22"><ChatDotRound /></el-icon>
            </el-badge>
            <span>消息</span>
          </button>

          <button
            type="button"
            class="nav-btn"
            :class="{ active: route.path.startsWith('/contact') }"
            title="联系人"
            @click="router.push('/contact')"
          >
            <el-icon :size="22"><User /></el-icon>
            <span>联系人</span>
          </button>

          <button
            type="button"
            class="nav-btn"
            :class="{ active: route.path.startsWith('/apply') }"
            title="好友申请"
            @click="router.push('/apply')"
          >
            <el-badge
              :value="friendStore.unreadApplyCount"
              :hidden="friendStore.unreadApplyCount <= 0"
              :max="99"
            >
              <el-icon :size="22"><Bell /></el-icon>
            </el-badge>
            <span>申请</span>
          </button>

          <button
            type="button"
            class="nav-btn"
            :class="{ active: route.path.startsWith('/settings') }"
            title="设置"
            @click="router.push('/settings')"
          >
            <el-icon :size="22"><Setting /></el-icon>
            <span>设置</span>
          </button>
        </nav>
      </div>

      <div class="nav-bottom">
        <button
          type="button"
          class="nav-btn logout-btn"
          title="退出登录"
          @click="handleLogout"
        >
          <el-icon :size="20"><SwitchButton /></el-icon>
          <span>退出</span>
        </button>
      </div>
    </aside>

    <main class="main-stage">
      <router-view />
    </main>
  </div>
</template>

<script setup lang="ts">
import MediaAvatar from '@/components/MediaAvatar.vue'
import { computed, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Bell, ChatDotRound, Setting, SwitchButton, User } from '@element-plus/icons-vue'
import { useWebSocket } from '@/composables/useWebSocket'
import { useChatStore } from '@/stores/chat'
import { useFriendStore } from '@/stores/friend'
import { useUserStore } from '@/stores/user'
import { getAvatarInitial } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const chatStore = useChatStore()
const friendStore = useFriendStore()
const ws = useWebSocket()

const wsStatusText = computed(() => {
  switch (ws.status.value) {
    case 'connected':
      return '实时连接正常'
    case 'connecting':
      return '正在连接...'
    case 'reconnecting':
      return '断线重连中...'
    default:
      return '未连接'
  }
})

onMounted(async () => {
  ws.setup(userStore.userInfo?.nettyUri)
  await Promise.all([
    chatStore.initSessions(),
    friendStore.fetchUnreadCount(),
    userStore.refreshProfile()
  ])
})

onUnmounted(() => {
  ws.disconnect()
})

async function handleLogout() {
  const confirmed = await ElMessageBox.confirm('确定要退出当前账号吗？', '退出登录', {
    confirmButtonText: '确定退出',
    cancelButtonText: '取消',
    type: 'warning'
  })
    .then(() => true)
    .catch(() => false)
  if (!confirmed) return

  ws.disconnect()
  await userStore.logout(true)
  chatStore.reset()
  friendStore.reset()
  ElMessage.success('已退出登录')
  router.replace('/login')
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.main-layout {
  width: 100vw;
  height: 100vh;
  display: flex;
  overflow: hidden;
  background: $bg-chat;
}

.nav-rail {
  width: 68px;
  flex-shrink: 0;
  background: $bg-sidebar;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: space-between;
  padding: 18px 0 16px;
  user-select: none;
}

.nav-top {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 24px;
  width: 100%;
}

.self-avatar-wrap {
  position: relative;
  cursor: pointer;

  .self-avatar {
    background: $brand-primary;
    color: #fff;
    font-weight: 600;
    border: 2px solid rgba(255, 255, 255, 0.2);
  }

  .ws-dot {
    position: absolute;
    right: 0;
    bottom: 0;
    width: 11px;
    height: 11px;
    border-radius: 50%;
    border: 2px solid $bg-sidebar;
    background: #9ca3af;

    &.connected {
      background: $brand-success;
    }

    &.connecting,
    &.reconnecting {
      background: $brand-warning;
    }

    &.disconnected {
      background: $brand-danger;
    }
  }
}

.nav-items,
.nav-bottom {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  width: 100%;
}

.nav-btn {
  width: 52px;
  height: 52px;
  border: none;
  border-radius: 12px;
  background: transparent;
  color: #9ca3af;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  cursor: pointer;
  transition: all 0.16s ease;

  span {
    font-size: 11px;
    line-height: 1;
  }

  &:hover {
    background: $bg-sidebar-hover;
    color: #e5e7eb;
  }

  &.active {
    background: $bg-sidebar-active;
    color: #ffffff;
  }

  &.logout-btn:hover {
    color: #fca5a5;
  }
}

.main-stage {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: flex;
  overflow: hidden;
  background: $bg-white;
}
</style>
