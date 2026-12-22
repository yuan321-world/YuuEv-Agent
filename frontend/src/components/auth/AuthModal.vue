<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import {
  getGithubOAuthUrl,
  loginAccount,
  registerAccount,
  resetPassword,
  sendEmailCode,
} from '@/api/auth'
import SliderCaptcha from '@/components/auth/SliderCaptcha.vue'
import { useAuthStore, type AuthModalTab } from '@/stores/auth'

const authStore = useAuthStore()

const activeTab = ref<AuthModalTab>('login')
const resetStep = ref<1 | 2 | 3>(1)

// Shared feedback state
const submitting = ref(false)
const sendingCode = ref(false)
const errorMessage = ref<string | null>(null)
const infoMessage = ref<string | null>(null)
const showPassword = ref(false)
const captchaToken = ref<string | null>(null)
const captchaRef = ref<InstanceType<typeof SliderCaptcha> | null>(null)

// Cooldown timer for email code
const cooldown = ref(0)
let cooldownTimer: number | null = null

// Login fields
const loginAccountInput = ref('')
const loginPassword = ref('')
const rememberMe = ref(true)

// Register fields
const regUsername = ref('')
const regEmail = ref('')
const regEmailCode = ref('')
const regPassword = ref('')
const regNickname = ref('')

// Reset password fields
const resetEmail = ref('')
const resetEmailCode = ref('')
const resetNewPassword = ref('')
const resetConfirmPassword = ref('')

watch(
  () => authStore.modalOpen,
  (open) => {
    if (open) {
      activeTab.value = authStore.modalTab
      resetStep.value = 1
      clearMessages()
      captchaToken.value = null
      showPassword.value = false
    }
  }
)

const activePasswordValue = computed(() => {
  if (activeTab.value === 'register') return regPassword.value
  if (activeTab.value === 'reset') return resetNewPassword.value
  return ''
})

const passwordStrength = computed(() => {
  const pwd = activePasswordValue.value
  if (!pwd) return { score: 0, label: '' }
  let score = 0
  if (pwd.length >= 8) score++
  if (/[a-zA-Z]/.test(pwd) && /\d/.test(pwd)) score++
  if (pwd.length >= 12 || /[^a-zA-Z0-9]/.test(pwd)) score++
  const labels = ['', '弱', '中', '强']
  return { score, label: labels[score] ?? '弱' }
})

const clearMessages = (): void => {
  errorMessage.value = null
  infoMessage.value = null
}

const switchTab = (tab: AuthModalTab): void => {
  activeTab.value = tab
  resetStep.value = 1
  captchaToken.value = null
  showPassword.value = false
  clearMessages()
  captchaRef.value?.reset()
}

const startCooldown = (seconds: number): void => {
  cooldown.value = seconds
  if (cooldownTimer !== null) {
    window.clearInterval(cooldownTimer)
  }
  cooldownTimer = window.setInterval(() => {
    if (cooldown.value <= 1) {
      cooldown.value = 0
      if (cooldownTimer !== null) {
        window.clearInterval(cooldownTimer)
        cooldownTimer = null
      }
    } else {
      cooldown.value -= 1
    }
  }, 1000)
}

const handleSendCode = async (purpose: 'register' | 'reset'): Promise<void> => {
  clearMessages()
  const email = (purpose === 'register' ? regEmail.value : resetEmail.value).trim()
  if (!email) {
    errorMessage.value = '请先输入邮箱地址'
    return
  }
  if (!captchaToken.value) {
    errorMessage.value = '请先完成滑块人机验证'
    return
  }

  sendingCode.value = true
  try {
    const res = await sendEmailCode({
      email,
      purpose,
      captchaToken: captchaToken.value,
    })
    captchaToken.value = null
    captchaRef.value?.reset()
    startCooldown(res.cooldownSeconds)
    infoMessage.value = res.devLogOnly
      ? '开发模式：6 位验证码已输出至 Java 后端控制台日志（5 分钟内有效）'
      : '6 位验证码已发送至邮箱，请在 5 分钟内查收'
    if (purpose === 'reset') {
      resetStep.value = 2
    }
  } catch (err: unknown) {
    errorMessage.value = err instanceof Error ? err.message : '验证码发送失败'
    captchaToken.value = null
    captchaRef.value?.reset()
  } finally {
    sendingCode.value = false
  }
}

const handleLogin = async (): Promise<void> => {
  clearMessages()
  if (!loginAccountInput.value.trim() || !loginPassword.value) {
    errorMessage.value = '请输入账号和密码'
    return
  }
  if (!captchaToken.value) {
    errorMessage.value = '请先完成滑块人机验证'
    return
  }

  submitting.value = true
  try {
    const res = await loginAccount({
      account: loginAccountInput.value.trim(),
      password: loginPassword.value,
      rememberMe: rememberMe.value,
      captchaToken: captchaToken.value,
    })
    authStore.applyAuthToken(res)
    authStore.closeModal()
  } catch (err: unknown) {
    errorMessage.value = err instanceof Error ? err.message : '登录失败'
    captchaToken.value = null
    captchaRef.value?.reset()
  } finally {
    submitting.value = false
  }
}

const handleRegister = async (): Promise<void> => {
  clearMessages()
  if (!regUsername.value.trim() || !regEmail.value.trim() || !regEmailCode.value.trim() || !regPassword.value) {
    errorMessage.value = '请完整填写用户名、邮箱、验证码与密码'
    return
  }
  submitting.value = true
  try {
    const res = await registerAccount({
      username: regUsername.value.trim(),
      email: regEmail.value.trim(),
      emailCode: regEmailCode.value.trim(),
      password: regPassword.value,
      nickname: regNickname.value.trim() || undefined,
      rememberMe: rememberMe.value,
    })
    authStore.applyAuthToken(res)
    authStore.closeModal()
  } catch (err: unknown) {
    errorMessage.value = err instanceof Error ? err.message : '注册失败'
  } finally {
    submitting.value = false
  }
}

const handleResetPassword = async (): Promise<void> => {
  clearMessages()
  if (!resetEmailCode.value.trim() || !resetNewPassword.value) {
    errorMessage.value = '请输入邮箱验证码与新密码'
    return
  }
  if (resetNewPassword.value !== resetConfirmPassword.value) {
    errorMessage.value = '两次输入的新密码不一致'
    return
  }
  submitting.value = true
  try {
    await resetPassword({
      email: resetEmail.value.trim(),
      emailCode: resetEmailCode.value.trim(),
      newPassword: resetNewPassword.value,
    })
    resetStep.value = 3
    infoMessage.value = '密码重置成功，旧设备登录态已全部吊销'
  } catch (err: unknown) {
    errorMessage.value = err instanceof Error ? err.message : '重置密码失败'
  } finally {
    submitting.value = false
  }
}

const handleGithubLogin = async (): Promise<void> => {
  clearMessages()
  try {
    const res = await getGithubOAuthUrl()
    window.location.href = res.authorizeUrl
  } catch (err: unknown) {
    errorMessage.value = err instanceof Error ? err.message : '无法发起 GitHub 登录'
  }
}

onUnmounted(() => {
  if (cooldownTimer !== null) {
    window.clearInterval(cooldownTimer)
  }
})
</script>

<template>
  <Teleport to="body">
    <div
      v-if="authStore.modalOpen"
      class="fixed inset-0 z-50 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
      @click.self="authStore.closeModal()"
    >
      <div class="w-full max-w-md rounded-2xl border border-neutral-200 bg-white p-6 shadow-xl dark:border-neutral-800 dark:bg-surface-dark">
        <!-- Modal Header -->
        <div class="flex items-center justify-between">
          <div>
            <h2 class="text-lg font-semibold text-neutral-900 dark:text-neutral-100">
              <span v-if="activeTab === 'login'">登录 YuuEv</span>
              <span v-else-if="activeTab === 'register'">创建 YuuEv 账号</span>
              <span v-else>找回密码</span>
            </h2>
            <p class="mt-0.5 text-xs text-neutral-500 dark:text-neutral-400">
              <span v-if="activeTab === 'login'">同步历史对话、加密 API 配置与地图收藏行程</span>
              <span v-else-if="activeTab === 'register'">通过邮箱验证码注册，自动初始化内置工具与技能</span>
              <span v-else>验证绑定邮箱后重置密码并刷新全部登录凭证</span>
            </p>
          </div>
          <button
            type="button"
            class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
            aria-label="关闭"
            @click="authStore.closeModal()"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <line x1="18" y1="6" x2="6" y2="18" />
              <line x1="6" y1="6" x2="18" y2="18" />
            </svg>
          </button>
        </div>

        <!-- Feedback Banners -->
        <div
          v-if="errorMessage"
          class="mt-4 rounded-xl border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-600 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
        >
          {{ errorMessage }}
        </div>
        <div
          v-if="infoMessage"
          class="mt-4 rounded-xl border border-neutral-200 bg-neutral-50 px-3 py-2 text-xs text-neutral-700 dark:border-neutral-700 dark:bg-neutral-800/70 dark:text-neutral-200"
        >
          {{ infoMessage }}
        </div>

        <!-- LOGIN FORM -->
        <form v-if="activeTab === 'login'" class="mt-5 space-y-3.5" @submit.prevent="handleLogin">
          <div>
            <label class="mb-1 block text-xs font-medium text-neutral-700 dark:text-neutral-300">用户名或邮箱</label>
            <input
              v-model="loginAccountInput"
              type="text"
              autocomplete="username"
              placeholder="输入用户名或绑定邮箱"
              class="w-full rounded-xl border border-neutral-200 bg-transparent px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:text-neutral-100 dark:focus:border-neutral-400"
            />
          </div>

          <div>
            <label class="mb-1 block text-xs font-medium text-neutral-700 dark:text-neutral-300">密码</label>
            <div class="relative">
              <input
                v-model="loginPassword"
                :type="showPassword ? 'text' : 'password'"
                autocomplete="current-password"
                placeholder="输入登录密码"
                class="w-full rounded-xl border border-neutral-200 bg-transparent py-2 pl-3 pr-10 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:text-neutral-100 dark:focus:border-neutral-400"
              />
              <button
                type="button"
                class="absolute right-2.5 top-1/2 -translate-y-1/2 text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200"
                :aria-label="showPassword ? '隐藏密码' : '显示密码'"
                @click="showPassword = !showPassword"
              >
                <svg v-if="showPassword" class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94" />
                  <path d="M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19" />
                  <line x1="1" y1="1" x2="23" y2="23" />
                </svg>
                <svg v-else class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
                  <circle cx="12" cy="12" r="3" />
                </svg>
              </button>
            </div>
          </div>

          <SliderCaptcha
            ref="captchaRef"
            @verified="(token) => (captchaToken = token)"
            @reset="captchaToken = null"
          />

          <div class="flex items-center justify-between text-xs">
            <label class="inline-flex cursor-pointer items-center gap-2 text-neutral-600 dark:text-neutral-300">
              <input v-model="rememberMe" type="checkbox" class="h-3.5 w-3.5 rounded border-neutral-300 accent-neutral-900 dark:accent-white" />
              <span>记住登录状态（7 天）</span>
            </label>
            <button
              type="button"
              class="text-neutral-500 hover:text-neutral-900 hover:underline dark:text-neutral-400 dark:hover:text-neutral-100"
              @click="switchTab('reset')"
            >
              忘记密码？
            </button>
          </div>

          <button
            type="submit"
            :disabled="submitting"
            class="w-full rounded-xl bg-neutral-900 py-2.5 text-sm font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-50 dark:bg-white dark:text-neutral-900"
          >
            {{ submitting ? '登录中...' : '登录' }}
          </button>

          <div class="relative py-1">
            <div class="absolute inset-0 flex items-center">
              <div class="w-full border-t border-neutral-200 dark:border-neutral-800" />
            </div>
            <div class="relative flex justify-center text-[11px] text-neutral-400">
              <span class="bg-white px-2 dark:bg-surface-dark">或</span>
            </div>
          </div>

          <button
            type="button"
            class="flex w-full items-center justify-center gap-2 rounded-xl border border-neutral-200 py-2.5 text-sm font-medium text-neutral-700 transition-colors hover:bg-neutral-50 dark:border-neutral-700 dark:text-neutral-200 dark:hover:bg-neutral-800"
            @click="handleGithubLogin"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="currentColor">
              <path d="M12 0.3C5.37 0.3 0 5.67 0 12.3c0 5.3 3.44 9.8 8.2 11.39.6.11.82-.26.82-.58 0-.28-.01-1.03-.02-2.02-3.34.73-4.04-1.61-4.04-1.61-.55-1.39-1.33-1.76-1.33-1.76-1.09-.74.08-.73.08-.73 1.2.09 1.84 1.24 1.84 1.24 1.07 1.83 2.81 1.3 3.5.99.11-.78.42-1.3.76-1.6-2.67-.3-5.47-1.33-5.47-5.93 0-1.31.47-2.38 1.24-3.22-.12-.3-.54-1.52.12-3.18 0 0 1.01-.32 3.3 1.23a11.5 11.5 0 0 1 6 0c2.29-1.55 3.3-1.23 3.3-1.23.66 1.66.24 2.88.12 3.18.77.84 1.24 1.91 1.24 3.22 0 4.61-2.81 5.62-5.48 5.92.43.37.81 1.1.81 2.22 0 1.61-.01 2.9-.01 3.29 0 .32.22.7.83.58C20.57 22.1 24 17.6 24 12.3 24 5.67 18.63.3 12 .3z" />
            </svg>
            <span>使用 GitHub 登录</span>
          </button>

          <p class="pt-1 text-center text-xs text-neutral-500 dark:text-neutral-400">
            还没有账号？
            <button
              type="button"
              class="font-medium text-neutral-900 hover:underline dark:text-neutral-100"
              @click="switchTab('register')"
            >
              立即注册
            </button>
          </p>
        </form>

        <!-- REGISTER FORM -->
        <form v-else-if="activeTab === 'register'" class="mt-5 space-y-3" @submit.prevent="handleRegister">
          <div class="grid grid-cols-2 gap-2.5">
            <div>
              <label class="mb-1 block text-xs font-medium text-neutral-700 dark:text-neutral-300">用户名</label>
              <input
                v-model="regUsername"
                type="text"
                placeholder="3~32 位字母数字"
                class="w-full rounded-xl border border-neutral-200 bg-transparent px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:text-neutral-100"
              />
            </div>
            <div>
              <label class="mb-1 block text-xs font-medium text-neutral-700 dark:text-neutral-300">昵称（可选）</label>
              <input
                v-model="regNickname"
                type="text"
                placeholder="显示名称"
                class="w-full rounded-xl border border-neutral-200 bg-transparent px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:text-neutral-100"
              />
            </div>
          </div>

          <div>
            <label class="mb-1 block text-xs font-medium text-neutral-700 dark:text-neutral-300">邮箱地址</label>
            <input
              v-model="regEmail"
              type="email"
              placeholder="name@example.com"
              class="w-full rounded-xl border border-neutral-200 bg-transparent px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:text-neutral-100"
            />
          </div>

          <SliderCaptcha
            ref="captchaRef"
            @verified="(token) => (captchaToken = token)"
            @reset="captchaToken = null"
          />

          <div>
            <label class="mb-1 block text-xs font-medium text-neutral-700 dark:text-neutral-300">邮箱验证码</label>
            <div class="flex gap-2">
              <input
                v-model="regEmailCode"
                type="text"
                maxlength="6"
                placeholder="6 位数字验证码"
                class="min-w-0 flex-1 rounded-xl border border-neutral-200 bg-transparent px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:text-neutral-100"
              />
              <button
                type="button"
                :disabled="sendingCode || cooldown > 0 || !captchaToken"
                class="shrink-0 rounded-xl border border-neutral-200 px-3 py-2 text-xs font-medium text-neutral-700 transition-colors hover:bg-neutral-100 disabled:cursor-not-allowed disabled:opacity-45 dark:border-neutral-700 dark:text-neutral-200 dark:hover:bg-neutral-800"
                @click="handleSendCode('register')"
              >
                {{ cooldown > 0 ? `${cooldown}s 后重试` : sendingCode ? '发送中...' : '发送验证码' }}
              </button>
            </div>
          </div>

          <div>
            <label class="mb-1 block text-xs font-medium text-neutral-700 dark:text-neutral-300">设置密码</label>
            <div class="relative">
              <input
                v-model="regPassword"
                :type="showPassword ? 'text' : 'password'"
                placeholder="至少 8 位，包含字母和数字"
                class="w-full rounded-xl border border-neutral-200 bg-transparent py-2 pl-3 pr-10 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:text-neutral-100"
              />
              <button
                type="button"
                class="absolute right-2.5 top-1/2 -translate-y-1/2 text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200"
                @click="showPassword = !showPassword"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
                  <circle cx="12" cy="12" r="3" />
                </svg>
              </button>
            </div>
            <!-- Password Strength Bar -->
            <div v-if="regPassword" class="mt-1.5 flex items-center gap-2">
              <div class="grid flex-1 grid-cols-3 gap-1">
                <span :class="['h-1 rounded-full', passwordStrength.score >= 1 ? 'bg-red-500' : 'bg-neutral-200 dark:bg-neutral-700']" />
                <span :class="['h-1 rounded-full', passwordStrength.score >= 2 ? 'bg-amber-500' : 'bg-neutral-200 dark:bg-neutral-700']" />
                <span :class="['h-1 rounded-full', passwordStrength.score >= 3 ? 'bg-emerald-500' : 'bg-neutral-200 dark:bg-neutral-700']" />
              </div>
              <span class="text-[11px] text-neutral-500 dark:text-neutral-400">强度：{{ passwordStrength.label }}</span>
            </div>
          </div>

          <label class="inline-flex cursor-pointer items-center gap-2 text-xs text-neutral-600 dark:text-neutral-300">
            <input v-model="rememberMe" type="checkbox" class="h-3.5 w-3.5 rounded border-neutral-300 accent-neutral-900 dark:accent-white" />
            <span>记住登录状态（7 天）</span>
          </label>

          <button
            type="submit"
            :disabled="submitting"
            class="w-full rounded-xl bg-neutral-900 py-2.5 text-sm font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-50 dark:bg-white dark:text-neutral-900"
          >
            {{ submitting ? '创建中...' : '注册并登录' }}
          </button>

          <p class="pt-1 text-center text-xs text-neutral-500 dark:text-neutral-400">
            已有账号？
            <button
              type="button"
              class="font-medium text-neutral-900 hover:underline dark:text-neutral-100"
              @click="switchTab('login')"
            >
              返回登录
            </button>
          </p>
        </form>

        <!-- RESET PASSWORD 3-STEP FLOW -->
        <div v-else class="mt-5 space-y-4">
          <div class="grid grid-cols-3 gap-2 text-center text-[11px]">
            <div :class="['rounded-lg py-1', resetStep === 1 ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900' : 'bg-neutral-100 text-neutral-500 dark:bg-neutral-800']">
              1. 验证邮箱
            </div>
            <div :class="['rounded-lg py-1', resetStep === 2 ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900' : 'bg-neutral-100 text-neutral-500 dark:bg-neutral-800']">
              2. 设置新密码
            </div>
            <div :class="['rounded-lg py-1', resetStep === 3 ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900' : 'bg-neutral-100 text-neutral-500 dark:bg-neutral-800']">
              3. 完成重置
            </div>
          </div>

          <!-- Step 1 -->
          <div v-if="resetStep === 1" class="space-y-3.5">
            <div>
              <label class="mb-1 block text-xs font-medium text-neutral-700 dark:text-neutral-300">注册邮箱</label>
              <input
                v-model="resetEmail"
                type="email"
                placeholder="输入绑定邮箱"
                class="w-full rounded-xl border border-neutral-200 bg-transparent px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:text-neutral-100"
              />
            </div>

            <SliderCaptcha
              ref="captchaRef"
              @verified="(token) => (captchaToken = token)"
              @reset="captchaToken = null"
            />

            <button
              type="button"
              :disabled="sendingCode || cooldown > 0 || !captchaToken"
              class="w-full rounded-xl bg-neutral-900 py-2.5 text-sm font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-45 dark:bg-white dark:text-neutral-900"
              @click="handleSendCode('reset')"
            >
              {{ sendingCode ? '发送中...' : cooldown > 0 ? `${cooldown}s 后重试` : '发送找回验证码' }}
            </button>
          </div>

          <!-- Step 2 -->
          <form v-else-if="resetStep === 2" class="space-y-3" @submit.prevent="handleResetPassword">
            <p class="text-xs text-neutral-500 dark:text-neutral-400">
              目标邮箱：<span class="font-medium text-neutral-800 dark:text-neutral-200">{{ resetEmail }}</span>
            </p>
            <div>
              <label class="mb-1 block text-xs font-medium text-neutral-700 dark:text-neutral-300">6 位邮箱验证码</label>
              <input
                v-model="resetEmailCode"
                type="text"
                maxlength="6"
                placeholder="输入 6 位验证码"
                class="w-full rounded-xl border border-neutral-200 bg-transparent px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:text-neutral-100"
              />
            </div>
            <div>
              <label class="mb-1 block text-xs font-medium text-neutral-700 dark:text-neutral-300">新密码</label>
              <input
                v-model="resetNewPassword"
                :type="showPassword ? 'text' : 'password'"
                placeholder="至少 8 位，包含字母和数字"
                class="w-full rounded-xl border border-neutral-200 bg-transparent px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:text-neutral-100"
              />
              <div v-if="resetNewPassword" class="mt-1.5 flex items-center gap-2">
                <div class="grid flex-1 grid-cols-3 gap-1">
                  <span :class="['h-1 rounded-full', passwordStrength.score >= 1 ? 'bg-red-500' : 'bg-neutral-200 dark:bg-neutral-700']" />
                  <span :class="['h-1 rounded-full', passwordStrength.score >= 2 ? 'bg-amber-500' : 'bg-neutral-200 dark:bg-neutral-700']" />
                  <span :class="['h-1 rounded-full', passwordStrength.score >= 3 ? 'bg-emerald-500' : 'bg-neutral-200 dark:bg-neutral-700']" />
                </div>
                <span class="text-[11px] text-neutral-500 dark:text-neutral-400">强度：{{ passwordStrength.label }}</span>
              </div>
            </div>
            <div>
              <label class="mb-1 block text-xs font-medium text-neutral-700 dark:text-neutral-300">确认新密码</label>
              <input
                v-model="resetConfirmPassword"
                :type="showPassword ? 'text' : 'password'"
                placeholder="再次输入新密码"
                class="w-full rounded-xl border border-neutral-200 bg-transparent px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:text-neutral-100"
              />
            </div>
            <div class="flex gap-2">
              <button
                type="button"
                class="rounded-xl border border-neutral-200 px-3 py-2 text-xs text-neutral-600 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800"
                @click="resetStep = 1"
              >
                上一步
              </button>
              <button
                type="submit"
                :disabled="submitting"
                class="flex-1 rounded-xl bg-neutral-900 py-2.5 text-sm font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-50 dark:bg-white dark:text-neutral-900"
              >
                {{ submitting ? '提交中...' : '确认重置密码' }}
              </button>
            </div>
          </form>

          <!-- Step 3 -->
          <div v-else class="space-y-4 py-3 text-center">
            <div class="mx-auto inline-flex h-10 w-10 items-center justify-center rounded-full border border-emerald-500/40 bg-emerald-50 text-emerald-600 dark:bg-emerald-950/40 dark:text-emerald-300">
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <polyline points="20 6 9 17 4 12" />
              </svg>
            </div>
            <p class="text-sm text-neutral-700 dark:text-neutral-200">新密码已生效，请使用新密码登录。</p>
            <button
              type="button"
              class="w-full rounded-xl bg-neutral-900 py-2.5 text-sm font-medium text-white hover:opacity-90 dark:bg-white dark:text-neutral-900"
              @click="switchTab('login')"
            >
              返回登录
            </button>
          </div>

          <p v-if="resetStep !== 3" class="text-center text-xs text-neutral-500 dark:text-neutral-400">
            想起密码了？
            <button
              type="button"
              class="font-medium text-neutral-900 hover:underline dark:text-neutral-100"
              @click="switchTab('login')"
            >
              返回登录
            </button>
          </p>
        </div>
      </div>
    </div>
  </Teleport>
</template>
