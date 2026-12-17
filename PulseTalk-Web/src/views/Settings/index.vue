<template>
  <div class="settings-page workspace-page">
    <div class="workspace-shell">
      <header class="page-heading">
        <div>
          <h1>设置</h1>
          <p>管理个人资料与实时连接。</p>
        </div>
      </header>

      <el-card shadow="never" class="setting-card surface">
        <template #header>
          <div class="card-title"><el-icon><User /></el-icon>个人资料</div>
        </template>

        <div class="profile-row">
          <MediaAvatar :size="68" :src="userStore.userInfo?.avatar || undefined">
            {{ getAvatarInitial(userStore.userInfo?.nickname) }}
          </MediaAvatar>
          <div class="profile-meta">
            <div class="name">{{ userStore.userInfo?.nickname }}</div>
            <div class="email">{{ userStore.userInfo?.email }}</div>
            <div class="uid">用户 ID：{{ userStore.userId }}</div>
          </div>
          <div class="avatar-upload">
            <el-button :icon="Camera" :loading="uploading" @click="triggerUpload">更换头像</el-button>
            <input
              ref="avatarInputRef"
              type="file"
              accept="image/*"
              class="hidden-file"
              @change="handleAvatarChange"
            />
          </div>
        </div>
      </el-card>

      <ModelSettings />

      <el-card shadow="never" class="setting-card surface">
        <template #header>
          <div class="card-title"><el-icon><Connection /></el-icon>实时连接</div>
        </template>

        <el-descriptions :column="1" border class="info-table">
          <el-descriptions-item label="连接状态">
            <el-tag :type="wsStore.isConnected ? 'success' : 'warning'">
              {{ statusLabels[wsStore.status] }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="当前地址">
            {{ wsStore.connectedUrl || userStore.userInfo?.nettyUri || '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="最近错误">
            {{ wsStore.lastError || '无' }}
          </el-descriptions-item>
        </el-descriptions>

        <div class="ws-actions actions">
          <el-button type="primary" plain :icon="Refresh" :loading="reconnecting" @click="reconnectWs">
            刷新路由并重连 WebSocket
          </el-button>
          <el-button type="danger" plain @click="handleLogout">退出登录</el-button>
        </div>
      </el-card>
    </div>
  </div>
</template>

<script setup lang="ts">
import ModelSettings from './ModelSettings.vue'
import { Camera, Connection, Refresh, User } from '@element-plus/icons-vue'
import MediaAvatar from '@/components/MediaAvatar.vue'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useWebSocket } from '@/composables/useWebSocket'
import { useChatStore } from '@/stores/chat'
import { useFriendStore } from '@/stores/friend'
import { useUserStore } from '@/stores/user'
import { useWebSocketStore } from '@/stores/websocket'
import { getAvatarInitial } from '@/utils/format'

const statusLabels = {
  connected: '已连接',
  connecting: '连接中',
  reconnecting: '正在重连',
  disconnected: '未连接'
}
const router = useRouter()
const userStore = useUserStore()
const wsStore = useWebSocketStore()
const chatStore = useChatStore()
const friendStore = useFriendStore()
const ws = useWebSocket()

const avatarInputRef = ref<HTMLInputElement>()
const uploading = ref(false)
const reconnecting = ref(false)

function triggerUpload() {
  avatarInputRef.value?.click()
}

async function handleAvatarChange(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return

  uploading.value = true
  try {
    await userStore.changeAvatar(file)
    ElMessage.success('头像更新成功')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '头像更新失败')
  } finally {
    uploading.value = false
  }
}

async function reconnectWs() {
  reconnecting.value = true
  try {
    ws.disconnect()
    const uri = await userStore.getLatestNettyUri()
    ws.setup(uri)
    ElMessage.success('已发起重新连接')
  } finally {
    reconnecting.value = false
  }
}

async function handleLogout() {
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

.setting-card {
  margin-bottom: 20px;
  --el-card-padding: clamp(16px, 3vw, 24px);
}
.card-title {
  display: flex;
  align-items: center;
  gap: 10px;
  font-weight: 600;
  font-size: 17px;
  .el-icon { color: $brand-primary; font-size: 21px; }
}
.profile-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 16px;
}
.profile-meta {
  flex: 1;
  min-width: 145px;
  .name { font-size: 19px; font-weight: 600; }
  .email { margin-top: 3px; color: $text-secondary; }
  .uid { margin-top: 2px; font-size: 13px; color: $text-muted; }
}
.hidden-file { display: none; }
.ws-actions { margin-top: 20px; justify-content: space-between; }
@media (max-width: 520px) {
  .ws-actions .el-button, .avatar-upload, .avatar-upload .el-button { width: 100%; }
}
</style>
