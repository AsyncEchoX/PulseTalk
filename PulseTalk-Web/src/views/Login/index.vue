<template>
  <div class="login-page">
    <div class="login-shell">
      <div class="brand-panel">
        <div class="brand-logo">
          <span class="logo-mark">脉</span>
          <div>
            <h1>脉语 PulseTalk</h1>
            <p>基于 Spring Cloud + Netty 的分布式即时通信系统</p>
          </div>
        </div>

        <div class="mode-notice">
          <el-icon><InfoFilled /></el-icon>
          <span>当前为本地演示登录模式，账号密码已预置，短信与邮箱验证码已全面停用。</span>
        </div>

        <div class="demo-section">
          <div class="demo-title">一键填充已注册演示账号</div>
          <div class="demo-list">
            <button
              v-for="acc in DEMO_ACCOUNTS"
              :key="acc.id"
              type="button"
              class="demo-card"
              :class="{ active: selectedDemoId === acc.id && activeTab === 'login' }"
              @click="applyDemoAccount(acc)"
            >
              <div class="demo-avatar">{{ getAvatarInitial(acc.nickname) }}</div>
              <div class="demo-meta">
                <div class="demo-name">
                  {{ acc.nickname }}
                  <span class="demo-tag">{{ acc.label }}</span>
                </div>
                <div class="demo-email">{{ acc.email }}</div>
                <div class="demo-hint">{{ acc.roleHint }}</div>
              </div>
            </button>
          </div>
        </div>
      </div>

      <div class="form-panel">
        <div class="tab-switch">
          <button
            type="button"
            class="tab-btn"
            :class="{ active: activeTab === 'login' }"
            @click="activeTab = 'login'"
          >
            密码登录
          </button>
          <button
            type="button"
            class="tab-btn"
            :class="{ active: activeTab === 'register' }"
            @click="activeTab = 'register'"
          >
            快速注册
          </button>
        </div>

        <el-form
          v-if="activeTab === 'login'"
          ref="loginFormRef"
          :model="loginForm"
          :rules="loginRules"
          label-position="top"
          @submit.prevent="handleLogin"
        >
          <el-form-item label="邮箱账号" prop="email">
            <el-input
              v-model="loginForm.email"
              placeholder="请输入邮箱账号"
              size="large"
              clearable
            />
          </el-form-item>

          <el-form-item label="登录密码" prop="password">
            <el-input
              v-model="loginForm.password"
              type="password"
              placeholder="请输入密码（6-20位）"
              size="large"
              show-password
              @keyup.enter="handleLogin"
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
            @click="handleLogin"
          >
            立即登录
          </el-button>
        </el-form>

        <el-form
          v-else
          ref="registerFormRef"
          :model="registerForm"
          :rules="registerRules"
          label-position="top"
          @submit.prevent="handleRegister"
        >
          <el-form-item label="昵称" prop="nickname">
            <el-input
              v-model="registerForm.nickname"
              placeholder="请输入显示昵称"
              size="large"
              clearable
            />
          </el-form-item>

          <el-form-item label="邮箱账号" prop="email">
            <el-input
              v-model="registerForm.email"
              placeholder="请输入邮箱账号（无需验证码）"
              size="large"
              clearable
            />
          </el-form-item>

          <el-form-item label="设置密码" prop="password">
            <el-input
              v-model="registerForm.password"
              type="password"
              placeholder="6-20 位密码"
              size="large"
              show-password
            />
          </el-form-item>

          <el-form-item label="确认密码" prop="confirmPassword">
            <el-input
              v-model="registerForm.confirmPassword"
              type="password"
              placeholder="请再次输入密码"
              size="large"
              show-password
              @keyup.enter="handleRegister"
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
            @click="handleRegister"
          >
            注册并登录
          </el-button>
        </el-form>

        <div class="panel-footer">
          提示：在同一浏览器打开两个标签页，可分别使用不同演示账号实时互聊。
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import type { FormInstance, FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import { InfoFilled } from '@element-plus/icons-vue'
import { DEFAULT_DEMO_ACCOUNT, DEMO_ACCOUNTS, type DemoAccount } from '@/config/demoAccounts'
import { useUserStore } from '@/stores/user'
import { getAvatarInitial } from '@/utils/format'

const router = useRouter()
const userStore = useUserStore()

const activeTab = ref<'login' | 'register'>('login')
const selectedDemoId = ref(DEFAULT_DEMO_ACCOUNT.id)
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

function applyDemoAccount(acc: DemoAccount) {
  activeTab.value = 'login'
  selectedDemoId.value = acc.id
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
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(135deg, #eef4ff 0%, #f5f7fb 50%, #e9eef8 100%);
  padding: 24px;
}

.login-shell {
  width: 920px;
  max-width: 100%;
  background: $bg-white;
  border-radius: 16px;
  box-shadow: 0 20px 50px rgba(22, 42, 75, 0.1);
  display: grid;
  grid-template-columns: 1.05fr 1fr;
  overflow: hidden;
  border: 1px solid rgba(229, 231, 235, 0.9);

  @media (max-width: 780px) {
    grid-template-columns: 1fr;
  }
}

.brand-panel {
  background: #f8fafc;
  padding: 36px 32px;
  border-right: 1px solid $border-light;
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.brand-logo {
  display: flex;
  align-items: center;
  gap: 14px;

  .logo-mark {
    width: 46px;
    height: 46px;
    border-radius: 12px;
    background: linear-gradient(135deg, #1677ff, #3b82f6);
    color: #fff;
    font-size: 22px;
    font-weight: 700;
    display: flex;
    align-items: center;
    justify-content: center;
    box-shadow: 0 6px 16px rgba(22, 119, 255, 0.28);
  }

  h1 {
    margin: 0;
    font-size: 20px;
    font-weight: 700;
    color: $text-primary;
  }

  p {
    margin: 4px 0 0;
    font-size: 13px;
    color: $text-secondary;
  }
}

.mode-notice {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  background: #e8f3ff;
  color: #0e52b6;
  border: 1px solid #bfdbfe;
  padding: 10px 12px;
  border-radius: 10px;
  font-size: 12.5px;
  line-height: 1.5;

  .el-icon {
    margin-top: 2px;
    flex-shrink: 0;
  }
}

.demo-section {
  .demo-title {
    font-size: 13px;
    font-weight: 600;
    color: $text-secondary;
    margin-bottom: 10px;
  }

  .demo-list {
    display: flex;
    flex-direction: column;
    gap: 10px;
  }
}

.demo-card {
  width: 100%;
  text-align: left;
  border: 1px solid $border-light;
  background: $bg-white;
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  align-items: center;
  gap: 12px;
  cursor: pointer;
  transition: all 0.18s ease;

  &:hover {
    border-color: #93c5fd;
    background: #f0f7ff;
  }

  &.active {
    border-color: $brand-primary;
    background: #edf5ff;
    box-shadow: 0 0 0 2px rgba(22, 119, 255, 0.12);
  }

  .demo-avatar {
    width: 38px;
    height: 38px;
    border-radius: 9px;
    background: #1677ff;
    color: #fff;
    font-weight: 600;
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }

  .demo-meta {
    min-width: 0;
    flex: 1;
  }

  .demo-name {
    font-size: 14px;
    font-weight: 600;
    color: $text-primary;
    display: flex;
    align-items: center;
    gap: 8px;
  }

  .demo-tag {
    font-size: 11px;
    font-weight: 500;
    padding: 1px 6px;
    border-radius: 4px;
    background: #e5e7eb;
    color: $text-secondary;
  }

  .demo-email {
    font-size: 12px;
    color: $text-secondary;
    margin-top: 2px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .demo-hint {
    font-size: 11.5px;
    color: $text-muted;
    margin-top: 1px;
  }
}

.form-panel {
  padding: 36px 34px;
  display: flex;
  flex-direction: column;
  justify-content: center;
}

.tab-switch {
  display: flex;
  gap: 20px;
  border-bottom: 1px solid $border-light;
  margin-bottom: 24px;

  .tab-btn {
    border: none;
    background: transparent;
    padding: 0 2px 12px;
    font-size: 16px;
    font-weight: 600;
    color: $text-secondary;
    cursor: pointer;
    position: relative;

    &.active {
      color: $brand-primary;

      &::after {
        content: '';
        position: absolute;
        left: 0;
        right: 0;
        bottom: -1px;
        height: 2px;
        background: $brand-primary;
        border-radius: 2px;
      }
    }
  }
}

.form-error {
  margin-bottom: 14px;
}

.submit-btn {
  width: 100%;
  margin-top: 6px;
  height: 42px;
  font-size: 15px;
  border-radius: 8px;
}

.panel-footer {
  margin-top: 18px;
  font-size: 12px;
  color: $text-muted;
  text-align: center;
  line-height: 1.5;
}
</style>
