<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { ChatSessionVO } from '@/api/chat'
import GlobalSnowfall from '@/components/effects/GlobalSnowfall.vue'
import YuuCompanionPet from '@/components/pet/YuuCompanionPet.vue'
import { useAuthStore } from '@/stores/auth'
import { useChatStore } from '@/stores/chat'
import { useExtensionStore } from '@/stores/extensions'
import { usePetStore } from '@/stores/pet'
import { useSnowStore } from '@/stores/snow'
import { useThemeStore } from '@/stores/theme'
import type { YuuAiState } from '@/utils/yuuPetCatalog'

const route = useRoute()
const router = useRouter()
const themeStore = useThemeStore()
const authStore = useAuthStore()
const chatStore = useChatStore()
const extensionStore = useExtensionStore()
const petStore = usePetStore()
const snowStore = useSnowStore()

const globalPetAiState = computed<YuuAiState>(() => {
  if (chatStore.streaming) {
    const status = chatStore.streamingStatusText ?? ''
    if (
      chatStore.enableBrowserUse ||
      chatStore.enableWebSearch ||
      /搜索|检索|浏览器|网页/.test(status)
    ) {
      return 'searching'
    }
    const last = chatStore.messages[chatStore.messages.length - 1]
    if (
      status.includes('思考') ||
      (last?.role === 'assistant' && Boolean(last.reasoningContent) && !last.content)
    ) {
      return 'thinking'
    }
    return 'streaming'
  }
  if (chatStore.chatError) {
    return 'error'
  }
  return 'idle'
})

const sidebarCollapsed = ref(false)
const accountMenuOpen = ref(false)
const contextPopoverOpen = ref(false)
const contextFeedback = ref<string | null>(null)
const renamingId = ref<number | null>(null)
const renameDraft = ref('')
const sessionMenu = ref<{ session: ChatSessionVO; top: number; left: number } | null>(null)
let searchTimer: number | null = null

const navItems = [
  { name: 'chat', label: '对话', path: '/chat' },
  { name: 'map', label: '地图探索', path: '/map' },
  { name: 'images', label: '图片', path: '/images' },
  { name: 'extensions', label: '插件与 Skill', path: '/extensions' },
] as const

const handleThemeToggle = (): void => {
  themeStore.toggleLightDark()
  void authStore.syncThemeMode(themeStore.mode)
}

const handleLogout = async (): Promise<void> => {
  accountMenuOpen.value = false
  await authStore.logout()
}

const handleOpenUsage = (): void => {
  accountMenuOpen.value = false
  if (!authStore.isAuthenticated) {
    authStore.openModal('login')
    return
  }
  authStore.openUsageModal()
}

const handleOpenArchived = (): void => {
  accountMenuOpen.value = false
  if (!authStore.isAuthenticated) {
    authStore.openModal('login')
    return
  }
  chatStore.openArchivedModal()
}

const handleOpenPreference = (): void => {
  accountMenuOpen.value = false
  if (!authStore.isAuthenticated) {
    authStore.openModal('login')
    return
  }
  extensionStore.openPreferenceModal()
}

const handleNewChat = async (): Promise<void> => {
  await chatStore.startNewChat(false)
  if (route.name !== 'chat') {
    await router.push('/chat')
  }
}

const handleSelectSession = async (session: ChatSessionVO): Promise<void> => {
  if (renamingId.value === session.id) return
  if (route.name !== 'chat') {
    await router.push('/chat')
  }
  await chatStore.selectSession(session.id)
}

const handleSearchInput = (event: Event): void => {
  const value = (event.target as HTMLInputElement).value
  chatStore.searchQuery = value
  if (searchTimer !== null) {
    window.clearTimeout(searchTimer)
  }
  searchTimer = window.setTimeout(() => {
    void chatStore.loadSessions(value)
  }, 220)
}

const beginRename = (session: ChatSessionVO): void => {
  renamingId.value = session.id
  renameDraft.value = session.title
}

const commitRename = async (id: number): Promise<void> => {
  const nextTitle = renameDraft.value.trim()
  renamingId.value = null
  if (nextTitle) {
    await chatStore.renameSession(id, nextTitle)
  }
}

const cancelRename = (): void => {
  renamingId.value = null
  renameDraft.value = ''
}

const closeSessionMenu = (): void => {
  sessionMenu.value = null
}

const toggleSessionMenu = (event: MouseEvent, session: ChatSessionVO): void => {
  if (sessionMenu.value?.session.id === session.id) {
    sessionMenu.value = null
    return
  }
  const btn = event.currentTarget as HTMLElement | null
  if (!btn) return
  const rect = btn.getBoundingClientRect()
  const menuHeight = 156
  const menuWidth = 144
  const openUpward = rect.bottom + menuHeight > window.innerHeight - 12
  const top = openUpward ? Math.max(8, rect.top - menuHeight - 6) : rect.bottom + 6
  const left = Math.min(window.innerWidth - menuWidth - 12, Math.max(8, rect.right - menuWidth))
  sessionMenu.value = { session, top, left }
}

const handleSessionPin = async (session: ChatSessionVO): Promise<void> => {
  closeSessionMenu()
  await chatStore.togglePinSession(session.id)
}

const handleSessionRename = (session: ChatSessionVO): void => {
  closeSessionMenu()
  beginRename(session)
}

const handleSessionArchive = async (session: ChatSessionVO): Promise<void> => {
  closeSessionMenu()
  await chatStore.archiveSession(session.id)
}

const handleSessionDelete = (session: ChatSessionVO): void => {
  closeSessionMenu()
  chatStore.requestDeleteSession(session)
}

const toggleContextPopover = (): void => {
  contextFeedback.value = null
  contextPopoverOpen.value = !contextPopoverOpen.value
}

const handleManualCompress = async (): Promise<void> => {
  contextFeedback.value = null
  try {
    const res = await chatStore.compressActiveSession()
    if (res) {
      contextFeedback.value = res.message
    }
  } catch (err: unknown) {
    contextFeedback.value = err instanceof Error ? err.message : '上下文压缩失败，请稍后重试'
  }
}

const closeMenuOnOutsideClick = (event: MouseEvent): void => {
  const target = event.target as HTMLElement | null
  if (!target?.closest('[data-account-menu]')) {
    accountMenuOpen.value = false
  }
  if (!target?.closest('[data-session-menu]')) {
    sessionMenu.value = null
  }
  if (!target?.closest('[data-context-popover]')) {
    contextPopoverOpen.value = false
  }
}

const handleGlobalKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape') {
    accountMenuOpen.value = false
    sessionMenu.value = null
    contextPopoverOpen.value = false
  }
}

onMounted(() => {
  window.addEventListener('click', closeMenuOnOutsideClick)
  window.addEventListener('keydown', handleGlobalKeydown)
})

onUnmounted(() => {
  window.removeEventListener('click', closeMenuOnOutsideClick)
  window.removeEventListener('keydown', handleGlobalKeydown)
  if (searchTimer !== null) {
    window.clearTimeout(searchTimer)
  }
})
</script>

<template>
  <div class="flex h-screen w-screen overflow-hidden bg-white text-neutral-900 dark:bg-surface-dark dark:text-neutral-100">
    <!-- Minimalist Sidebar -->
    <aside
      :class="[
        'flex shrink-0 flex-col border-r border-neutral-200/80 bg-surface-subtle transition-all duration-200 dark:border-neutral-800 dark:bg-surface-sidebarDark',
        sidebarCollapsed ? 'w-16' : 'w-64',
      ]"
    >
      <!-- Sidebar Header -->
      <div class="flex h-14 items-center justify-between px-3">
        <button
          v-if="!sidebarCollapsed"
          type="button"
          class="flex items-center gap-2 rounded-lg px-2 py-1 text-sm font-semibold tracking-tight text-neutral-900 hover:bg-neutral-200/60 dark:text-neutral-100 dark:hover:bg-neutral-800"
          @click="handleNewChat"
        >
          <span class="inline-flex h-6 w-6 items-center justify-center rounded-md border border-neutral-300 text-xs font-semibold dark:border-neutral-700">
            Y
          </span>
          <span>YuuEv</span>
        </button>

        <button
          type="button"
          class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-neutral-500 hover:bg-neutral-200/60 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-neutral-100"
          :title="sidebarCollapsed ? '展开侧边栏' : '收起侧边栏'"
          @click="sidebarCollapsed = !sidebarCollapsed"
        >
          <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
            <rect x="3" y="4" width="18" height="16" rx="2" />
            <line x1="9" y1="4" x2="9" y2="20" />
          </svg>
        </button>
      </div>

      <!-- 4 Core Entries -->
      <nav class="flex flex-col gap-1 px-2 py-1.5">
        <RouterLink
          v-for="item in navItems"
          :key="item.name"
          :to="item.path"
          :title="item.label"
          :data-snow-ledge="route.name === item.name ? 'sidebar-pill' : undefined"
          :class="[
            'flex items-center gap-3 rounded-lg px-2.5 py-2 text-sm transition-colors',
            route.name === item.name
              ? 'bg-neutral-200/80 font-medium text-neutral-950 dark:bg-neutral-800 dark:text-white'
              : 'text-neutral-600 hover:bg-neutral-200/50 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800/70 dark:hover:text-neutral-100',
          ]"
        >
          <svg
            v-if="item.name === 'chat'"
            class="h-4 w-4 shrink-0"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.6"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
          </svg>
          <svg
            v-else-if="item.name === 'map'"
            class="h-4 w-4 shrink-0"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.6"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <polygon points="3 6 9 3 15 6 21 3 21 18 15 21 9 18 3 21" />
            <line x1="9" y1="3" x2="9" y2="18" />
            <line x1="15" y1="6" x2="15" y2="21" />
          </svg>
          <svg
            v-else-if="item.name === 'images'"
            class="h-4 w-4 shrink-0"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.6"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <rect x="3" y="3" width="18" height="18" rx="2" />
            <circle cx="8.5" cy="8.5" r="1.5" />
            <polyline points="21 15 16 10 5 21" />
          </svg>
          <svg
            v-else
            class="h-4 w-4 shrink-0"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.6"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <rect x="3" y="3" width="7" height="7" rx="1.5" />
            <rect x="14" y="3" width="7" height="7" rx="1.5" />
            <rect x="3" y="14" width="7" height="7" rx="1.5" />
            <rect x="14" y="14" width="7" height="7" rx="1.5" />
          </svg>
          <span v-if="!sidebarCollapsed" class="truncate">{{ item.label }}</span>
        </RouterLink>
      </nav>

      <!-- Session History List -->
      <div
        v-if="!sidebarCollapsed"
        data-snow-ledge="sidebar-divider"
        class="mt-2 flex min-h-0 flex-1 flex-col border-t border-neutral-200/70 px-2 pt-2.5 dark:border-neutral-800"
      >
        <div class="flex items-center justify-between px-1.5">
          <p class="text-[11px] font-medium uppercase tracking-wider text-neutral-400 dark:text-neutral-500">
            历史对话
          </p>
          <button
            type="button"
            class="inline-flex items-center gap-1 rounded-md px-1.5 py-0.5 text-[11px] text-neutral-600 hover:bg-neutral-200/70 hover:text-neutral-900 dark:text-neutral-300 dark:hover:bg-neutral-800 dark:hover:text-white"
            title="开启新对话"
            @click="handleNewChat"
          >
            <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
              <line x1="12" y1="5" x2="12" y2="19" />
              <line x1="5" y1="12" x2="19" y2="12" />
            </svg>
            <span>新对话</span>
          </button>
        </div>

        <template v-if="authStore.isAuthenticated">
          <div class="mt-2 px-1">
            <input
              :value="chatStore.searchQuery"
              type="text"
              data-snow-ledge="sidebar-input"
              placeholder="搜索历史对话..."
              class="w-full rounded-lg border border-neutral-200/90 bg-white px-2.5 py-1 text-xs text-neutral-800 placeholder-neutral-400 focus:border-neutral-400 focus:outline-none dark:border-neutral-700/80 dark:bg-surface-dark dark:text-neutral-100"
              @input="handleSearchInput"
            />
          </div>

          <div
            class="mt-2 flex-1 space-y-0.5 overflow-y-auto pr-0.5"
            @scroll.passive="closeSessionMenu"
          >
            <p
              v-if="chatStore.sessionsLoading && chatStore.sessions.length === 0"
              class="px-2 py-2 text-xs text-neutral-400 dark:text-neutral-500"
            >
              加载中...
            </p>
            <p
              v-else-if="chatStore.sessions.length === 0"
              class="px-2 py-2 text-xs text-neutral-400 dark:text-neutral-500"
            >
              {{ chatStore.searchQuery ? '未找到匹配会话' : '发送第一条消息即可自动保存' }}
            </p>

            <div
              v-for="session in chatStore.sessions"
              :key="session.id"
              :class="[
                'group flex items-center justify-between gap-1 rounded-lg px-2 py-1.5 text-xs transition-colors',
                chatStore.activeSessionId === session.id && route.name === 'chat'
                  ? 'bg-neutral-200/85 font-medium text-neutral-950 dark:bg-neutral-800 dark:text-white'
                  : 'text-neutral-600 hover:bg-neutral-200/50 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800/70 dark:hover:text-neutral-100',
              ]"
            >
              <!-- Inline Rename Input -->
              <input
                v-if="renamingId === session.id"
                v-model="renameDraft"
                type="text"
                autofocus
                class="min-w-0 flex-1 rounded border border-neutral-400 bg-white px-1.5 py-0.5 text-xs text-neutral-900 focus:outline-none dark:border-neutral-600 dark:bg-surface-dark dark:text-neutral-100"
                @keyup.enter="commitRename(session.id)"
                @keyup.esc="cancelRename"
                @blur="commitRename(session.id)"
              />

              <!-- Session Title Button -->
              <button
                v-else
                type="button"
                class="flex min-w-0 flex-1 items-center gap-1.5 text-left"
                :title="session.title"
                @click="handleSelectSession(session)"
              >
                <svg
                  v-if="session.pinned"
                  class="h-3 w-3 shrink-0 text-neutral-500 dark:text-neutral-400"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                >
                  <line x1="12" y1="17" x2="12" y2="22" />
                  <path d="M5 17h14v-1.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V6h1a2 2 0 0 0 0-4H8a2 2 0 0 0 0 4h1v4.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24Z" />
                </svg>
                <span class="truncate">{{ session.title }}</span>
              </button>

              <!-- Hover Three-Dot Menu Trigger -->
              <div
                v-if="renamingId !== session.id"
                data-session-menu
                :class="[
                  'shrink-0 items-center',
                  sessionMenu?.session.id === session.id ? 'flex' : 'hidden group-hover:flex',
                ]"
              >
                <button
                  type="button"
                  class="inline-flex h-6 w-6 items-center justify-center rounded-md text-neutral-400 transition-colors hover:bg-neutral-300/60 hover:text-neutral-900 dark:hover:bg-neutral-700 dark:hover:text-neutral-100"
                  title="更多操作"
                  @click.stop="toggleSessionMenu($event, session)"
                >
                  <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="currentColor">
                    <circle cx="5" cy="12" r="1.8" />
                    <circle cx="12" cy="12" r="1.8" />
                    <circle cx="19" cy="12" r="1.8" />
                  </svg>
                </button>
              </div>
            </div>
          </div>
        </template>

        <p v-else class="mt-2 px-1.5 text-xs leading-relaxed text-neutral-400 dark:text-neutral-500">
          游客对话不写入数据库；登录后自动同步历史会话、置顶与搜索。
        </p>
      </div>
      <div v-else class="flex-1" />

      <!-- Sidebar Footer: Unified Account Entry + Sun/Moon Theme Toggle -->
      <div
        data-snow-ledge="sidebar-divider"
        class="border-t border-neutral-200/80 p-2 dark:border-neutral-800"
      >
        <div
          :class="[
            'flex items-center gap-1',
            sidebarCollapsed ? 'flex-col' : 'justify-between',
          ]"
        >
          <!-- Authenticated Account Button + Upward Popover -->
          <div
            v-if="authStore.isAuthenticated"
            :class="['relative', sidebarCollapsed ? '' : 'min-w-0 flex-1']"
            data-account-menu
          >
            <button
              type="button"
              :class="[
                'flex w-full items-center gap-2.5 rounded-xl px-2 py-2 text-left transition-colors hover:bg-neutral-200/60 dark:hover:bg-neutral-800/80',
                sidebarCollapsed ? 'justify-center' : 'justify-between',
              ]"
              :title="authStore.user?.nickname || '账户与偏好'"
              @click="accountMenuOpen = !accountMenuOpen"
            >
              <span class="flex min-w-0 items-center gap-2.5">
                <span class="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-neutral-900 text-xs font-semibold text-white dark:bg-white dark:text-neutral-900">
                  {{ (authStore.user?.nickname || authStore.user?.username || 'U').slice(0, 1).toUpperCase() }}
                </span>
                <span v-if="!sidebarCollapsed" class="min-w-0 truncate text-xs font-medium text-neutral-900 dark:text-neutral-100">
                  {{ authStore.user?.nickname }}
                </span>
              </span>
            </button>

            <!-- Upward Account Popover Menu -->
            <div
              v-if="accountMenuOpen"
              class="absolute bottom-full left-0 z-40 mb-2 w-56 rounded-2xl border border-neutral-200 bg-white p-1.5 shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark"
            >
              <div class="border-b border-neutral-100 px-2.5 py-2 dark:border-neutral-700/80">
                <p class="truncate text-xs font-medium text-neutral-900 dark:text-neutral-100">
                  {{ authStore.user?.nickname }}
                </p>
                <p class="truncate text-[11px] text-neutral-500 dark:text-neutral-400">
                  {{ authStore.user?.email || '@' + authStore.user?.username }}
                </p>
              </div>

              <div class="mt-1 space-y-0.5">
                <button
                  type="button"
                  class="flex w-full items-center gap-2 rounded-xl px-2.5 py-2 text-left text-xs text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
                  @click="handleOpenUsage"
                >
                  <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                    <line x1="18" y1="20" x2="18" y2="10" />
                    <line x1="12" y1="20" x2="12" y2="4" />
                    <line x1="6" y1="20" x2="6" y2="14" />
                  </svg>
                  <span>用量统计</span>
                </button>

                <button
                  type="button"
                  class="flex w-full items-center gap-2 rounded-xl px-2.5 py-2 text-left text-xs text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
                  @click="handleOpenArchived"
                >
                  <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                    <polyline points="21 8 21 21 3 21 3 8" />
                    <rect x="1" y="3" width="22" height="5" rx="1" />
                    <line x1="10" y1="12" x2="14" y2="12" />
                  </svg>
                  <span>已归档对话</span>
                </button>

                <button
                  type="button"
                  class="flex w-full items-center justify-between gap-2 rounded-xl px-2.5 py-2 text-left text-xs text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
                  @click="handleOpenPreference"
                >
                  <span class="flex items-center gap-2">
                    <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 2a7 7 0 0 1 7 7c0 2.5-1.4 4.7-3.5 5.9V17a2 2 0 0 1-2 2h-3a2 2 0 0 1-2-2v-2.1C6.4 13.7 5 11.5 5 9a7 7 0 0 1 7-7z" />
                      <line x1="9" y1="22" x2="15" y2="22" />
                    </svg>
                    <span>个人记忆库</span>
                  </span>
                  <span
                    v-if="authStore.user?.preferenceText"
                    class="h-1.5 w-1.5 shrink-0 rounded-full bg-neutral-900 dark:bg-neutral-100"
                    title="已配置个人偏好记忆"
                  />
                </button>

                <button
                  type="button"
                  class="flex w-full items-center justify-between gap-2 rounded-xl px-2.5 py-2 text-left text-xs text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
                  @click.stop="petStore.toggleEnabled()"
                >
                  <span class="flex items-center gap-2">
                    <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 2l2.4 7.2L22 12l-7.6 2.8L12 22l-2.4-7.2L2 12l7.6-2.8z" />
                    </svg>
                    <span>桌面宠物 · Yuu 酱</span>
                  </span>
                  <span
                    :class="[
                      'relative inline-flex h-[18px] w-8 shrink-0 items-center rounded-full transition-colors',
                      petStore.enabled
                        ? 'bg-neutral-900 dark:bg-white'
                        : 'bg-neutral-300 dark:bg-neutral-600',
                    ]"
                  >
                    <span
                      :class="[
                        'inline-block h-3.5 w-3.5 rounded-full bg-white transition-transform dark:bg-neutral-900',
                        petStore.enabled ? 'translate-x-[16px]' : 'translate-x-[2px]',
                      ]"
                    />
                  </span>
                </button>
              </div>

              <div class="mt-1 border-t border-neutral-100 pt-1 dark:border-neutral-700/80">
                <button
                  type="button"
                  class="flex w-full items-center justify-between rounded-xl px-2.5 py-2 text-left text-xs text-red-600 hover:bg-red-50 dark:text-red-400 dark:hover:bg-red-950/40"
                  @click="handleLogout"
                >
                  <span>退出登录</span>
                  <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" />
                    <polyline points="16 17 21 12 16 7" />
                    <line x1="21" y1="12" x2="9" y2="12" />
                  </svg>
                </button>
              </div>
            </div>
          </div>

          <!-- Guest Bottom-Left Login Row -->
          <button
            v-else
            type="button"
            :class="[
              'flex items-center gap-2 rounded-xl px-2 py-2 text-left text-xs text-neutral-600 transition-colors hover:bg-neutral-200/60 hover:text-neutral-900 dark:text-neutral-300 dark:hover:bg-neutral-800/80 dark:hover:text-white',
              sidebarCollapsed ? 'justify-center' : 'min-w-0 flex-1 justify-between',
            ]"
            title="登录账号"
            @click="authStore.openModal('login')"
          >
            <span class="flex min-w-0 items-center gap-2">
              <span class="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-full border border-neutral-300 text-neutral-500 dark:border-neutral-600 dark:text-neutral-400">
                <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
                  <circle cx="12" cy="7" r="4" />
                </svg>
              </span>
              <span v-if="!sidebarCollapsed" class="truncate font-medium">游客模式</span>
            </span>
            <span
              v-if="!sidebarCollapsed"
              class="shrink-0 rounded-full bg-neutral-900 px-2.5 py-0.5 text-[11px] font-medium text-white dark:bg-white dark:text-neutral-900"
            >
              登录
            </span>
          </button>

          <!-- Quick Restore Button when Guest Hides Desktop Pet -->
          <button
            v-if="!authStore.isAuthenticated && !petStore.enabled"
            type="button"
            class="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl text-neutral-500 transition-colors hover:bg-neutral-200/60 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800/80 dark:hover:text-white"
            title="开启桌面宠物 · Yuu 酱"
            @click="petStore.setEnabled(true)"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 2l2.4 7.2L22 12l-7.6 2.8L12 22l-2.4-7.2L2 12l7.6-2.8z" />
            </svg>
          </button>

          <!-- Global Snowfall Toggle (Bottom-Left Next to Sun/Moon) -->
          <button
            type="button"
            :class="[
              'inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl transition-colors',
              snowStore.enabled
                ? 'bg-sky-500/10 text-sky-600 hover:bg-sky-500/15 dark:bg-sky-300/10 dark:text-sky-300 dark:hover:bg-sky-300/15'
                : 'text-neutral-500 hover:bg-neutral-200/60 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800/80 dark:hover:text-white',
            ]"
            :title="snowStore.enabled ? '关闭全局落雪（鼠标可打扫积雪）' : '开启全局星夜落雪'"
            @click="snowStore.toggleEnabled()"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.65" stroke-linecap="round" stroke-linejoin="round">
              <line x1="12" y1="2" x2="12" y2="22" />
              <line x1="3.34" y1="7" x2="20.66" y2="17" />
              <line x1="20.66" y1="7" x2="3.34" y2="17" />
              <polyline points="9.5 4.5 12 7 14.5 4.5" />
              <polyline points="9.5 19.5 12 17 14.5 19.5" />
              <polyline points="4.5 10 7.7 9.5 6.8 6.5" />
              <polyline points="19.5 14 16.3 14.5 17.2 17.5" />
              <polyline points="17.2 6.5 16.3 9.5 19.5 10" />
              <polyline points="6.8 17.5 7.7 14.5 4.5 14" />
            </svg>
          </button>

          <!-- Sun / Moon Theme Toggle (Bottom-Left) -->
          <button
            type="button"
            class="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl text-neutral-600 transition-colors hover:bg-neutral-200/60 hover:text-neutral-900 dark:text-neutral-300 dark:hover:bg-neutral-800/80 dark:hover:text-white"
            :title="themeStore.resolvedTheme === 'dark' ? '切换浅色模式' : '切换深色模式'"
            @click="handleThemeToggle"
          >
            <svg
              v-if="themeStore.resolvedTheme === 'dark'"
              class="h-4 w-4"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.6"
              stroke-linecap="round"
              stroke-linejoin="round"
            >
              <circle cx="12" cy="12" r="4" />
              <line x1="12" y1="2" x2="12" y2="4" />
              <line x1="12" y1="20" x2="12" y2="22" />
              <line x1="4.93" y1="4.93" x2="6.34" y2="6.34" />
              <line x1="17.66" y1="17.66" x2="19.07" y2="19.07" />
              <line x1="2" y1="12" x2="4" y2="12" />
              <line x1="20" y1="12" x2="22" y2="12" />
              <line x1="6.34" y1="17.66" x2="4.93" y2="19.07" />
              <line x1="19.07" y1="4.93" x2="17.66" y2="6.34" />
            </svg>
            <svg
              v-else
              class="h-4 w-4"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.6"
              stroke-linecap="round"
              stroke-linejoin="round"
            >
              <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z" />
            </svg>
          </button>
        </div>
      </div>
    </aside>

    <!-- Main Content Area -->
    <div class="flex min-w-0 flex-1 flex-col">
      <!-- Top Bar -->
      <header class="flex h-14 shrink-0 items-center justify-between px-5">
        <div class="flex min-w-0 items-center gap-2 text-sm font-medium text-neutral-700 dark:text-neutral-200">
          <span class="truncate">
            {{ route.name === 'chat' && chatStore.activeSession ? chatStore.activeSession.title : route.meta.title }}
          </span>
          <span
            v-if="route.name === 'chat' && chatStore.temporaryMode"
            class="shrink-0 rounded-full border border-neutral-300 px-2 py-0.5 text-[10px] font-normal text-neutral-600 dark:border-neutral-600 dark:text-neutral-300"
          >
            无痕对话
          </span>
          <span
            v-else-if="route.name === 'chat' && chatStore.activeSession?.archived"
            class="inline-flex shrink-0 items-center gap-1.5 rounded-full border border-neutral-300 px-2 py-0.5 text-[10px] font-normal text-neutral-600 dark:border-neutral-600 dark:text-neutral-300"
          >
            <span>已归档</span>
            <button
              type="button"
              class="underline underline-offset-2 hover:text-neutral-950 dark:hover:text-white"
              @click="chatStore.unarchiveSession(chatStore.activeSession.id)"
            >
              恢复
            </button>
          </span>

          <!-- Context Compression Status / Manual Trigger Popover -->
          <div
            v-if="
              route.name === 'chat' &&
              authStore.isAuthenticated &&
              !chatStore.temporaryMode &&
              chatStore.activeSession &&
              (Boolean(chatStore.activeSession.contextSummary) || chatStore.messages.length >= 6)
            "
            class="relative shrink-0"
            data-context-popover
          >
            <button
              type="button"
              class="inline-flex items-center gap-1 rounded-full border border-neutral-200 px-2 py-0.5 text-[10px] font-normal text-neutral-600 transition-colors hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:text-neutral-300 dark:hover:border-neutral-500 dark:hover:text-white"
              :title="chatStore.activeSession.contextSummary ? '查看或更新已压缩上下文摘要' : '手动压缩当前会话较早上下文'"
              @click="toggleContextPopover"
            >
              <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <polyline points="4 14 10 14 10 20" />
                <polyline points="20 10 14 10 14 4" />
                <line x1="14" y1="10" x2="21" y2="3" />
                <line x1="3" y1="21" x2="10" y2="14" />
              </svg>
              <span>{{ chatStore.activeSession.contextSummary ? '已压缩上下文' : '压缩上下文' }}</span>
            </button>

            <div
              v-if="contextPopoverOpen"
              class="absolute left-0 top-full z-40 mt-2 w-80 rounded-2xl border border-neutral-200 bg-white p-3.5 shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark"
            >
              <div class="flex items-center justify-between gap-2">
                <span class="text-xs font-medium text-neutral-900 dark:text-neutral-100">
                  会话上下文自动压缩
                </span>
                <span class="text-[10px] text-neutral-400">
                  保留最近 6 条原文
                </span>
              </div>

              <div
                v-if="chatStore.activeSession.contextSummary"
                class="mt-2.5 max-h-52 overflow-y-auto whitespace-pre-wrap rounded-xl border border-neutral-200/80 bg-surface-subtle/70 p-2.5 text-[11px] leading-relaxed text-neutral-700 dark:border-neutral-700/80 dark:bg-surface-dark dark:text-neutral-300"
              >
                {{ chatStore.activeSession.contextSummary }}
              </div>
              <p
                v-else
                class="mt-2 text-[11px] leading-relaxed text-neutral-500 dark:text-neutral-400"
              >
                单会话未压缩消息达到 16 条或总长度超过 12,000 字时将自动滚动压缩为结构化摘要，也可以现在手动触发一次压缩。
              </p>

              <p
                v-if="contextFeedback"
                class="mt-2 text-[11px] text-neutral-600 dark:text-neutral-300"
              >
                {{ contextFeedback }}
              </p>

              <div class="mt-3 flex items-center justify-between gap-2">
                <span class="font-mono text-[10px] text-neutral-400">
                  快捷命令：/compact
                </span>
                <button
                  type="button"
                  :disabled="chatStore.compressingContext || chatStore.streaming"
                  class="rounded-full bg-neutral-900 px-3 py-1 text-[11px] font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-40 dark:bg-white dark:text-neutral-900"
                  @click="handleManualCompress"
                >
                  {{
                    chatStore.compressingContext
                      ? '正在压缩...'
                      : chatStore.activeSession.contextSummary
                        ? '更新压缩摘要'
                        : '立即压缩上下文'
                  }}
                </button>
              </div>
            </div>
          </div>
        </div>

        <div class="flex items-center gap-2">
          <!-- Guest Login Button (Top-Right stays clean when signed in) -->
          <button
            v-if="!authStore.isAuthenticated"
            type="button"
            class="rounded-full bg-neutral-900 px-3.5 py-1.5 text-xs font-medium text-white transition-opacity hover:opacity-90 dark:bg-white dark:text-neutral-900"
            @click="authStore.openModal('login')"
          >
            登录
          </button>
        </div>
      </header>

      <!-- Subtle Toast Banner -->
      <div
        v-if="authStore.oauthNotice"
        class="pointer-events-none fixed right-6 top-16 z-40 rounded-lg border border-neutral-200 bg-white px-3.5 py-2 text-xs text-neutral-700 shadow-sm dark:border-neutral-700 dark:bg-surface-elevatedDark dark:text-neutral-200"
      >
        {{ authStore.oauthNotice }}
      </div>

      <!-- Active View -->
      <main class="min-h-0 flex-1 overflow-y-auto">
        <slot />
      </main>
    </div>

    <!-- Floating Session Context Menu (Viewport-Positioned to Avoid Scroll Clipping) -->
    <Teleport to="body">
      <div
        v-if="sessionMenu"
        data-session-menu
        class="fixed z-50 w-36 rounded-xl border border-neutral-200 bg-white p-1 shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark"
        :style="{ top: `${sessionMenu.top}px`, left: `${sessionMenu.left}px` }"
      >
        <button
          type="button"
          class="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-left text-xs text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
          @click="handleSessionPin(sessionMenu.session)"
        >
          <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
            <line x1="12" y1="17" x2="12" y2="22" />
            <path d="M5 17h14v-1.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V6h1a2 2 0 0 0 0-4H8a2 2 0 0 0 0 4h1v4.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24Z" />
          </svg>
          <span>{{ sessionMenu.session.pinned ? '取消置顶' : '置顶' }}</span>
        </button>

        <button
          type="button"
          class="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-left text-xs text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
          @click="handleSessionRename(sessionMenu.session)"
        >
          <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 20h9" />
            <path d="M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z" />
          </svg>
          <span>重命名</span>
        </button>

        <button
          type="button"
          class="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-left text-xs text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
          @click="handleSessionArchive(sessionMenu.session)"
        >
          <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
            <polyline points="21 8 21 21 3 21 3 8" />
            <rect x="1" y="3" width="22" height="5" rx="1" />
            <line x1="10" y1="12" x2="14" y2="12" />
          </svg>
          <span>归档</span>
        </button>

        <div class="my-1 border-t border-neutral-100 dark:border-neutral-700/80" />

        <button
          type="button"
          class="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-left text-xs text-red-600 hover:bg-red-50 dark:text-red-400 dark:hover:bg-red-950/40"
          @click="handleSessionDelete(sessionMenu.session)"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
            <polyline points="3 6 5 6 21 6" />
            <path d="M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6" />
            <path d="M10 11v6" />
            <path d="M14 11v6" />
          </svg>
          <span>删除</span>
        </button>
      </div>
    </Teleport>

    <!-- Global Desktop Companion Pet (Shown Directly in Bottom-Right; Not Duplicated on /pet-demo) -->
    <YuuCompanionPet
      v-if="petStore.enabled && route.name !== 'pet-demo'"
      :ai-state="globalPetAiState"
      allow-hide
      @hide="petStore.setEnabled(false)"
    />

    <!-- Global Falling Snow + Interactive Mouse Sweeping + UI Ledge Accumulation -->
    <GlobalSnowfall v-if="snowStore.enabled" />
  </div>
</template>
