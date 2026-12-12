<template>
  <div class="main-layout">
    <aside class="nav-rail">
      <div class="nav-top">
        <img class="rail-mark" src="/pulse.svg" alt="脉语 PulseTalk" />
        <nav class="nav-items" aria-label="主导航">
          <button
            type="button"
            class="nav-btn"
            :class="{ active: route.path.startsWith('/chat') }"
            :aria-current="route.path === '/chat' ? 'page' : undefined"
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
            :aria-current="route.path === '/contact' ? 'page' : undefined"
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
            :aria-current="route.path === '/apply' ? 'page' : undefined"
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
            :aria-current="route.path === '/settings' ? 'page' : undefined"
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
        </button>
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

.main-layout, .main-stage {
  display: flex;
  height: 100%;
  overflow: hidden;
}
.main-stage { flex: 1; min-width: 0; min-height: 0; }
.nav-rail, .nav-top, .nav-bottom, .nav-items, .nav-btn {
  display: flex;
  flex-direction: column;
  align-items: center;
}
.nav-rail {
  width: 82px;
  flex: none;
  background: $bg-sidebar;
  justify-content: space-between;
  padding: 18px 0 14px;
  overflow: auto;
  gap: 14px;
  :focus-visible { outline-color: #9df2dc; }
}
.rail-mark { width: 40px; height: 40px; filter: brightness(1.2); }
.nav-top { gap: 32px; }
.nav-items, .nav-bottom { gap: 10px; }
.self-avatar-wrap {
  background: none;
  padding: 0;
  border-radius: 50%;
  border: 0;
  position: relative;
  .ws-dot {
    position: absolute;
    right: 0;
    bottom: 0;
    width: 13px;
    height: 13px;
    border-radius: 50%;
    border: 2px solid $bg-sidebar;
    background: #ffa397;
    &.connected { background: #4ee8ae; }
    &.connecting, &.reconnecting { background: #ffc04d; }
  }
  &:hover { box-shadow: 0 0 0 3px $bg-sidebar-active; }
}
.nav-btn {
  width: 58px;
  height: 60px;
  border: none;
  border-radius: 14px;
  background: transparent;
  color: #bfd4d1;
  justify-content: center;
  gap: 5px;
  font-size: 12px;
  line-height: 1.25;
  .el-badge { display: flex; }
  &:hover { background: $bg-sidebar-hover; color: white; }
  &.active { background: $bg-sidebar-active; color: white; }
  &.logout-btn:hover { color: #ffa397; }
}
@media (max-width: $mobile) {
  .main-layout { flex-direction: column-reverse; }
  .nav-rail {
    width: 100%;
    flex-direction: row;
    gap: 0;
    padding: 4px 4px calc(4px + env(safe-area-inset-bottom));
    background: white;
    border-top: 1px solid $border-light;
  }
  .rail-mark, .self-avatar-wrap { display: none; }
  .nav-top, .nav-items, .nav-bottom { display: contents; }
  .nav-rail :focus-visible { outline-color: $brand-primary; outline-offset: -3px; }
  .nav-btn {
    flex: 1;
    height: 52px;
    gap: 3px;
    color: $text-secondary;
    &:hover { background: $bg-list-hover; color: $text-primary; }
    &.active { background: transparent; color: $brand-primary; font-weight: 700; }
    &.logout-btn:hover { color: $brand-danger; }
  }
  .main-layout:has(.chat-page.show-detail) .nav-rail { display: none; }
}
@media (min-width: 741px) and (max-height: 535px) {
  .rail-mark { display: none; }
  .nav-rail, .nav-items, .nav-bottom { gap: 4px; }
  .nav-btn { height: 48px; }
}
</style>
