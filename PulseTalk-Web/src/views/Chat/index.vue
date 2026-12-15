<template>
  <div class="chat-page split-page" :class="{ 'show-detail': showDetail }">
    <SessionList
      @search="panel?.open(undefined, false, $event)"
      @favorites="panel?.open(undefined, true)"
      @select="showDetail = true"
      @add-friend="addFriendVisible = true"
      @create-group="createGroupVisible = true"
    />
    <ChatWindow ref="windowRef" @back="showDetail = false" @search="panel?.open($event)" @results="panel?.resume()" />
    <ChatSearchPanel ref="panel" @locate="locate" />

    <AddFriendDialog v-model="addFriendVisible" />
    <CreateGroupDialog v-model="createGroupVisible" @created="showDetail = true" />
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import ChatSearchPanel from '@/components/chat/ChatSearchPanel.vue'
import ChatWindow from '@/components/chat/ChatWindow.vue'
import CreateGroupDialog from '@/components/chat/CreateGroupDialog.vue'
import SessionList from '@/components/chat/SessionList.vue'
import AddFriendDialog from '@/components/contact/AddFriendDialog.vue'

const panel = ref<InstanceType<typeof ChatSearchPanel>>()
const windowRef = ref<InstanceType<typeof ChatWindow>>()
function locate(id: string, sessionId: string) {
  showDetail.value = true
  void windowRef.value?.locate(id, sessionId, true)
}
const showDetail = ref(Boolean(window.history.state?.openConversation))
const addFriendVisible = ref(false)
const createGroupVisible = ref(false)
</script>
