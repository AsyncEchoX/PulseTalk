<template>
  <div class="chat-page">
    <SessionList
      @add-friend="addFriendVisible = true"
      @create-group="createGroupVisible = true"
    />
    <ChatWindow />

    <AddFriendDialog v-model="addFriendVisible" />
    <CreateGroupDialog v-model="createGroupVisible" />
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import ChatWindow from '@/components/chat/ChatWindow.vue'
import CreateGroupDialog from '@/components/chat/CreateGroupDialog.vue'
import SessionList from '@/components/chat/SessionList.vue'
import AddFriendDialog from '@/components/contact/AddFriendDialog.vue'

const addFriendVisible = ref(false)
const createGroupVisible = ref(false)
</script>

<style scoped lang="scss">
.chat-page {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: flex;
  overflow: hidden;
}
</style>
