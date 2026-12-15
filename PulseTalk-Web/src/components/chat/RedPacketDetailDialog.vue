<template>
  <el-dialog v-model="visible" title="红包详情" width="430px" destroy-on-close>
    <div v-loading="loading" class="rp-detail">
      <template v-if="detail">
        <div class="rp-hero">
          <div class="rp-sender">{{ detail.senderNickname || '好友' }} 发出的红包</div>
          <div class="rp-wish">{{ detail.redPacketWrapperText }}</div>
          <div v-if="receiveMessage" class="rp-result">
            {{ receiveMessage }}
            <span v-if="receivedAmount !== null">（{{ receivedAmount }} 元）</span>
          </div>
          <div class="rp-stats">
            已领取 {{ detail.receivedCount }}/{{ detail.totalCount }} 个 · 共 {{ detail.receivedAmount }}/{{ detail.totalAmount }} 元
          </div>
        </div>

        <div class="rp-records">
          <div class="records-title">领取记录</div>
          <div v-if="!detail.receiveRecords || detail.receiveRecords.length === 0" class="empty-rec">
            暂无领取记录
          </div>
          <div v-for="rec in detail.receiveRecords" :key="rec.receiverId" class="rec-row">
            <div class="rec-left">
              <MediaAvatar :size="30" :src="rec.receiverAvatar || undefined">
                {{ getAvatarInitial(rec.receiverNickname) }}
              </MediaAvatar>
              <span>{{ rec.receiverNickname || rec.receiverId }}</span>
            </div>
            <span class="rec-amount">{{ rec.amount }} 元</span>
          </div>
        </div>
      </template>
      <el-empty v-else-if="!loading" description="暂无红包详情" :image-size="60" />
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import MediaAvatar from '@/components/MediaAvatar.vue'
import { ref, watch } from 'vue'
import { getRedPacketDetail, receiveRedPacket } from '@/api'
import { useUserStore } from '@/stores/user'
import type { RedPacketDetailVO } from '@/types/redPacket'
import { getAvatarInitial } from '@/utils/format'

const visible = defineModel<boolean>({ required: true })

const props = defineProps<{
  redPacketId: string
}>()

const userStore = useUserStore()
const loading = ref(false)
const detail = ref<RedPacketDetailVO | null>(null)
const receiveMessage = ref('')
const receivedAmount = ref<number | null>(null)
let reqSeq = 0

watch(
  () => [visible.value, props.redPacketId] as const,
  async ([open, rpId]) => {
    if (!open || !rpId) return
    const seq = ++reqSeq
    loading.value = true
    detail.value = null
    receiveMessage.value = ''
    receivedAmount.value = null
    try {
      const uid = userStore.userId
      let freshClaim = false
      if (uid) {
        try {
          const recv = await receiveRedPacket({ userId: uid, redPacketId: rpId }, true)
          if (seq !== reqSeq || !visible.value) return
          receiveMessage.value = recv.message
          receivedAmount.value = recv.amount
          freshClaim = recv.amount !== null && recv.amount !== undefined
        } catch {
          // 自己发的或不可领取时仅展示详情
        }
      }
      let fetched = await getRedPacketDetail(rpId)
      if (seq !== reqSeq || !visible.value) return
      // 领红包后 Kafka 异步落库可能有短暂延迟，若记录尚未包含当前用户则短暂重试两次
      if (
        freshClaim &&
        uid &&
        !fetched.receiveRecords?.some((r) => String(r.receiverId) === uid)
      ) {
        for (const delayMs of [350, 750]) {
          await new Promise((resolve) => window.setTimeout(resolve, delayMs))
          if (seq !== reqSeq || !visible.value) return
          fetched = await getRedPacketDetail(rpId)
          if (fetched.receiveRecords?.some((r) => String(r.receiverId) === uid)) {
            break
          }
        }
      }
      if (seq !== reqSeq || !visible.value) return
      detail.value = fetched
    } catch {
      // 拦截器已提示错误
    } finally {
      if (seq === reqSeq) {
        loading.value = false
      }
    }
  }
)
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.rp-detail { min-height: 140px; }
.rp-hero {
  overflow-wrap: anywhere;
  background: $bubble-redpacket;
  color: #fff;
  padding: 18px;
  border-radius: 10px;
  text-align: center;

  .rp-sender {
    font-size: 14px;
    opacity: 0.92;
  }

  .rp-wish {
    margin-top: 6px;
    font-size: 17px;
    font-weight: 700;
  }

  .rp-result {
    margin-top: 10px;
    display: inline-block;
    padding: 4px 12px;
    border-radius: 12px;
    background: rgba(255, 255, 255, 0.2);
    font-size: 13px;
    font-weight: 600;
  }

  .rp-stats {
    margin-top: 10px;
    font-size: 12px;
    opacity: 0.9;
  }
}

.rp-records {
  margin-top: 14px;

  .records-title {
    font-size: 13px;
    font-weight: 600;
    color: $text-secondary;
    margin-bottom: 8px;
  }

  .empty-rec {
    text-align: center;
    padding: 16px 0;
    color: $text-muted;
    font-size: 13px;
  }

  .rec-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 8px 4px;
    border-bottom: 1px solid $border-light;

    .rec-left {
      display: flex;
      align-items: center;
      gap: 8px;
      font-size: 14px;
      min-width: 0;
      span:last-child { @include truncate; }
    }

    .rec-amount {
      font-weight: 600;
      color: $bubble-redpacket;
      flex: none;
    }
  }
}
</style>
