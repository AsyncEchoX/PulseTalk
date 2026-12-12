<template>
  <el-dialog v-model="visible" title="发起群聊" width="440px" destroy-on-close>
    <div v-if="normalFriends.length === 0" class="empty-wrap">
      <el-empty description="暂无可邀请的好友，请先添加好友" :image-size="60" />
    </div>
    <div v-else class="friend-select-list">
      <el-checkbox-group v-model="selectedIds">
        <div v-for="f in normalFriends" :key="f.userId" class="friend-check-row">
          <el-checkbox :value="f.userId">
            <div class="friend-inline">
              <MediaAvatar :size="28" :src="f.avatar || undefined">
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
import { useChatStore } from '@/stores/chat'
import { useFriendStore } from '@/stores/friend'
import { FriendStatusEnum } from '@/types/friend'
import { SessionType } from '@/types/session'
import { getAvatarInitial } from '@/utils/format'

const visible = defineModel<boolean>({ required: true })

const friendStore = useFriendStore()
const chatStore = useChatStore()
const selectedIds = ref<string[]>([])
const creating = ref(false)

const normalFriends = computed(() =>
  friendStore.friends.filter((f) => f.status === FriendStatusEnum.NORMAL)
)

watch(visible, (open) => {
  if (open) {
    selectedIds.value = []
    friendStore.fetchFriends()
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
    ElMessage.success('群聊创建成功')
    visible.value = false
  } finally {
    creating.value = false
  }
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.friend-select-list {
  max-height: 300px;
  overflow-y: auto;
}

.friend-check-row {
  padding: 6px 4px;
  border-bottom: 1px solid $border-light;
}

.friend-inline {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
</style>
