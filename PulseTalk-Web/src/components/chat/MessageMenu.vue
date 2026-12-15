<template>
  <Teleport to="body">
    <div class="menu-layer" @click.self="emit('close')" @contextmenu.prevent @keydown.esc.stop="emit('close')">
      <div ref="menu" role="menu" aria-label="消息操作" class="action-menu" :style="{ left: x + 'px', top: y + 'px' }"
        @keydown.down.prevent="move(1)" @keydown.up.prevent="move(-1)" @keydown.tab.prevent="move($event.shiftKey ? -1 : 1)">
        <button v-if="ordinary" role="menuitem" @click="select('reply')"><el-icon><ChatLineSquare /></el-icon>引用回复</button>
        <button v-if="!ordinary && msg.type === 1 && own" role="menuitem" @click="select('ask')"><el-icon><MagicStick /></el-icon>针对这张图提问</button>
        <button v-if="msg.type !== 1 || msg.body.caption" role="menuitem" @click="select('copy')"><el-icon><CopyDocument /></el-icon>{{ msg.type === 1 ? '复制附言' : '复制' }}</button>
        <button role="menuitem" @click="select('forward')"><el-icon><Promotion /></el-icon>转发</button>
        <button role="menuitem" @click="favorite" :disabled="busy">
          <el-icon><StarFilled v-if="saved" /><Star v-else /></el-icon>{{ saved ? '取消收藏' : '收藏' }}
        </button>
        <button v-if="canRecall" class="recall" role="menuitem" @click="select('recall')"><el-icon><RefreshLeft /></el-icon>撤回</button>
        <button class="cancel" role="menuitem" @click="emit('close')">取消</button>
      </div>
    </div>
  </Teleport>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { ChatLineSquare, CopyDocument, MagicStick, Promotion, RefreshLeft, Star, StarFilled } from '@element-plus/icons-vue'
import type { ChatMessage } from '@/types/message'
import { isFavorite, setFavorite } from '@/api/conversation'
import { useUserStore } from '@/stores/user'

export type BubbleAction = 'reply' | 'ask' | 'copy' | 'forward' | 'recall'
const props = defineProps<{ msg: ChatMessage; anchorX: number; anchorY: number }>()
const emit = defineEmits<{ close: []; action: [command: BubbleAction, message: ChatMessage] }>()
const user = useUserStore()
const own = computed(() => props.msg.senderId === user.userId)
const ordinary = computed(() => props.msg.sessionType !== 2)
const canRecall = computed(() => own.value && ordinary.value && Date.now() - props.msg.timestamp < 120000)
const menu = ref<HTMLElement>()
const saved = ref(false)
const busy = ref(true)
const x = ref(0)
const y = ref(0)
const previous = document.activeElement
function position() {
  const width = menu.value?.offsetWidth || 180
  const preferred = own.value ? props.anchorX - width - 6 : props.anchorX + 6
  x.value = Math.max(8, Math.min(preferred, window.innerWidth - width - 10))
  y.value = Math.max(8, Math.min(props.anchorY, window.innerHeight - (menu.value?.offsetHeight || 250) - 10))
}
function move(step: number) {
  const buttons = Array.from(menu.value?.querySelectorAll<HTMLButtonElement>('button:enabled') || []).filter((b) => b.offsetHeight)
  const idx = buttons.findIndex((b) => b === document.activeElement)
  buttons[(idx + step + buttons.length) % buttons.length]?.focus()
}
onMounted(async () => {
  position()
  move(1)
  window.addEventListener('resize', position)
  try { saved.value = await isFavorite(props.msg.messageId!) }
  catch { saved.value = false }
  finally { busy.value = false; void nextTick(position) }
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', position)
  if (previous instanceof HTMLElement) previous.focus({ preventScroll: true })
})
function select(command: BubbleAction) { emit('action', command, props.msg) }
async function favorite() {
  if (busy.value) return
  busy.value = true
  try {
    await setFavorite(props.msg.messageId!, !saved.value)
    ElMessage.success(saved.value ? '已取消收藏' : '已添加到我的收藏')
    emit('close')
  } catch { /* request interceptor */ }
  finally { busy.value = false }
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;
.menu-layer { position: fixed; inset: 0; z-index: 2400; }
.action-menu {
  position: fixed; display: grid; padding: 6px; min-width: 168px;
  background: white; border: 1px solid $border-light; border-radius: 13px;
  box-shadow: 0 9px 32px rgba(19,55,55,.14); overflow-y: auto; max-height: calc(100dvh - 20px);
  button {
    display: flex; align-items: center; gap: 12px; padding: 10px 13px;
    background: none; border: none; color: $text-primary; font-size: 14px;
    cursor: pointer; border-radius: 8px; text-align: left;
    .el-icon { font-size: 17px; color: $text-secondary; }
    &:hover, &:focus-visible { background: $bg-list-hover; }
    &:active { background: $bg-list-active; }
    &:disabled { opacity: .5; }
    &.recall, &.recall .el-icon { color: $brand-danger; }
    &.cancel { display: none; }
  }
}
@media (max-width: $mobile) {
  .menu-layer { background: rgba(20,40,42,.32); }
  .action-menu {
    inset: auto 10px max(10px, env(safe-area-inset-bottom)) !important;
    padding: 8px; border-radius: 18px;
    button { padding: 14px 18px; font-size: 15px; }
    button.cancel { display: flex; justify-content: center; border-top: 1px solid $border-light; }
  }
}
</style>
