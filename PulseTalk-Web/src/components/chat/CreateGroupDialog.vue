<template>
  <el-dialog v-model="visible" title="发起群聊" width="440px" destroy-on-close>
    <div v-if="loadingList" v-loading="true" class="loading-friends" />
    <div v-else-if="normalFriends.length === 0" class="empty-wrap">
      <el-empty description="暂无可邀请的好友，请先添加好友" :image-size="60" />
    </div>
    <div v-else class="friend-select-list">
      <el-checkbox-group v-model="selectedIds">
        <div v-for="f in normalFriends" :key="f.userId" class="friend-check-row">
          <el-checkbox :value="f.userId">
            <div class="friend-inline">
              <MediaAvatar :size="36" :src="f.avatar || undefined">
                {{ getAvatarInitial(f.nickname) }}
              </MediaAvatar>
              <span>{{ f.nickname }}</span>
            </div>
          </el-checkbox>
        </div>
      </el-checkbox-group>
    </div>

    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button
        type="primary"
        :disabled="selectedIds.length === 0"
        :loading="creating"
        @click="submit"
      >
        创建群聊 ({{ selectedIds.length }})
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import MediaAvatar from '@/components/MediaAvatar.vue'
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { getFriendList } from '@/api'
import { useChatStore } from '@/stores/chat'
import { useFriendStore } from '@/stores/friend'
import { useUserStore } from '@/stores/user'
import { FriendStatusEnum, type FriendDTO } from '@/types/friend'
import { SessionType } from '@/types/session'
import { getAvatarInitial } from '@/utils/format'

const emit = defineEmits<{ created: [] }>()
const visible = defineModel<boolean>({ required: true })

const userStore = useUserStore()
const friendStore = useFriendStore()
const chatStore = useChatStore()
const selectedIds = ref<string[]>([])
const creating = ref(false)
const loadingList = ref(false)
const localFriends = ref<FriendDTO[]>([])

const normalFriends = computed(() =>
  localFriends.value.filter((f) => f.status === FriendStatusEnum.NORMAL)
)

watch(visible, async (open) => {
  if (open) {
    selectedIds.value = []
    const uid = userStore.userId
    if (!uid) return
    loadingList.value = true
    try {
      const page = await getFriendList(uid, 1, 100, '')
      localFriends.value = page.list || []
    } catch {
      localFriends.value = []
    } finally {
      loadingList.value = false
    }
  }
})

async function submit() {
  if (selectedIds.value.length === 0) return
  creating.value = true
  try {
    const res = await friendStore.createGroupSession(selectedIds.value)
    chatStore.upsertSession({
      sessionId: res.sessionId,
      sessionType: SessionType.GROUP,
      name: res.sessionName || '新建群聊',
      avatar: res.avatar,
      lastMessage: '群聊已创建',
      lastMessageTime: '刚刚',
      lastTimestamp: Date.now(),
      unreadCount: 0
    })
    await chatStore.selectSession(res.sessionId)
    emit('created')
    ElMessage.success('群聊创建成功')
    visible.value = false
  } catch {
    // 错误提示已在拦截器处理
  } finally {
    creating.value = false
  }
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.loading-friends { min-height: 96px; }
.friend-select-list { max-height: min(340px, 45dvh); overflow-y: auto; }
.friend-check-row {
  border-radius: $radius;
  padding: 4px 10px;
  &:hover { background: $bg-list-hover; }
  &:has(.is-checked) { background: $bg-list-active; }
  .el-checkbox { width: 100%; height: 48px; }
  :deep(.el-checkbox__label) { min-width: 0; }
}
.friend-inline {
  display: flex;
  align-items: center;
  gap: 12px;
  > span:last-child { @include truncate; }
}
</style>
