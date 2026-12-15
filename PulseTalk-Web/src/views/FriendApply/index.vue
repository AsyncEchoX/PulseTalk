<template>
  <div class="apply-page workspace-page">
    <div class="workspace-shell">
      <div class="page-heading">
        <div>
          <h1>好友申请</h1>
          <p>处理收到的申请，查看已发出申请的进度。</p>
        </div>
        <div class="actions">
          <el-button :icon="Refresh" :loading="friendStore.loadingApplies" @click="refreshAll">刷新列表</el-button>
          <el-button type="primary" :icon="Plus" @click="addFriendVisible = true">添加好友</el-button>
        </div>
      </div>

      <div v-loading="friendStore.loadingApplies" class="apply-list surface">
        <div v-for="item in friendStore.applications" :key="`${item.userId}_${item.time}`" class="apply-card">
          <div class="apply-left">
            <MediaAvatar :size="46" :src="item.avatar || undefined">
              {{ getAvatarInitial(item.nickname) }}
            </MediaAvatar>
            <div class="apply-info">
              <div class="apply-name">
                <span>{{ item.nickname || item.userId }}</span>
                <el-tag size="small" :type="item.isReceiver === 1 ? 'primary' : 'info'">
                  {{ item.isReceiver === 1 ? '收到的申请' : '发出的申请' }}
                </el-tag>
                <el-tag size="small" :type="statusTagType(item.status)">
                  {{ APPLICATION_STATUS_TEXT[item.status] || `状态(${item.status})` }}
                </el-tag>
              </div>
              <div class="apply-msg">附言：{{ item.msg || '请求添加好友' }}</div>
              <div class="apply-time">更新时间：{{ item.time?.replace('T', ' ') }}</div>
            </div>
          </div>

          <div
            class="apply-actions actions"
            v-if="
              item.isReceiver === 1 &&
              (item.status === FriendApplicationStatusEnum.UNREAD ||
                item.status === FriendApplicationStatusEnum.READ)
            "
          >
            <el-button
              v-if="item.status === FriendApplicationStatusEnum.UNREAD"
              :loading="actingId === item.userId"
              @click="markRead(item.userId)"
            >
              标为已读
            </el-button>
            <el-button
              type="success"
              :loading="actingId === item.userId"
              @click="accept(item.userId)"
            >
              同意
            </el-button>
            <el-button
              type="danger"
              plain
              :loading="actingId === item.userId"
              @click="reject(item.userId)"
            >
              拒绝
            </el-button>
          </div>
        </div>

        <el-empty
          v-if="!friendStore.loadingApplies && friendStore.applications.length === 0"
          description="暂无好友申请记录"
          :image-size="88"
        />
      </div>
    </div>
    <AddFriendDialog v-model="addFriendVisible" @sent="refreshAll" />
  </div>
</template>

<script setup lang="ts">
import { Plus, Refresh } from '@element-plus/icons-vue'
import MediaAvatar from '@/components/MediaAvatar.vue'
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AddFriendDialog from '@/components/contact/AddFriendDialog.vue'
import { useChatStore } from '@/stores/chat'
import { useFriendStore } from '@/stores/friend'
import { APPLICATION_STATUS_TEXT, FriendApplicationStatusEnum } from '@/types/friend'
import { getAvatarInitial } from '@/utils/format'

const router = useRouter()
const friendStore = useFriendStore()
const chatStore = useChatStore()
const addFriendVisible = ref(false)
const actingId = ref('')

onMounted(() => {
  refreshAll()
})

async function refreshAll() {
  await Promise.all([friendStore.fetchApplications(), friendStore.fetchUnreadCount()])
}

function statusTagType(status: number) {
  switch (status) {
    case FriendApplicationStatusEnum.UNREAD:
      return 'warning'
    case FriendApplicationStatusEnum.ACCEPTED:
      return 'success'
    case FriendApplicationStatusEnum.REJECTED:
      return 'danger'
    case FriendApplicationStatusEnum.EXPIRED:
      return 'info'
    default:
      return 'info'
  }
}

async function markRead(senderId: string) {
  actingId.value = senderId
  try {
    await friendStore.handleApplication([senderId], FriendApplicationStatusEnum.READ)
    ElMessage.success('已标为已读')
  } finally {
    actingId.value = ''
  }
}

async function accept(senderId: string) {
  actingId.value = senderId
  try {
    const res = await friendStore.handleApplication([senderId], FriendApplicationStatusEnum.ACCEPTED)
    await chatStore.initSessions()
    ElMessage.success('已同意好友申请，会话已建立')
    if (res && typeof res === 'object' && 'sessionId' in res && res.sessionId) {
      await chatStore.selectSession(res.sessionId)
      router.push({ path: '/chat', state: { openConversation: true } })
    }
  } finally {
    actingId.value = ''
  }
}

async function reject(senderId: string) {
  actingId.value = senderId
  try {
    await friendStore.handleApplication([senderId], FriendApplicationStatusEnum.REJECTED)
    ElMessage.success('已拒绝好友申请')
  } finally {
    actingId.value = ''
  }
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.apply-list { overflow: hidden; }
.apply-list.el-loading-parent--relative { min-height: 150px; }
.apply-card {
  padding: 22px 24px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  transition: background-color .16s;
  &:hover { background: $bg-list-hover; }
  & + & { border-top: 1px solid $border-light; }
}
.apply-left { display: flex; align-items: flex-start; gap: 14px; min-width: 0; }
.apply-name {
  font-size: 16px;
  font-weight: 600;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.apply-msg { margin-top: 6px; color: $text-secondary; }
.apply-time { margin-top: 4px; font-size: 12px; color: $text-muted; }
.apply-actions { flex: none; }
@media (max-width: $mobile) {
  .apply-card { flex-direction: column; align-items: stretch; padding: 18px 14px; }
  .apply-actions { justify-content: flex-end; gap: 6px; }
  .apply-actions .el-button { padding-inline: 12px; }
}
</style>
