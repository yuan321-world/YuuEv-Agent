<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { ChatSessionVO } from '@/api/chat'
import { useChatStore } from '@/stores/chat'

const route = useRoute()
const router = useRouter()
const chatStore = useChatStore()

const searchText = ref('')
const busyId = ref<number | null>(null)
const errorMsg = ref<string | null>(null)
let searchTimer: number | null = null

const formatUpdatedTime = (iso: string | null | undefined): string => {
  if (!iso) return ''
  const parsed = new Date(iso)
  if (Number.isNaN(parsed.getTime())) return iso.slice(0, 16).replace('T', ' ')
  const month = String(parsed.getMonth() + 1).padStart(2, '0')
  const day = String(parsed.getDate()).padStart(2, '0')
  const hour = String(parsed.getHours()).padStart(2, '0')
  const minute = String(parsed.getMinutes()).padStart(2, '0')
  return `${parsed.getFullYear()}-${month}-${day} ${hour}:${minute}`
}

const handleSearchInput = (event: Event): void => {
  const val = (event.target as HTMLInputElement).value
  searchText.value = val
  if (searchTimer !== null) {
    window.clearTimeout(searchTimer)
  }
  searchTimer = window.setTimeout(() => {
    void chatStore.loadArchivedSessions(val)
  }, 220)
}

const handleViewSession = async (session: ChatSessionVO): Promise<void> => {
  chatStore.closeArchivedModal()
  if (route.name !== 'chat') {
    await router.push('/chat')
  }
  await chatStore.selectSession(session.id)
}

const handleRestore = async (session: ChatSessionVO): Promise<void> => {
  if (busyId.value === session.id) return
  busyId.value = session.id
  errorMsg.value = null
  try {
    await chatStore.unarchiveSession(session.id)
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '恢复归档对话失败'
  } finally {
    busyId.value = null
  }
}

const handleRequestDelete = (session: ChatSessionVO): void => {
  chatStore.requestDeleteSession(session)
}

const handleKeydown = (event: KeyboardEvent): void => {
  if (
    event.key === 'Escape' &&
    chatStore.archivedModalOpen &&
    !chatStore.pendingDeleteSession
  ) {
    chatStore.closeArchivedModal()
  }
}

watch(
  () => chatStore.archivedModalOpen,
  (open) => {
    if (!open) return
    searchText.value = ''
    errorMsg.value = null
    void chatStore.loadArchivedSessions('')
  }
)

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleKeydown)
  if (searchTimer !== null) {
    window.clearTimeout(searchTimer)
  }
})
</script>

<template>
  <Teleport to="body">
    <div
      v-if="chatStore.archivedModalOpen"
      class="fixed inset-0 z-50 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
      @click.self="chatStore.closeArchivedModal()"
    >
      <div class="flex max-h-[84vh] w-full max-w-xl flex-col overflow-hidden rounded-2xl border border-neutral-200 bg-white shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark">
        <!-- Header -->
        <div class="flex items-center justify-between gap-3 border-b border-neutral-200/80 px-5 py-4 dark:border-neutral-700/80">
          <div>
            <h2 class="text-base font-medium text-neutral-900 dark:text-neutral-100">
              已归档对话
            </h2>
            <p class="mt-0.5 text-xs text-neutral-500 dark:text-neutral-400">
              归档的对话已从侧边栏隐藏但完整保留记录，可随时查看、恢复或永久删除
            </p>
          </div>
          <button
            type="button"
            class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-700 dark:hover:text-neutral-100"
            title="关闭"
            @click="chatStore.closeArchivedModal()"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <line x1="18" y1="6" x2="6" y2="18" />
              <line x1="6" y1="6" x2="18" y2="18" />
            </svg>
          </button>
        </div>

        <!-- Search Bar -->
        <div class="border-b border-neutral-200/70 px-5 py-3 dark:border-neutral-800">
          <input
            :value="searchText"
            type="text"
            placeholder="搜索已归档对话标题..."
            class="w-full rounded-xl border border-neutral-200 bg-surface-subtle/60 px-3 py-1.5 text-xs text-neutral-900 placeholder-neutral-400 focus:border-neutral-400 focus:bg-white focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
            @input="handleSearchInput"
          />
        </div>

        <!-- List Body -->
        <div class="flex-1 overflow-y-auto px-5 py-3">
          <p
            v-if="errorMsg"
            class="mb-3 rounded-xl border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
          >
            {{ errorMsg }}
          </p>

          <div
            v-if="chatStore.archivedLoading && chatStore.archivedSessions.length === 0"
            class="py-12 text-center text-xs text-neutral-400"
          >
            正在加载已归档对话...
          </div>

          <div
            v-else-if="chatStore.archivedSessions.length === 0"
            class="flex flex-col items-center justify-center py-12 text-center"
          >
            <svg class="h-7 w-7 text-neutral-300 dark:text-neutral-600" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">
              <polyline points="21 8 21 21 3 21 3 8" />
              <rect x="1" y="3" width="22" height="5" rx="1" />
              <line x1="10" y1="12" x2="14" y2="12" />
            </svg>
            <p class="mt-2.5 text-xs text-neutral-500 dark:text-neutral-400">
              {{ searchText.trim() ? '未找到匹配的已归档对话' : '暂无已归档对话' }}
            </p>
            <p class="mt-1 text-[11px] text-neutral-400 dark:text-neutral-500">
              悬停左侧历史对话并点击「··· → 归档」即可将对话收纳到这里
            </p>
          </div>

          <div v-else class="divide-y divide-neutral-200/70 dark:divide-neutral-800">
            <div
              v-for="session in chatStore.archivedSessions"
              :key="session.id"
              class="flex items-center justify-between gap-3 py-3"
            >
              <button
                type="button"
                class="min-w-0 flex-1 text-left group"
                :title="session.title"
                @click="handleViewSession(session)"
              >
                <p class="truncate text-xs font-medium text-neutral-900 group-hover:underline dark:text-neutral-100">
                  {{ session.title }}
                </p>
                <p class="mt-0.5 text-[11px] tabular-nums text-neutral-400 dark:text-neutral-500">
                  {{ formatUpdatedTime(session.updatedAt) }}
                </p>
              </button>

              <div class="flex shrink-0 items-center gap-1.5">
                <button
                  type="button"
                  class="rounded-lg border border-neutral-200 px-2.5 py-1 text-[11px] text-neutral-700 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-200 dark:hover:bg-neutral-800"
                  @click="handleViewSession(session)"
                >
                  查看
                </button>
                <button
                  type="button"
                  :disabled="busyId === session.id"
                  class="rounded-lg border border-neutral-200 px-2.5 py-1 text-[11px] text-neutral-700 hover:bg-neutral-100 disabled:opacity-40 dark:border-neutral-700 dark:text-neutral-200 dark:hover:bg-neutral-800"
                  @click="handleRestore(session)"
                >
                  {{ busyId === session.id ? '恢复中...' : '恢复' }}
                </button>
                <button
                  type="button"
                  class="rounded-lg border border-neutral-200 px-2.5 py-1 text-[11px] text-red-600 hover:bg-red-50 dark:border-neutral-700 dark:text-red-400 dark:hover:bg-red-950/40"
                  @click="handleRequestDelete(session)"
                >
                  删除
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  </Teleport>
</template>
