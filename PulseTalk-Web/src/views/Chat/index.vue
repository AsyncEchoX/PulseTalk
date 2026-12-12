<template>
  <div class="chat-page split-page" :class="{ 'show-detail': showDetail }">
    <SessionList
      @select="showDetail = true"
      @add-friend="addFriendVisible = true"
      @create-group="createGroupVisible = true"
    />
    <ChatWindow @back="showDetail = false" />

    <AddFriendDialog v-model="addFriendVisible" />
    <CreateGroupDialog v-model="createGroupVisible" @created="showDetail = true" />
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import ChatWindow from '@/components/chat/ChatWindow.vue'
import CreateGroupDialog from '@/components/chat/CreateGroupDialog.vue'
import SessionList from '@/components/chat/SessionList.vue'
import AddFriendDialog from '@/components/contact/AddFriendDialog.vue'

const showDetail = ref(Boolean(window.history.state?.openConversation))
const addFriendVisible = ref(false)
const createGroupVisible = ref(false)
</script>
