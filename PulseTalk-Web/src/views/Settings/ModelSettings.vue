<template>
  <section class="surface model-settings" aria-labelledby="model-settings-title" :aria-busy="busy === 'load'">
    <div class="model-heading">
      <h2 id="model-settings-title"><el-icon><Cpu /></el-icon>AI 模型设置</h2>
      <el-button v-if="settings" type="primary" plain :icon="EditPen" :disabled="!!busy" @click="edit">
        {{ settings.configured ? '修改模型' : '设置模型' }}
      </el-button>
      <el-button v-else type="primary" link :icon="Refresh" :loading="busy === 'load'" @click="run('load')">
        {{ busy === 'load' ? '读取中' : '重试' }}
      </el-button>
    </div>

    <p v-if="unreadable" class="error" role="alert">无法解密个人模型设置，请联系管理员检查加密配置或重新设置。</p>
    <div v-if="settings || unreadable" class="model-row">
      <div v-if="settings">
        <div class="model-name">
          <el-tag v-if="settings.configured" type="primary">个人模型</el-tag>
          <el-tag v-else-if="settings.defaultConfigured" type="info">系统默认</el-tag>
          <el-tag v-else type="warning">默认模型未启用</el-tag>
          <strong>{{ settings.configured ? settings.model : settings.defaultModel }}</strong>
        </div>
        <p v-if="settings.configured && settings.provider">
          {{ providers[settings.provider].label }}　API Key {{ settings.keyHint }}
        </p>
        <p v-else>可使用自己的 API Key 为当前账号设置 AI 对话模型。</p>
      </div>
      <el-button v-else type="primary" link :disabled="!!busy" @click="edit">重新设置</el-button>
      <el-button v-if="settings?.configured || unreadable" type="primary" link :loading="busy === 'restore'" @click="restore">
        恢复默认
      </el-button>
    </div>
    <p v-if="!open && error" class="error" role="alert">{{ error }}</p>

    <el-dialog v-model="open" title="AI 模型设置" width="500px" append-to-body destroy-on-close
      :show-close="!busy" :close-on-click-modal="false" :close-on-press-escape="!busy" @close="clearDraft">
      <el-form label-position="top" :disabled="!!busy" autocomplete="off" @submit.prevent="run('save')">
        <el-form-item label="服务商">
          <el-select v-model="provider" @change="changeProvider">
            <el-option v-for="(item, id) in providers" :key="id" :value="id" :label="item.label" />
          </el-select>
        </el-form-item>
        <el-form-item label="模型 ID">
          <el-input v-model="model" placeholder="输入完整模型 ID，或选择下方示例" autocomplete="off"
            autocapitalize="off" spellcheck="false" />
          <div class="suggestions" role="group" aria-label="模型示例">
            <button v-for="id in providers[provider].models" :key="id" type="button"
              :disabled="!!busy" :aria-pressed="model === id" @click="model = id">{{ id }}</button>
          </div>
        </el-form-item>
        <el-form-item label="API Key">
          <el-input :key="provider" v-model="apiKey" type="password" show-password autocomplete="new-password"
            autocapitalize="off" spellcheck="false" :prefix-icon="Key"
            :placeholder="reuseKey ? '输入新密钥可替换' : '输入所选服务商的 API Key'" />
          <p v-if="reuseKey" class="key-note">留空继续使用 {{ settings?.keyHint }}</p>
        </el-form-item>
        <div class="notice">
          <el-icon><InfoFilled /></el-icon>
          <div>
            <p>AI 对话内容和相关历史将发送给所选服务商。图片问答需模型支持识图。使用个人模型时不调用知识库和工具。</p>
            <p>测试连接会调用一次模型，可能产生费用。测试不会保存设置。</p>
          </div>
        </div>
        <p v-if="error" class="error" role="alert">{{ error }}</p>
        <p v-else-if="tested" class="success" role="status"><el-icon><CircleCheck /></el-icon>连接测试成功</p>
        <div class="model-actions">
          <el-button :loading="busy === 'test'" @click="run('test')">测试连接</el-button>
          <el-button @click="open = false">取消</el-button>
          <el-button type="primary" native-type="submit" :loading="busy === 'save'">保存设置</el-button>
        </div>
      </el-form>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { CircleCheck, Cpu, EditPen, InfoFilled, Key, Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox, ElOption, ElSelect } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { request } from '@/utils/request'

const providers = {
  dashscope: { label: '阿里云百炼·北京', models: ['qwen4-max', 'qwen-plus', 'qwen-vl-plus'] },
  openai: { label: 'OpenAI', models: ['gpt-4o-mini', 'gpt-4.1-mini', 'gpt-4.1'] },
  deepseek: { label: 'DeepSeek', models: ['deepseek-chat', 'deepseek-reasoner'] }
}
type Provider = keyof typeof providers
interface Settings {
  configured: boolean
  provider: Provider | null
  model: string | null
  keyHint: string | null
  defaultModel: string
  defaultConfigured: boolean
}

const endpoint = '/api/ai/model-settings'
const methods = { load: 'GET', restore: 'DELETE', test: 'POST', save: 'PUT' }
type Action = keyof typeof methods
// 只识别服务端预定义的错误，避免展示含凭据的原始响应。
const knownErrors = new Set([
  '请填写 API Key', '更换服务商时需要填写新的 API Key', '配置已变更，请刷新后重试',
  '保存失败，请检查服务端加密配置', '测试过于频繁，请稍后重试',
  '模型服务拒绝访问，请检查 API Key、模型权限和服务区域', '模型不可用，请检查模型 ID 和接口兼容性',
  '请求受限，请检查配额或稍后再试', '模型服务暂不可用，请稍后重试',
  '模型返回格式不兼容，请检查模型 ID', '无法连接模型服务，请检查服务器网络和服务区域'
])

const user = useUserStore()
const settings = ref<Settings>()
const unreadable = ref(false)
const busy = ref<Action | ''>('')
const open = ref(false)
const error = ref('')
const tested = ref(false)
const provider = ref<Provider>('dashscope')
const model = ref('')
const apiKey = ref('')
const reuseKey = computed(() => settings.value?.configured && settings.value.provider === provider.value)

let session: AbortController
watch(() => user.userId, (id, _, onCleanup) => {
  session = new AbortController()
  onCleanup(() => {
    session.abort()
    open.value = false
    clearDraft()
    settings.value = undefined
    unreadable.value = false
    busy.value = ''
  })
  if (id) void run('load')
}, { immediate: true, flush: 'sync' })

watch([provider, model, apiKey], () => {
  error.value = ''
  tested.value = false
})

function clearDraft() {
  apiKey.value = ''
  error.value = ''
  tested.value = false
}

function edit() {
  provider.value = settings.value?.provider || 'dashscope'
  changeProvider()
  open.value = true
}

function changeProvider() {
  clearDraft()
  model.value = (reuseKey.value && settings.value?.model) || providers[provider.value].models[0]
}

function validate(id: string, key: string) {
  if (id.startsWith('sk-') || (key && id === key)) return '请填写模型 ID，API Key 请填入下方密钥栏'
  if (!/^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$/.test(id)) {
    return '模型 ID 应为 1 至 128 个字符，以英文字母或数字开头，可包含 . _ : / -'
  }
  if (!key && !reuseKey.value) return '请输入所选服务商的 API Key'
  if (key && !/^[!-~]{8,512}$/.test(key)) return 'API Key 应为 8 至 512 个可见 ASCII 字符，不能包含空格'
  return ''
}

async function run(action: Action) {
  const { signal } = session
  if (busy.value || signal.aborted || !user.userId) return
  const data = action === 'test' || action === 'save'
    ? { provider: provider.value, model: model.value.trim(), apiKey: apiKey.value.trim() }
    : undefined
  tested.value = false
  error.value = data ? validate(data.model, data.apiKey) : ''
  if (error.value) return

  busy.value = action
  try {
    const result = await request<Settings | string>({
      url: action === 'test' ? endpoint + '/test' : endpoint,
      method: methods[action], data, signal, silentError: true
    })
    if (signal.aborted) return
    if (action === 'test') {
      if (typeof result !== 'string' || !result) throw new Error()
      tested.value = true
      return
    }
    if (!result || typeof result === 'string' || typeof result.configured !== 'boolean') throw new Error()
    settings.value = result
    unreadable.value = false
    if (action === 'save' || action === 'restore') {
      open.value = false
      ElMessage.success(action === 'save' ? '个人模型设置已保存' : '已恢复系统默认模型')
    }
  } catch (cause) {
    if (signal.aborted) return
    const message = cause instanceof Error ? cause.message : ''
    if (action === 'load' && message.startsWith('无法解密个人模型设置')) {
      unreadable.value = true
      return
    }
    error.value = knownErrors.has(message) ? message : {
      load: '无法读取模型设置，请稍后重试。',
      restore: '恢复默认失败，请稍后重试。',
      test: '连接测试失败，请检查模型 ID、API Key 和服务商账号额度。',
      save: '模型设置保存失败，请检查配置后重试。'
    }[action]
  } finally {
    if (!signal.aborted) busy.value = ''
  }
}

async function restore() {
  if (busy.value || (!settings.value?.configured && !unreadable.value)) return
  const { signal } = session
  const fallback = settings.value?.defaultConfigured ? '之后将使用 ' + settings.value.defaultModel + '。'
    : '如果系统默认模型未启用，恢复后将无法使用 AI 对话。'
  const confirmed = await ElMessageBox.confirm('将删除当前账号保存的模型设置和 API Key。' + fallback, '恢复默认模型', {
    type: 'warning', confirmButtonText: '确认恢复', cancelButtonText: '取消'
  }).then(() => true).catch(() => false)
  if (confirmed && !signal.aborted) await run('restore')
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;
.model-settings { padding: clamp(18px, 2.8vw, 26px); }
.setting-card + .model-settings { margin-bottom: 20px; }
.model-heading, .model-row {
  display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px;
}
.model-settings .model-heading {
  margin-bottom: 18px;
  h2 {
    display: flex; align-items: center; gap: 9px;
    font-size: calc(var(--pt-font-size, 14px) + 3px); font-weight: 600; margin: 0;
    .el-icon { color: var(--el-color-primary); font-size: 20px; }
  }
}
.model-name {
  display: flex; align-items: center; gap: 10px;
  strong { min-width: 0; overflow-wrap: anywhere; font-weight: 600; font-size: var(--pt-message-size, 15px); }
}
p { margin: 0; line-height: 1.6; }
.model-row p, .key-note { color: $text-secondary; margin-top: 5px; }
.key-note, .notice, .suggestions { font-size: calc(var(--pt-font-size, 14px) - 1px); }
.suggestions {
  display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px;
  button {
    border: 0; border-radius: 6px; padding: 4px 9px; line-height: 1.5;
    background: $bg-list-hover; color: $text-secondary;
    &[aria-pressed=true], &:hover { background: $bg-list-active; color: var(--el-color-primary); }
  }
}
.notice {
  display: flex; align-items: flex-start; gap: 9px; padding: 12px;
  color: $text-secondary; background: $bg-list-hover; border-radius: $radius;
  .el-icon { color: var(--el-color-primary); margin-top: 3px; font-size: 16px; }
  p + p { margin-top: 5px; }
}
.error { color: var(--el-color-danger); margin-top: 10px; }
.success { display: flex; align-items: center; gap: 6px; margin-top: 10px; color: var(--el-color-primary); }
.model-actions {
  display: flex; gap: 10px; margin-top: 22px;
  .el-button + .el-button { margin-left: 0; }
  .el-button:first-child { margin-right: auto; }
}
@media (max-width: 420px) {
  .model-heading .el-button, .model-actions .el-button { padding-inline: 10px; }
  .model-actions { flex-wrap: wrap; gap: 8px; justify-content: flex-end; }
}
</style>
