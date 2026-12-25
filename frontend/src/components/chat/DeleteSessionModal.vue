<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { useChatStore } from '@/stores/chat'

const chatStore = useChatStore()
const busy = ref<'delete' | 'archive' | null>(null)
const errorMsg = ref<string | null>(null)

const handleCancel = (): void => {
  if (busy.value) return
  errorMsg.value = null
  chatStore.cancelDeleteSession()
}

const handleConfirmDelete = async (): Promise<void> => {
  if (busy.value || !chatStore.pendingDeleteSession) return
  busy.value = 'delete'
  errorMsg.value = null
  try {
    await chatStore.confirmDeleteSession()
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '删除对话失败，请稍后重试'
  } finally {
    busy.value = null
  }
}

const handleArchiveInstead = async (): Promise<void> => {
  const target = chatStore.pendingDeleteSession
  if (busy.value || !target || target.archived) return
  busy.value = 'archive'
  errorMsg.value = null
  try {
    await chatStore.archiveSession(target.id)
    chatStore.cancelDeleteSession()
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '归档对话失败，请稍后重试'
  } finally {
    busy.value = null
  }
}

const handleKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape' && chatStore.pendingDeleteSession) {
    handleCancel()
  }
}

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleKeydown)
})
</script>

<template>
  <Teleport to="body">
    <div
      v-if="chatStore.pendingDeleteSession"
      class="fixed inset-0 z-[60] flex items-center justify-center bg-black/50 p-4 backdrop-blur-[2px]"
      @click.self="handleCancel"
    >
      <div class="w-full max-w-md overflow-hidden rounded-2xl border border-neutral-200 bg-white p-5 shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark">
        <div class="flex items-start justify-between gap-3">
          <h2 class="text-base font-medium text-neutral-900 dark:text-neutral-100">
            删除这段对话？
          </h2>
          <button
            type="button"
            class="inline-flex h-7 w-7 items-center justify-center rounded-lg text-neutral-400 hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-700 dark:hover:text-neutral-100"
            title="取消"
            @click="handleCancel"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <line x1="18" y1="6" x2="6" y2="18" />
              <line x1="6" y1="6" x2="18" y2="18" />
            </svg>
          </button>
        </div>

        <p class="mt-2.5 text-xs leading-relaxed text-neutral-600 dark:text-neutral-300">
          将永久删除
          <span class="font-medium text-neutral-900 dark:text-neutral-100">
            「{{ chatStore.pendingDeleteSession.title }}」
          </span>
          及其全部历史消息，删除后无法恢复。
        </p>

        <p
          v-if="errorMsg"
          class="mt-3 rounded-xl border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
        >
          {{ errorMsg }}
        </p>

        <div class="mt-5 flex items-center justify-between gap-2">
          <button
            v-if="!chatStore.pendingDeleteSession.archived"
            type="button"
            :disabled="busy !== null"
            class="rounded-full px-3 py-1.5 text-xs text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 disabled:opacity-40 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
            @click="handleArchiveInstead"
          >
            {{ busy === 'archive' ? '归档中...' : '改为归档' }}
          </button>
          <span v-else />

          <div class="flex items-center gap-2">
            <button
              type="button"
              :disabled="busy !== null"
              class="rounded-full border border-neutral-200 px-4 py-1.5 text-xs font-medium text-neutral-700 transition-colors hover:bg-neutral-100 disabled:opacity-40 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-neutral-700"
              @click="handleCancel"
            >
              取消
            </button>
            <button
              type="button"
              :disabled="busy !== null"
              class="rounded-full bg-red-600 px-4 py-1.5 text-xs font-medium text-white transition-colors hover:bg-red-700 disabled:opacity-50 dark:bg-red-600 dark:hover:bg-red-500"
              @click="handleConfirmDelete"
            >
              {{ busy === 'delete' ? '删除中...' : '确认删除' }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </Teleport>
</template>
