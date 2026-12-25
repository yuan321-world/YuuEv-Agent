<script setup lang="ts">
import { ref, watch } from 'vue'
import { updateUserProfile } from '@/api/auth'
import { useAuthStore } from '@/stores/auth'
import { useExtensionStore } from '@/stores/extensions'

const authStore = useAuthStore()
const extensionStore = useExtensionStore()

const nickname = ref('')
const preferenceText = ref('')
const saving = ref(false)
const errorMsg = ref<string | null>(null)
const successMsg = ref<string | null>(null)

const quickPresets = [
  '出行偏爱步行与在地老字号，避开网红打卡店，博物馆优先提前提醒预约与闭馆日。',
  '回答技术问题直奔主题，优先给出最小可运行 TypeScript / Java / Python 代码，省略寒暄。',
  '饮食偏好清淡不吃太辣，人均预算尽量控制在 80 元以内，路线少走回头路。',
  '输出尽量结构化分点，复杂概念先给一句直白总结再展开细节。',
]

const appendPreset = (text: string): void => {
  const current = preferenceText.value.trim()
  if (!current) {
    preferenceText.value = text
    return
  }
  if (current.includes(text)) return
  preferenceText.value = `${current}\n${text}`
}

const handleSave = async (): Promise<void> => {
  if (!authStore.isAuthenticated || saving.value) return
  saving.value = true
  errorMsg.value = null
  successMsg.value = null
  try {
    const updated = await updateUserProfile({
      nickname: nickname.value.trim() || undefined,
      preferenceText: preferenceText.value.trim(),
    })
    authStore.user = updated
    successMsg.value = '个人偏好记忆已保存，后续对话与地图探索将自动生效'
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '保存个人偏好失败'
  } finally {
    saving.value = false
  }
}

watch(
  () => extensionStore.preferenceModalOpen,
  (open) => {
    if (!open) return
    errorMsg.value = null
    successMsg.value = null
    nickname.value = authStore.user?.nickname ?? ''
    preferenceText.value = authStore.user?.preferenceText ?? ''
  }
)
</script>

<template>
  <Teleport to="body">
    <div
      v-if="extensionStore.preferenceModalOpen"
      class="fixed inset-0 z-50 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
      @click.self="extensionStore.closePreferenceModal()"
    >
      <div class="flex max-h-[86vh] w-full max-w-xl flex-col overflow-hidden rounded-2xl border border-neutral-200 bg-white shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark">
        <!-- Header -->
        <div class="flex items-center justify-between border-b border-neutral-200/80 px-5 py-4 dark:border-neutral-700/80">
          <div>
            <h2 class="text-base font-medium text-neutral-900 dark:text-neutral-100">
              个人偏好记忆
            </h2>
            <p class="mt-0.5 text-xs text-neutral-500 dark:text-neutral-400">
              保存后会自动注入后续「对话」与「地图探索」AI 上下文，无需重复说明个人习惯
            </p>
          </div>
          <button
            type="button"
            class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-700 dark:hover:text-neutral-100"
            title="关闭"
            @click="extensionStore.closePreferenceModal()"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <line x1="18" y1="6" x2="6" y2="18" />
              <line x1="6" y1="6" x2="18" y2="18" />
            </svg>
          </button>
        </div>

        <!-- Body -->
        <div class="flex-1 space-y-4 overflow-y-auto px-5 py-4">
          <div>
            <label class="mb-1 block text-xs text-neutral-600 dark:text-neutral-300">显示昵称</label>
            <input
              v-model="nickname"
              type="text"
              maxlength="64"
              placeholder="输入显示昵称"
              class="w-full rounded-xl border border-neutral-200 bg-white px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
            />
          </div>

          <div>
            <div class="mb-1 flex items-center justify-between">
              <label class="text-xs text-neutral-600 dark:text-neutral-300">
                长期偏好记忆（出行节奏、饮食忌口、技术栈或回答风格）
              </label>
              <span class="text-[11px] tabular-nums text-neutral-400">
                {{ preferenceText.length }} / 2000
              </span>
            </div>
            <textarea
              v-model="preferenceText"
              rows="5"
              maxlength="2000"
              placeholder="例如：我不吃辣，喜欢历史人文与免费公园，行程不要太赶；技术提问偏好 Vue 3 + TypeScript 和 Java 17..."
              class="w-full resize-none rounded-xl border border-neutral-200 bg-white px-3 py-2.5 text-sm leading-relaxed text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
            />
          </div>

          <div class="space-y-1.5">
            <p class="text-[11px] text-neutral-400">快捷填入参考（点击追加）：</p>
            <div class="flex flex-wrap gap-1.5">
              <button
                v-for="(preset, idx) in quickPresets"
                :key="idx"
                type="button"
                class="max-w-full truncate rounded-full border border-neutral-200 px-2.5 py-1 text-[11px] text-neutral-600 transition-colors hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:text-neutral-300 dark:hover:border-neutral-500 dark:hover:text-white"
                @click="appendPreset(preset)"
              >
                + {{ preset.slice(0, 26) }}…
              </button>
            </div>
          </div>

          <p
            v-if="errorMsg"
            class="rounded-xl border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
          >
            {{ errorMsg }}
          </p>
          <p
            v-if="successMsg"
            class="rounded-xl border border-neutral-200 bg-surface-subtle px-3 py-2 text-xs text-neutral-700 dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-200"
          >
            {{ successMsg }}
          </p>
        </div>

        <!-- Footer -->
        <div class="flex items-center justify-between border-t border-neutral-200/80 px-5 py-3.5 dark:border-neutral-700/80">
          <button
            type="button"
            class="rounded-lg px-2.5 py-1.5 text-xs text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
            @click="preferenceText = ''"
          >
            清空记忆
          </button>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="rounded-full border border-neutral-200 px-4 py-1.5 text-xs font-medium text-neutral-700 hover:bg-neutral-100 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-neutral-700"
              @click="extensionStore.closePreferenceModal()"
            >
              关闭
            </button>
            <button
              type="button"
              :disabled="saving"
              class="rounded-full bg-neutral-900 px-4 py-1.5 text-xs font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-50 dark:bg-white dark:text-neutral-900"
              @click="handleSave"
            >
              {{ saving ? '保存中...' : '保存偏好' }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </Teleport>
</template>
