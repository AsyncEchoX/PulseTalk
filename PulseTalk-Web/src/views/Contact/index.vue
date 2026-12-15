<template>
  <div class="contact-page split-page" :class="{ 'show-detail': showDetail }">
    <div class="contact-list-panel list-panel">
      <div class="panel-header">
        <h1>联系人</h1>
        <el-button :icon="Plus" type="primary" title="添加好友" @click="addFriendVisible = true">
          添加好友
        </el-button>
      </div>
      <div class="panel-search">
        <el-input
          v-model="searchKey"
          placeholder="筛选好友"
          clearable
          :prefix-icon="Search"
          @input="handleFilter"
        />
      </div>

      <div class="sub-actions">
        <el-button link :icon="ChatLineRound" type="primary" @click="createGroupVisible = true">发起群聊</el-button>
        <el-button link :loading="friendStore.loadingFriends" :icon="Refresh" type="info" @click="friendStore.fetchFriends(searchKey.trim())">刷新列表</el-button>
      </div>

      <div v-loading="friendStore.loadingFriends" class="friend-list panel-items">
        <button
          type="button"
          v-for="item in friendStore.friends"
          :key="item.userId"
          class="friend-item panel-item"
          :class="{ active: selectedId === item.userId }"
          :aria-pressed="selectedId === item.userId"
          @click="openFriend(item.userId)"
        >
          <MediaAvatar :size="46" :src="item.avatar || undefined">
            {{ getAvatarInitial(item.nickname) }}
          </MediaAvatar>
          <div class="item-meta">
            <div class="item-name">
              <span>{{ item.nickname }}</span>
              <el-tag v-if="item.status === FriendStatusEnum.BLOCKED" size="small" type="danger">
                已拉黑
              </el-tag>
            </div>
            <div class="item-preview">{{ item.signature || '暂无个性签名' }}</div>
          </div>
        </button>

        <div v-if="!friendStore.loadingFriends && friendStore.friends.length === 0" class="empty-tip">
          <el-empty :description="searchKey ? '没有匹配的好友' : '暂无好友，点击右上角添加好友'" :image-size="68" />
        </div>
      </div>
    </div>

    <div class="detail-stage detail-pane">
      <el-button class="back-btn" :icon="ArrowLeft" text @click="showDetail = false">返回联系人</el-button>
      <div v-if="detail" v-loading="friendStore.loadingDetail" class="detail-card surface">
        <div class="detail-header">
          <MediaAvatar :size="68" :src="detail.avatar || undefined">
            {{ getAvatarInitial(detail.nickname) }}
          </MediaAvatar>
          <div>
            <h2>{{ detail.nickname }}</h2>
            <p class="uid">ID: {{ detail.userId }}</p>
            <el-tag size="small" :type="detail.status === FriendStatusEnum.BLOCKED ? 'danger' : 'success'">
              {{ statusText(detail.status) }}
            </el-tag>
          </div>
        </div>

        <el-descriptions :column="1" border class="info-table">
          <el-descriptions-item label="邮箱">{{ detail.email || '未设置' }}</el-descriptions-item>
          <el-descriptions-item label="手机号">{{ detail.phone || '未绑定' }}</el-descriptions-item>
          <el-descriptions-item label="性别">{{ genderText(detail.gender) }}</el-descriptions-item>
          <el-descriptions-item label="个性签名">{{ detail.signature || '这个人很懒，什么都没写' }}</el-descriptions-item>
          <el-descriptions-item label="会话 ID">{{ detail.sessionId || '暂无会话' }}</el-descriptions-item>
        </el-descriptions>

        <div class="detail-actions actions">
          <el-button type="primary" :icon="ChatLineRound" :disabled="!detail.sessionId" @click="startChat(detail.sessionId)">
            发消息
          </el-button>
          <el-button
            :type="detail.status === FriendStatusEnum.BLOCKED ? 'warning' : 'default'"
            plain
            @click="handleToggleBlock"
          >
            {{ detail.status === FriendStatusEnum.BLOCKED ? '取消拉黑' : '拉黑好友' }}
          </el-button>
          <el-button type="danger" plain @click="handleDelete">删除好友</el-button>
        </div>
      </div>

      <div v-else class="empty-stage" v-loading="friendStore.loadingDetail">
        <el-empty v-if="!friendStore.loadingDetail" description="请选择好友查看详细资料" :image-size="96" />
      </div>
    </div>

    <AddFriendDialog v-model="addFriendVisible" />
    <CreateGroupDialog v-model="createGroupVisible" @created="onGroupCreated" />
  </div>
</template>

<script setup lang="ts">
import MediaAvatar from '@/components/MediaAvatar.vue'
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, ChatLineRound, Plus, Refresh, Search } from '@element-plus/icons-vue'
import CreateGroupDialog from '@/components/chat/CreateGroupDialog.vue'
import AddFriendDialog from '@/components/contact/AddFriendDialog.vue'
import { useChatStore } from '@/stores/chat'
import { useFriendStore } from '@/stores/friend'
import { FriendStatusEnum } from '@/types/friend'
import { getAvatarInitial } from '@/utils/format'

const router = useRouter()
const friendStore = useFriendStore()
const chatStore = useChatStore()

const showDetail = ref(false)
const searchKey = ref('')
const selectedId = ref('')
const addFriendVisible = ref(false)
const createGroupVisible = ref(false)

const detail = computed(() => friendStore.selectedFriendDetail)

onMounted(async () => {
  const list = await friendStore.fetchFriends()
  if (list.length > 0 && !selectedId.value) {
    await selectFriend(list[0].userId)
  }
})

let filterTimer: number | null = null
function handleFilter() {
  if (filterTimer) window.clearTimeout(filterTimer)
  filterTimer = window.setTimeout(() => {
    filterTimer = null
    friendStore.fetchFriends(searchKey.value.trim())
  }, 250)
}

onUnmounted(() => {
  if (filterTimer) {
    window.clearTimeout(filterTimer)
    filterTimer = null
  }
})

function onGroupCreated() {
  router.push({ path: '/chat', state: { openConversation: true } })
}

async function openFriend(id: string) {
  showDetail.value = true
  try {
    await selectFriend(id)
  } catch {
    // 请求拦截器会提示错误，避免停留在上一位联系人的资料页。
    showDetail.value = false
  }
}

async function selectFriend(friendId: string) {
  selectedId.value = friendId
  await friendStore.fetchFriendDetail(friendId)
}

function statusText(status: number) {
  if (status === FriendStatusEnum.NORMAL) return '正常好友'
  if (status === FriendStatusEnum.BLOCKED) return '已拉黑'
  if (status === FriendStatusEnum.DELETED) return '已删除'
  return '非好友'
}

function genderText(g: number | null) {
  if (g === 0) return '女'
  if (g === 1) return '男'
  return '未知'
}

async function startChat(sessionId: string | null) {
  if (!sessionId) return
  await chatStore.initSessions()
  await chatStore.selectSession(sessionId)
  router.push({ path: '/chat', state: { openConversation: true } })
}

async function handleToggleBlock() {
  if (!detail.value) return
  const blocked = detail.value.status === FriendStatusEnum.BLOCKED
  await friendStore.toggleBlockFriend(detail.value.userId, blocked)
  ElMessage.success(blocked ? '已取消拉黑' : '已拉黑该好友')
}

async function handleDelete() {
  if (!detail.value) return
  const confirmed = await ElMessageBox.confirm(
    `确定要删除好友「${detail.value.nickname}」吗？`,
    '删除好友',
    { confirmButtonText: '确定删除', cancelButtonText: '取消', type: 'warning' }
  )
    .then(() => true)
    .catch(() => false)
  if (!confirmed) return

  await friendStore.removeFriend(detail.value.userId)
  showDetail.value = false
  selectedId.value = ''
  await chatStore.initSessions()
  ElMessage.success('已删除好友')
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.sub-actions {
  display: flex;
  justify-content: space-between;
  padding: 0 18px 14px;
  border-bottom: 1px solid $border-light;
  margin-bottom: 8px;
}
.detail-stage {
  display: flex;
  flex-direction: column;
  align-items: center;
  flex: 1;
  min-width: 0;
  padding: clamp(14px, 3vw, 42px);
  overflow-y: auto;
}
.detail-card, .empty-stage { margin: auto; flex: none; width: min(100%, 530px); }
.detail-card { padding: clamp(18px, 2.5vw, 32px); }
.detail-header {
  display: flex;
  align-items: center;
  gap: 18px;
  margin-bottom: 24px;
  h2 { margin: 0; font-size: 21px; }
  .uid { margin: 0 0 6px; font-size: 13px; color: $text-muted; }
}
.detail-actions { margin-top: 26px; }
.detail-actions .el-button:first-child { margin-right: auto; }
.empty-stage { min-height: 164px; }
@media (max-width: $mobile) {
  .detail-stage { padding-top: 10px; }
  .back-btn { align-self: flex-start; padding: 0; margin-bottom: 12px; }
  .detail-card { margin-top: 0; padding: 18px 14px; }
  .detail-actions .el-button {
    flex: 1;
    &:first-child { flex-basis: 100%; }
  }
}
</style>
