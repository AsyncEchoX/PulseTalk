<template>
  <el-dialog v-model="visible" title="发送红包" width="400px" destroy-on-close>
    <el-form label-position="top">
      <el-form-item v-if="sessionType === SessionType.GROUP" label="红包类型">
        <el-radio-group v-model="form.redPacketType">
          <el-radio :value="0">普通红包</el-radio>
          <el-radio :value="1">拼手气红包</el-radio>
        </el-radio-group>
      </el-form-item>

      <el-form-item label="总金额（元）">
        <el-input-number
          v-model="form.totalAmount"
          :min="0.01"
          :max="200"
          :precision="2"
          :step="1"
          style="width: 100%"
        />
      </el-form-item>

      <el-form-item v-if="sessionType === SessionType.GROUP" label="红包个数">
        <el-input-number
          v-model="form.totalCount"
          :min="1"
          :max="100"
          :precision="0"
          :step-strictly="true"
          style="width: 100%"
        />
      </el-form-item>

      <el-form-item label="祝福语">
        <el-input
          v-model="form.redPacketWrapperText"
          maxlength="30"
          show-word-limit
          placeholder="恭喜发财，大吉大利"
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="danger" :loading="submitting" @click="submit">塞钱进红包</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { SessionType } from '@/types/session'
import type { RedPacketBody } from '@/types/redPacket'

const visible = defineModel<boolean>({ required: true })

const props = defineProps<{
  sessionType: number
  onSubmit: (body: RedPacketBody) => Promise<void>
}>()

const submitting = ref(false)
const form = reactive<RedPacketBody>({
  redPacketType: 0,
  totalAmount: 10,
  totalCount: 1,
  redPacketWrapperText: '恭喜发财，大吉大利'
})

watch(visible, (open) => {
  if (open) {
    form.redPacketType = 0
    form.totalAmount = 10
    form.totalCount = 1
    form.redPacketWrapperText = '恭喜发财，大吉大利'
  }
})

async function submit() {
  if (submitting.value) return
  const count = props.sessionType === SessionType.SINGLE ? 1 : Math.floor(Number(form.totalCount))
  const amount = Number(form.totalAmount)
  if (!Number.isFinite(amount) || amount <= 0) {
    ElMessage.warning('请输入有效的红包总金额')
    return
  }
  if (!Number.isInteger(count) || count < 1) {
    ElMessage.warning('请输入有效的红包个数')
    return
  }
  if (amount + 1e-9 < count * 0.01) {
    ElMessage.warning('红包总金额不能少于红包数量（每个红包至少 0.01 元）')
    return
  }
  submitting.value = true
  try {
    await props.onSubmit({
      redPacketType: props.sessionType === SessionType.SINGLE ? 0 : form.redPacketType,
      totalAmount: amount,
      totalCount: count,
      redPacketWrapperText: form.redPacketWrapperText.trim() || '恭喜发财，大吉大利'
    })
    ElMessage.success('红包已发出')
    visible.value = false
  } catch {
    // 错误提示已在拦截器处理
  } finally {
    submitting.value = false
  }
}
</script>
