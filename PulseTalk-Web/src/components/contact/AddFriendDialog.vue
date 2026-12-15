<template>
  <el-dialog v-model="visible" title="添加好友" width="430px" destroy-on-close>
    <div class="search-row">
      <el-input
        v-model="keyword"
        placeholder="对方邮箱或手机号"
        :prefix-icon="Search"
        clearable
        @keyup.enter="handleSearch"
      />
      <el-button type="primary" :loading="searching" @click="handleSearch">搜索</el-button>
    </div>

    <div v-if="foundUser" class="result-card">
      <div class="user-info">
        <MediaAvatar :size="46" :src="foundUser.avatar || undefined">
          {{ getAvatarInitial(foundUser.nickname) }}
        </MediaAvatar>
        <div class="meta">
          <div class="name">{{ foundUser.nickname || '未命名用户' }}</div>
          <div class="sub">{{ foundUser.email || foundUser.phone || foundUser.userId }}</div>
          <div v-if="foundUser.signature" class="sig">{{ foundUser.signature }}</div>
        </div>
      </div>

      <template v-if="foundUser.userId === userStore.userId">
        <el-tag type="info">这是你自己</el-tag>
      </template>
      <template v-else-if="foundUser.status === FriendStatusEnum.NORMAL">
        <el-tag type="success">你们已经是好友</el-tag>
      </template>
      <template v-else-if="foundUser.status === FriendStatusEnum.BLOCKED">
        <el-tag type="danger">已拉黑该好友</el-tag>
      </template>
      <template v-else>
        <el-input
          v-model="applyMsg"
          placeholder="打招呼附言（如：你好，我是...）"
          class="apply-input"
        />
        <el-button
          type="primary"
          :loading="sending"
          style="width: 100%"
          @click="handleApply"
        >
          发送好友申请
        </el-button>
      </template>
    </div>

    <el-empty v-else-if="searched" description="未找到匹配的用户" :image-size="60" />
  </el-dialog>
</template>

<script setup lang="ts">
import { Search } from '@element-plus/icons-vue'
import MediaAvatar from '@/components/MediaAvatar.vue'
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useFriendStore } from '@/stores/friend'
import { useUserStore } from '@/stores/user'
import { FriendStatusEnum, type FriendDetailVO } from '@/types/friend'
import { getAvatarInitial } from '@/utils/format'

const emit = defineEmits<{ sent: [] }>()
const visible = defineModel<boolean>({ required: true })

const userStore = useUserStore()
const friendStore = useFriendStore()

const keyword = ref('')
const applyMsg = ref('你好，请求添加你为好友')
const searching = ref(false)
const sending = ref(false)
const searched = ref(false)
const foundUser = ref<FriendDetailVO | null>(null)

watch(visible, (open) => {
  if (open) {
    keyword.value = ''
    applyMsg.value = '你好，请求添加你为好友'
    searched.value = false
    foundUser.value = null
  }
})

async function handleSearch() {
  if (!keyword.value.trim()) {
    ElMessage.warning('请输入对方邮箱或手机号')
    return
  }
  searching.value = true
  searched.value = false
  foundUser.value = null
  try {
    foundUser.value = await friendStore.searchUserByKeyword(keyword.value)
  } catch {
    foundUser.value = null
  } finally {
    searching.value = false
    searched.value = true
  }
}

async function handleApply() {
  if (!foundUser.value) return
  sending.value = true
  try {
    await friendStore.applyFriend(foundUser.value.userId, applyMsg.value)
    ElMessage.success('好友申请已发送')
    emit('sent')
    visible.value = false
  } catch {
    // 错误提示已在拦截器处理
  } finally {
    sending.value = false
  }
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.search-row {
  display: flex;
  gap: 8px;
}

.result-card {
  margin-top: 16px;
  padding: 14px;
  border: 1px solid $border-light;
  border-radius: 10px;
  background: $bg-list-hover;
  overflow-wrap: anywhere;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.user-info {
  display: flex;
  align-items: center;
  gap: 12px;

  .meta { min-width: 0; }
  .name {
    font-size: 15px;
    font-weight: 600;
  }

  .sub,
  .sig {
    font-size: 13px;
    color: $text-secondary;
    margin-top: 2px;
  }
}
</style>
