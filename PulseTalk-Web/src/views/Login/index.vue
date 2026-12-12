<template>
  <main class="login-page">
    <section class="brand-panel">
      <div class="brand-logo">
        <img src="/pulse.svg" width="42" height="42" alt="" />
        脉语 <span>PulseTalk</span>
      </div>
      <div class="intro">
        <h1>让沟通，自然发生<span>。</span></h1>
        <p>即时消息、多人群聊与 AI 助手，连接每一次对话。</p>
      </div>
    </section>

    <section class="form-panel">
      <div class="form-content">
        <header>
          <h2>{{ activeTab === 'login' ? '欢迎回来' : '创建账号' }}</h2>
          <el-popover trigger="click" placement="bottom-end" :width="240">
            <template #reference>
              <button type="button" class="mode-notice">
                本地演示 <el-icon><InfoFilled /></el-icon>
              </button>
            </template>
            当前使用本地演示环境。演示账号已预置，登录和注册均无需短信或邮箱验证码。
          </el-popover>
        </header>
        <div class="tab-switch">
          <button
            v-for="tab in tabs"
            :key="tab.key"
            type="button"
            class="tab-btn"
            :aria-pressed="activeTab === tab.key"
            @click="activeTab = tab.key"
          >{{ tab.label }}</button>
        </div>

        <el-form
          v-if="activeTab === 'login'"
          ref="loginFormRef"
          :model="loginForm"
          :rules="loginRules"
          label-position="top"
          hide-required-asterisk
          @submit.prevent="handleLogin"
        >
          <el-form-item label="邮箱账号" prop="email">
            <el-input
              v-model="loginForm.email"
              :prefix-icon="Message"
              autocomplete="username"
              placeholder="请输入邮箱账号"
              size="large"
              clearable
            />
          </el-form-item>

          <el-form-item label="登录密码" prop="password">
            <el-input
              v-model="loginForm.password"
              :prefix-icon="Lock"
              autocomplete="current-password"
              type="password"
              placeholder="请输入密码（6-20位）"
              size="large"
              show-password
            />
          </el-form-item>

          <el-alert
            v-if="errorMsg"
            :title="errorMsg"
            type="error"
            show-icon
            :closable="false"
            class="form-error"
          />

          <el-button
            type="primary"
            size="large"
            class="submit-btn"
            :loading="userStore.loggingIn"
            native-type="submit"
          >
            立即登录 <el-icon class="el-icon--right"><Right /></el-icon>
          </el-button>
        </el-form>

        <el-form
          v-else
          ref="registerFormRef"
          :model="registerForm"
          :rules="registerRules"
          label-position="top"
          hide-required-asterisk
          @submit.prevent="handleRegister"
        >
          <el-form-item label="昵称" prop="nickname">
            <el-input
              v-model="registerForm.nickname"
              :prefix-icon="User"
              autocomplete="nickname"
              placeholder="请输入显示昵称"
              size="large"
              clearable
            />
          </el-form-item>

          <el-form-item label="邮箱账号" prop="email">
            <el-input
              v-model="registerForm.email"
              :prefix-icon="Message"
              autocomplete="username"
              placeholder="请输入邮箱账号"
              size="large"
              clearable
            />
          </el-form-item>

          <el-form-item label="设置密码" prop="password">
            <el-input
              v-model="registerForm.password"
              :prefix-icon="Lock"
              autocomplete="new-password"
              type="password"
              placeholder="6-20 位密码"
              size="large"
              show-password
            />
          </el-form-item>

          <el-form-item label="确认密码" prop="confirmPassword">
            <el-input
              v-model="registerForm.confirmPassword"
              :prefix-icon="Lock"
              autocomplete="new-password"
              type="password"
              placeholder="请再次输入密码"
              size="large"
              show-password
            />
          </el-form-item>

          <el-alert
            v-if="errorMsg"
            :title="errorMsg"
            type="error"
            show-icon
            :closable="false"
            class="form-error"
          />

          <el-button
            type="primary"
            size="large"
            class="submit-btn"
            :loading="userStore.loggingIn"
            native-type="submit"
          >
            注册并登录 <el-icon class="el-icon--right"><Right /></el-icon>
          </el-button>
        </el-form>

        <div class="demo-title">点击填充演示账号</div>
        <div class="demo-list">
          <button
            v-for="acc in DEMO_ACCOUNTS"
            :key="acc.id"
            type="button"
            class="demo-card"
            :aria-pressed="activeTab === 'login' && loginForm.email === acc.email && loginForm.password === acc.password"
            :title="`${acc.label} · ${acc.email} · ${acc.roleHint}`"
            @click="applyDemoAccount(acc)"
          >
            <DemoPortrait :id="acc.id" />
            {{ acc.nickname }}
            <el-icon class="selected"><Check /></el-icon>
          </button>
        </div>
        <p class="panel-footer">在不同标签页登录两个账号，即可体验实时对聊</p>
      </div>
    </section>
  </main>
</template>

<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import type { FormInstance, FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { Check, InfoFilled, Lock, Message, Right, User } from '@element-plus/icons-vue'
import { DEFAULT_DEMO_ACCOUNT, DEMO_ACCOUNTS, type DemoAccount } from '@/config/demoAccounts'
import { useUserStore } from '@/stores/user'
import DemoPortrait from './DemoPortrait.vue'

const router = useRouter()
const userStore = useUserStore()

const tabs = [
  { key: 'login', label: '密码登录' },
  { key: 'register', label: '快速注册' }
] as const
const activeTab = ref<'login' | 'register'>('login')
const errorMsg = ref('')

const loginFormRef = ref<FormInstance>()
const registerFormRef = ref<FormInstance>()

const loginForm = reactive({
  email: DEFAULT_DEMO_ACCOUNT.email,
  password: DEFAULT_DEMO_ACCOUNT.password
})

const registerForm = reactive({
  nickname: '',
  email: '',
  password: '',
  confirmPassword: ''
})

const loginRules: FormRules = {
  email: [
    { required: true, message: '请输入邮箱账号', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, max: 20, message: '密码长度需在 6 到 20 位之间', trigger: 'blur' }
  ]
}

const registerRules: FormRules = {
  nickname: [{ required: true, message: '请输入昵称', trigger: 'blur' }],
  email: [
    { required: true, message: '请输入邮箱账号', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请设置密码', trigger: 'blur' },
    { min: 6, max: 20, message: '密码长度需在 6 到 20 位之间', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '请确认密码', trigger: 'blur' },
    {
      validator: (_rule, val, cb) => {
        if (val !== registerForm.password) {
          cb(new Error('两次输入的密码不一致'))
        } else {
          cb()
        }
      },
      trigger: 'blur'
    }
  ]
}

watch(activeTab, () => { errorMsg.value = '' })

function applyDemoAccount(acc: DemoAccount) {
  activeTab.value = 'login'
  loginForm.email = acc.email
  loginForm.password = acc.password
  errorMsg.value = ''
}

async function handleLogin() {
  if (!loginFormRef.value) return
  errorMsg.value = ''
  const valid = await loginFormRef.value.validate().catch(() => false)
  if (!valid) return

  try {
    await userStore.login({
      email: loginForm.email.trim(),
      password: loginForm.password
    })
    ElMessage.success('登录成功')
    router.replace('/chat')
  } catch (err) {
    errorMsg.value = err instanceof Error ? err.message : '登录失败，请检查后端服务'
  }
}

async function handleRegister() {
  if (!registerFormRef.value) return
  errorMsg.value = ''
  const valid = await registerFormRef.value.validate().catch(() => false)
  if (!valid) return

  try {
    await userStore.register({
      nickname: registerForm.nickname.trim(),
      email: registerForm.email.trim(),
      password: registerForm.password,
      confirmPassword: registerForm.confirmPassword
    })
    ElMessage.success('注册成功并已登录')
    router.replace('/chat')
  } catch (err) {
    errorMsg.value = err instanceof Error ? err.message : '注册失败'
  }
}
</script>

<style scoped lang="scss">
@use '@/assets/styles/variables.scss' as *;

.login-page {
  display: grid;
  grid-template-columns: 1fr 1fr;
  min-height: 100%;
  background: white;
}
.brand-panel {
  position: relative;
  background: #dff5f1 url('@/assets/lake.svg') bottom center / 100% 65% no-repeat;
  color: #0c413d;
}
.brand-logo {
  display: flex;
  align-items: center;
  gap: 9px;
  margin: clamp(28px, 5vh, 64px) 0 0 8%;
  font-size: 23px;
  font-weight: 700;
  span { letter-spacing: -.7px; }
}
.intro {
  position: absolute;
  top: 18%;
  left: 12%;
  h1 {
    font-size: clamp(34px, min(3.35vw, 6.4vh), 64px);
    line-height: 1.28;
    margin: 0;
    letter-spacing: .02em;
    span { color: $brand-primary; }
  }
  p { font-size: clamp(14px, 1.22vw, 20px); margin: 16px 0 0; color: #416c69; }
}
.form-panel { padding: 44px 36px; display: grid; place-items: center; }
.form-content {
  width: min(100%, 400px);
  header { display: flex; justify-content: space-between; align-items: center; }
  h2 { font-size: 30px; margin: 0; line-height: 1.4; }
  :deep(.el-form-item) { margin-bottom: 24px; }
  :deep(.el-input__prefix) { font-size: 18px; color: $text-muted; }
  :deep(.el-input__inner) { color: $text-primary; font-size: 15px; }
  :deep(.el-input__wrapper) { border-radius: $radius; }
}
.mode-notice {
  display: flex;
  gap: 6px;
  align-items: center;
  font-size: 12px;
  color: $brand-primary;
  background: #e6f6f1;
  padding: 5px 10px;
  border-radius: 20px;
  border: 0;
  &:hover { background: #d4eee7; }
}
.tab-switch {
  display: flex;
  background: #f1f5f5;
  padding: 4px;
  border-radius: 12px;
  margin: 26px 0;
}
.tab-btn {
  flex: 1;
  height: 38px;
  border-radius: 9px;
  background: none;
  border: none;
  font-size: 15px;
  color: $text-secondary;
  &:hover { color: $brand-primary; }
  &[aria-pressed=true] {
    background: white;
    box-shadow: 0 1px 5px #173d3820;
    color: $brand-primary;
    font-weight: 600;
  }
}
.form-error { margin-bottom: 14px; }
.submit-btn {
  width: 100%;
  height: 48px;
  font-size: 16px;
  border-radius: $radius;
  .el-icon { font-size: 20px; margin-left: 10px; }
}
.demo-title {
  display: flex;
  align-items: center;
  gap: 14px;
  margin: 32px 0 18px;
  color: $text-muted;
  font-size: 13px;
  &::before, &::after { content: ''; height: 1px; flex: 1; background: $border-light; }
}
.demo-list { display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px; }
.demo-card {
  position: relative;
  background: white;
  border: 1px solid $border-light;
  border-radius: $radius;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  height: 60px;
  padding: 0;
  font-weight: 500;
  .selected { display: none; }
  &:hover { background: $bg-list-hover; border-color: #89c8bf; }
  &[aria-pressed=true] {
    border-color: $brand-primary;
    background: #f0fbf7;
    color: #06665c;
    .selected {
      display: grid;
      position: absolute;
      right: -5px;
      top: -6px;
      width: 17px;
      height: 17px;
      color: white;
      border-radius: 50%;
      background: $brand-primary;
    }
  }
}
.panel-footer { margin: 20px 0 0; font-size: 13px; color: $text-muted; text-align: center; }
@media (max-width: 980px) {
  .form-panel { padding-inline: 24px; }
  .intro { left: 8%; }
  .demo-card { gap: 5px; }
}
@media (max-width: 820px), (max-aspect-ratio: 4/5) {
  .login-page { display: block; }
  .brand-panel {
    padding: 25px 7%;
    background-image: none;
    &::after {
      content: '';
      position: absolute;
      right: 0;
      top: 0;
      width: min(40%, 220px);
      height: 100%;
      background: url('@/assets/lake.svg') 65% 12px / 155% 208px no-repeat;
      mask-image: linear-gradient(to right, transparent, black 25%);
    }
  }
  .brand-logo { margin: 0; font-size: 20px; img { width: 34px; height: 34px; } }
  .intro { display: none; }
  .form-panel { padding: 30px 6% 36px; }
  .form-content h2 { font-size: 26px; }
  .form-content :deep(.el-input__inner) { font-size: 16px; }
  .tab-switch { margin: 20px 0; }
  .demo-title { margin-top: 24px; }
  .demo-card { height: 74px; flex-direction: column; font-size: 13px; gap: 4px; }
  .panel-footer { font-size: 12px; }
  .demo-card[aria-pressed=true] .selected { right: 3px; top: 3px; }
}
</style>
