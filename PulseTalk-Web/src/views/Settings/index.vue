<template>
  <div class="settings-page">
    <div class="settings-shell">
      <h2>账号与连接设置</h2>

      <el-card shadow="never" class="setting-card">
        <template #header>
          <div class="card-title">个人资料</div>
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
            <el-button :loading="uploading" @click="triggerUpload">更换头像 (MinIO)</el-button>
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

      <el-card shadow="never" class="setting-card">
        <template #header>
          <div class="card-title">WebSocket 实时通信状态</div>
        </template>

        <el-descriptions :column="1" border>
          <el-descriptions-item label="连接状态">
            <el-tag :type="wsStore.isConnected ? 'success' : 'warning'">
              {{ wsStore.status }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="当前地址">
            {{ wsStore.connectedUrl || userStore.userInfo?.nettyUri || '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="最近错误">
            {{ wsStore.lastError || '无' }}
          </el-descriptions-item>
        </el-descriptions>

        <div class="ws-actions">
          <el-button type="primary" plain :loading="reconnecting" @click="reconnectWs">
            刷新路由并重连 WebSocket
          </el-button>
          <el-button type="danger" plain @click="handleLogout">退出登录</el-button>
        </div>
      </el-card>
    </div>
  </div>
</template>

<script setup lang="ts">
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

.settings-page {
  flex: 1;
  height: 100%;
  background: $bg-chat;
  padding: 24px 32px;
  overflow-y: auto;
}

.settings-shell {
  max-width: 720px;

  h2 {
    margin: 0 0 18px;
    font-size: 20px;
  }
}

.setting-card {
  margin-bottom: 18px;
  border-radius: 12px;

  .card-title {
    font-weight: 600;
  }
}

.profile-row {
  display: flex;
  align-items: center;
  gap: 16px;

  .profile-meta {
    flex: 1;

    .name {
      font-size: 17px;
      font-weight: 600;
    }

    .email {
      margin-top: 3px;
      font-size: 13px;
      color: $text-secondary;
    }

    .uid {
      margin-top: 2px;
      font-size: 12px;
      color: $text-muted;
    }
  }
}

.hidden-file {
  display: none;
}

.ws-actions {
  margin-top: 16px;
  display: flex;
  gap: 10px;
}
</style>
