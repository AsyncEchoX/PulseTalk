<template>
  <div class="run-row">
    <ChatAvatar name="脉语 AI 助手" :size="36" is-ai />
    <div class="run-card">
      <AssistantAnswer v-if="run.text" :text="run.text" :streaming="active" />
      <div class="run-status" role="status">
        <el-icon v-if="active" class="is-loading"><Loading /></el-icon>
        <span>{{ status }}</span>
        <el-button v-if="run.code !== 'IMAGE_UNAVAILABLE'" link type="primary" :loading="busy" @click="act">
          {{ active ? '停止生成' : '重新尝试' }}
        </el-button>
      </div>
    </div>
  </div>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import { Loading } from '@element-plus/icons-vue'
import { ElMessageBox } from 'element-plus'
import ChatAvatar from './ChatAvatar.vue'
import AssistantAnswer from './AssistantAnswer.vue'
import { useChatStore } from '@/stores/chat'
import type { AiRun } from '@/api/conversation'

const props = defineProps<{ run: AiRun }>()
const chat = useChatStore()
const busy = ref(false)
const active = computed(() => ['QUEUED', 'RUNNING'].includes(props.run.state))
const status = computed(() => {
  if (props.run.state === 'QUEUED') return '正在准备回答…'
  if (props.run.state === 'RUNNING') return props.run.text ? '正在生成…' : '正在思考…'
  if (props.run.state === 'CANCELLED') return '已停止生成'
  if (props.run.code === 'IMAGE_UNAVAILABLE') return '原图片已不可用，请重新上传'
  if (props.run.code === 'ANSWER_TOO_LONG') return '回答过长，请尝试缩小问题范围'
  return '这次回答未完成'
})
async function act() {
  if (busy.value) return
  const action = active.value ? 'cancel' : 'retry'
  busy.value = true
  try {
    if (action === 'retry') {
      await ElMessageBox.confirm('即将重新请求模型。如之前涉及发邮件等操作，请先确认是否已执行。', '重新尝试', {
        confirmButtonText: '继续', cancelButtonText: '取消'
      })
    }
    await chat.aiAction(props.run.runId, action)
  } catch { /* dismissed or reported by the request interceptor */ }
  finally { busy.value = false }
}
</script>
<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;
.run-row { display: flex; align-items: flex-start; gap: 10px; margin: 12px 0; }
.run-card {
  min-width: 0; max-width: min(720px, calc(100% - 52px)); padding: 11px 15px;
  background: $bg-white; border: 1px solid $border-light;
  border-radius: 4px 14px 14px; font-size: 15px;
}
.run-status { display: flex; align-items: center; gap: 7px; font-size: 13px; color: $text-secondary; }
.run-status:not(:first-child) { margin-top: 9px; padding-top: 7px; border-top: 1px solid $border-light; }
.run-status .el-button { margin-left: 6px; }
</style>
