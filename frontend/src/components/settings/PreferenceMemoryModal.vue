<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { updateUserProfile } from '@/api/auth'
import {
  clearAllUserMemories,
  createUserMemory,
  deleteUserMemory,
  fetchUserMemories,
  updateUserMemory,
  type MemoryCategory,
  type UserMemoryVO,
} from '@/api/memory'
import { useAuthStore } from '@/stores/auth'
import { useChatStore } from '@/stores/chat'
import { useExtensionStore } from '@/stores/extensions'

const router = useRouter()
const authStore = useAuthStore()
const chatStore = useChatStore()
const extensionStore = useExtensionStore()

const activeTab = ref<'memories' | 'preference'>('memories')

// Tab 1: Long-term structured memories
const memories = ref<UserMemoryVO[]>([])
const memoriesLoading = ref(false)
const categoryFilter = ref<'ALL' | MemoryCategory>('ALL')
const newCategory = ref<MemoryCategory>('FACT')
const newContent = ref('')
const addingMemory = ref(false)
const editingId = ref<number | null>(null)
const editCategory = ref<MemoryCategory>('FACT')
const editContent = ref('')
const savingEdit = ref(false)
const confirmClearAll = ref(false)
const clearingAll = ref(false)
const togglingPluginCode = ref<string | null>(null)
const memoryError = ref<string | null>(null)
const memoryNotice = ref<string | null>(null)

// Tab 2: Free-form preference instruction
const nickname = ref('')
const preferenceText = ref('')
const savingPref = ref(false)
const prefError = ref<string | null>(null)
const prefSuccess = ref<string | null>(null)

const categoryLabels: Record<MemoryCategory, string> = {
  PROFILE: '个人档案',
  PREFERENCE: '偏好习惯',
  PROJECT: '进行中项目',
  FACT: '背景事实',
}

const categoryFilterOptions: Array<{ value: 'ALL' | MemoryCategory; label: string }> = [
  { value: 'ALL', label: '全部' },
  { value: 'PROFILE', label: '个人档案' },
  { value: 'PREFERENCE', label: '偏好习惯' },
  { value: 'PROJECT', label: '进行中项目' },
  { value: 'FACT', label: '背景事实' },
]

const quickPresets = [
  '出行偏爱步行与在地老字号，避开网红打卡店，博物馆优先提前提醒预约与闭馆日。',
  '回答技术问题直奔主题，优先给出最小可运行 TypeScript / Java / Python 代码，省略寒暄。',
  '饮食偏好清淡不吃太辣，人均预算尽量控制在 80 元以内，路线少走回头路。',
  '输出尽量结构化分点，复杂概念先给一句直白总结再展开细节。',
]

const recallPlugin = computed(() =>
  extensionStore.plugins.find((p) => p.code === 'memory_recall') ?? null
)
const autoSavePlugin = computed(() =>
  extensionStore.plugins.find((p) => p.code === 'memory_auto_save') ?? null
)

const filteredMemories = computed(() => {
  if (categoryFilter.value === 'ALL') return memories.value
  return memories.value.filter((m) => m.category === categoryFilter.value)
})

const loadMemories = async (): Promise<void> => {
  if (!authStore.isAuthenticated) return
  memoriesLoading.value = true
  memoryError.value = null
  try {
    memories.value = await fetchUserMemories()
  } catch (err: unknown) {
    memoryError.value = err instanceof Error ? err.message : '加载个人记忆库失败'
  } finally {
    memoriesLoading.value = false
  }
}

const handleToggleMemoryPlugin = async (code: 'memory_recall' | 'memory_auto_save'): Promise<void> => {
  const plugin = code === 'memory_recall' ? recallPlugin.value : autoSavePlugin.value
  if (!plugin || togglingPluginCode.value) return
  togglingPluginCode.value = code
  memoryError.value = null
  try {
    await extensionStore.toggleItem(plugin.id, !plugin.enabled)
  } catch (err: unknown) {
    memoryError.value = err instanceof Error ? err.message : '更新记忆开关失败'
  } finally {
    togglingPluginCode.value = null
  }
}

const handleAddMemory = async (): Promise<void> => {
  const content = newContent.value.trim()
  if (!content || addingMemory.value) return
  addingMemory.value = true
  memoryError.value = null
  memoryNotice.value = null
  try {
    const created = await createUserMemory({
      category: newCategory.value,
      content,
    })
    memories.value = [created, ...memories.value]
    newContent.value = ''
    memoryNotice.value = '已写入个人记忆库'
  } catch (err: unknown) {
    memoryError.value = err instanceof Error ? err.message : '添加记忆失败'
  } finally {
    addingMemory.value = false
  }
}

const handleToggleMemoryEnabled = async (item: UserMemoryVO): Promise<void> => {
  memoryError.value = null
  try {
    const updated = await updateUserMemory(item.id, { enabled: !item.enabled })
    const idx = memories.value.findIndex((m) => m.id === item.id)
    if (idx !== -1) {
      memories.value[idx] = updated
    }
  } catch (err: unknown) {
    memoryError.value = err instanceof Error ? err.message : '切换记忆状态失败'
  }
}

const beginEdit = (item: UserMemoryVO): void => {
  editingId.value = item.id
  editCategory.value = item.category
  editContent.value = item.content
  memoryError.value = null
}

const cancelEdit = (): void => {
  editingId.value = null
  editContent.value = ''
}

const commitEdit = async (id: number): Promise<void> => {
  const content = editContent.value.trim()
  if (!content || savingEdit.value) return
  savingEdit.value = true
  memoryError.value = null
  try {
    const updated = await updateUserMemory(id, {
      category: editCategory.value,
      content,
    })
    const idx = memories.value.findIndex((m) => m.id === id)
    if (idx !== -1) {
      memories.value[idx] = updated
    }
    editingId.value = null
  } catch (err: unknown) {
    memoryError.value = err instanceof Error ? err.message : '更新记忆失败'
  } finally {
    savingEdit.value = false
  }
}

const handleDeleteMemory = async (id: number): Promise<void> => {
  memoryError.value = null
  try {
    await deleteUserMemory(id)
    memories.value = memories.value.filter((m) => m.id !== id)
    if (editingId.value === id) {
      editingId.value = null
    }
  } catch (err: unknown) {
    memoryError.value = err instanceof Error ? err.message : '删除记忆失败'
  }
}

const handleClearAllMemories = async (): Promise<void> => {
  if (clearingAll.value) return
  clearingAll.value = true
  memoryError.value = null
  try {
    await clearAllUserMemories()
    memories.value = []
    confirmClearAll.value = false
    memoryNotice.value = '已清空全部长期记忆条目'
  } catch (err: unknown) {
    memoryError.value = err instanceof Error ? err.message : '清空记忆库失败'
  } finally {
    clearingAll.value = false
  }
}

const jumpToSourceSession = async (sessionId: number): Promise<void> => {
  extensionStore.closePreferenceModal()
  if (router.currentRoute.value.name !== 'chat') {
    await router.push('/chat')
  }
  await chatStore.selectSession(sessionId)
}

const appendPreset = (text: string): void => {
  const current = preferenceText.value.trim()
  if (!current) {
    preferenceText.value = text
    return
  }
  if (current.includes(text)) return
  preferenceText.value = `${current}\n${text}`
}

const handleSavePreference = async (): Promise<void> => {
  if (!authStore.isAuthenticated || savingPref.value) return
  savingPref.value = true
  prefError.value = null
  prefSuccess.value = null
  try {
    const updated = await updateUserProfile({
      nickname: nickname.value.trim() || undefined,
      preferenceText: preferenceText.value.trim(),
    })
    authStore.user = updated
    prefSuccess.value = '长期偏好指令已保存，后续对话与地图探索将自动生效'
  } catch (err: unknown) {
    prefError.value = err instanceof Error ? err.message : '保存个人偏好失败'
  } finally {
    savingPref.value = false
  }
}

const handleKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape' && extensionStore.preferenceModalOpen) {
    extensionStore.closePreferenceModal()
  }
}

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleKeydown)
})

watch(
  () => extensionStore.preferenceModalOpen,
  (open) => {
    if (!open) return
    memoryError.value = null
    memoryNotice.value = null
    prefError.value = null
    prefSuccess.value = null
    confirmClearAll.value = false
    editingId.value = null
    nickname.value = authStore.user?.nickname ?? ''
    preferenceText.value = authStore.user?.preferenceText ?? ''
    void extensionStore.ensureLoaded()
    void loadMemories()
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
      <div class="flex max-h-[86vh] w-full max-w-2xl flex-col overflow-hidden rounded-2xl border border-neutral-200 bg-white shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark">
        <!-- Header -->
        <div class="flex items-center justify-between border-b border-neutral-200/80 px-5 py-4 dark:border-neutral-700/80">
          <div>
            <h2 class="text-base font-medium text-neutral-900 dark:text-neutral-100">
              个人记忆库
            </h2>
            <p class="mt-0.5 text-xs text-neutral-500 dark:text-neutral-400">
              跨会话检索本库历史消息、管理长期结构化记忆与偏好指令（游客与无痕对话默认隔离）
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

        <!-- Live Memory Capability Switches -->
        <div class="grid grid-cols-1 gap-2 border-b border-neutral-200/70 bg-surface-subtle/60 px-5 py-3 dark:border-neutral-700/70 dark:bg-surface-dark/50 sm:grid-cols-2">
          <div class="flex items-center justify-between gap-3 rounded-xl border border-neutral-200/80 bg-white px-3 py-2 dark:border-neutral-700/80 dark:bg-surface-elevatedDark">
            <div class="min-w-0">
              <p class="text-xs font-medium text-neutral-900 dark:text-neutral-100">
                跨会话历史检索
              </p>
              <p class="mt-0.5 truncate text-[11px] text-neutral-500 dark:text-neutral-400">
                新对话自动召回历史库（含归档会话）
              </p>
            </div>
            <button
              type="button"
              role="switch"
              :aria-checked="recallPlugin?.enabled ?? true"
              :disabled="!recallPlugin || togglingPluginCode === 'memory_recall'"
              :class="[
                'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors disabled:opacity-50',
                (recallPlugin?.enabled ?? true)
                  ? 'bg-neutral-900 dark:bg-white'
                  : 'bg-neutral-300 dark:bg-neutral-600',
              ]"
              @click="handleToggleMemoryPlugin('memory_recall')"
            >
              <span
                :class="[
                  'inline-block h-3.5 w-3.5 rounded-full bg-white transition-transform dark:bg-neutral-900',
                  (recallPlugin?.enabled ?? true) ? 'translate-x-[18px]' : 'translate-x-1',
                ]"
              />
            </button>
          </div>

          <div class="flex items-center justify-between gap-3 rounded-xl border border-neutral-200/80 bg-white px-3 py-2 dark:border-neutral-700/80 dark:bg-surface-elevatedDark">
            <div class="min-w-0">
              <p class="text-xs font-medium text-neutral-900 dark:text-neutral-100">
                自动提炼长期记忆
              </p>
              <p class="mt-0.5 truncate text-[11px] text-neutral-500 dark:text-neutral-400">
                回复后异步提炼长期事实与偏好入库
              </p>
            </div>
            <button
              type="button"
              role="switch"
              :aria-checked="autoSavePlugin?.enabled ?? true"
              :disabled="!autoSavePlugin || togglingPluginCode === 'memory_auto_save'"
              :class="[
                'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors disabled:opacity-50',
                (autoSavePlugin?.enabled ?? true)
                  ? 'bg-neutral-900 dark:bg-white'
                  : 'bg-neutral-300 dark:bg-neutral-600',
              ]"
              @click="handleToggleMemoryPlugin('memory_auto_save')"
            >
              <span
                :class="[
                  'inline-block h-3.5 w-3.5 rounded-full bg-white transition-transform dark:bg-neutral-900',
                  (autoSavePlugin?.enabled ?? true) ? 'translate-x-[18px]' : 'translate-x-1',
                ]"
              />
            </button>
          </div>
        </div>

        <!-- Tabs -->
        <div class="flex items-center gap-1 border-b border-neutral-200/80 px-5 pt-2.5 dark:border-neutral-700/80">
          <button
            type="button"
            :class="[
              'flex items-center gap-1.5 border-b-2 px-3 pb-2.5 text-xs font-medium transition-colors',
              activeTab === 'memories'
                ? 'border-neutral-900 text-neutral-900 dark:border-white dark:text-white'
                : 'border-transparent text-neutral-500 hover:text-neutral-800 dark:text-neutral-400 dark:hover:text-neutral-200',
            ]"
            @click="activeTab = 'memories'"
          >
            <span>长期记忆条目</span>
            <span class="rounded-full bg-neutral-100 px-1.5 py-0.5 font-mono text-[10px] text-neutral-600 dark:bg-neutral-800 dark:text-neutral-300">
              {{ memories.length }}/60
            </span>
          </button>

          <button
            type="button"
            :class="[
              'border-b-2 px-3 pb-2.5 text-xs font-medium transition-colors',
              activeTab === 'preference'
                ? 'border-neutral-900 text-neutral-900 dark:border-white dark:text-white'
                : 'border-transparent text-neutral-500 hover:text-neutral-800 dark:text-neutral-400 dark:hover:text-neutral-200',
            ]"
            @click="activeTab = 'preference'"
          >
            长期偏好指令
          </button>
        </div>

        <!-- Tab 1: Structured Long-Term Memories -->
        <template v-if="activeTab === 'memories'">
          <div class="flex min-h-0 flex-1 flex-col overflow-hidden px-5 py-4">
            <!-- Add Memory Inline Bar -->
            <div class="flex flex-col gap-2 sm:flex-row">
              <select
                v-model="newCategory"
                class="rounded-xl border border-neutral-200 bg-white px-2.5 py-2 text-xs text-neutral-700 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-200"
              >
                <option value="PROFILE">个人档案</option>
                <option value="PREFERENCE">偏好习惯</option>
                <option value="PROJECT">进行中项目</option>
                <option value="FACT">背景事实</option>
              </select>
              <input
                v-model="newContent"
                type="text"
                maxlength="500"
                placeholder="手动补充一条长期记忆，例如：我主要使用 Vue 3 + Java 17 开发..."
                class="min-w-0 flex-1 rounded-xl border border-neutral-200 bg-white px-3 py-2 text-xs text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                @keyup.enter="handleAddMemory"
              />
              <button
                type="button"
                :disabled="!newContent.trim() || addingMemory"
                class="shrink-0 rounded-xl bg-neutral-900 px-3.5 py-2 text-xs font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-40 dark:bg-white dark:text-neutral-900"
                @click="handleAddMemory"
              >
                {{ addingMemory ? '写入中...' : '添加' }}
              </button>
            </div>

            <!-- Category Filter Pills -->
            <div class="mt-3 flex flex-wrap items-center gap-1.5">
              <button
                v-for="opt in categoryFilterOptions"
                :key="opt.value"
                type="button"
                :class="[
                  'rounded-full border px-2.5 py-0.5 text-[11px] transition-colors',
                  categoryFilter === opt.value
                    ? 'border-neutral-900 bg-neutral-900 text-white dark:border-white dark:bg-white dark:text-neutral-900'
                    : 'border-neutral-200 text-neutral-600 hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:text-neutral-300 dark:hover:border-neutral-500',
                ]"
                @click="categoryFilter = opt.value"
              >
                {{ opt.label }}
              </button>
            </div>

            <p
              v-if="memoryError"
              class="mt-2.5 rounded-xl border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
            >
              {{ memoryError }}
            </p>
            <p
              v-else-if="memoryNotice"
              class="mt-2.5 rounded-xl border border-neutral-200 bg-surface-subtle px-3 py-2 text-xs text-neutral-700 dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-200"
            >
              {{ memoryNotice }}
            </p>

            <!-- Memory List -->
            <div class="mt-3 min-h-[220px] flex-1 space-y-2 overflow-y-auto pr-0.5">
              <div
                v-if="memoriesLoading"
                class="flex h-32 items-center justify-center text-xs text-neutral-400"
              >
                正在读取记忆库...
              </div>
              <div
                v-else-if="filteredMemories.length === 0"
                class="flex h-36 flex-col items-center justify-center rounded-xl border border-dashed border-neutral-200 px-4 text-center dark:border-neutral-700/80"
              >
                <p class="text-xs text-neutral-500 dark:text-neutral-400">
                  {{
                    memories.length === 0
                      ? '暂无长期记忆条目'
                      : '当前分类下暂无记忆条目'
                  }}
                </p>
                <p class="mt-1 text-[11px] text-neutral-400 dark:text-neutral-500">
                  开启上方「自动提炼长期记忆」后，日常对话中的身份、项目与稳定偏好会自动沉淀在这里，也可上方手动添加。
                </p>
              </div>

              <div
                v-for="item in filteredMemories"
                :key="item.id"
                :class="[
                  'rounded-xl border px-3.5 py-2.5 transition-colors',
                  item.enabled
                    ? 'border-neutral-200/90 bg-white dark:border-neutral-700/80 dark:bg-surface-dark/60'
                    : 'border-neutral-200/50 bg-neutral-50/70 opacity-65 dark:border-neutral-800 dark:bg-neutral-900/40',
                ]"
              >
                <!-- Inline Edit Row -->
                <div v-if="editingId === item.id" class="space-y-2">
                  <div class="flex items-center gap-2">
                    <select
                      v-model="editCategory"
                      class="rounded-lg border border-neutral-300 bg-white px-2 py-1 text-xs text-neutral-700 focus:outline-none dark:border-neutral-600 dark:bg-surface-dark dark:text-neutral-200"
                    >
                      <option value="PROFILE">个人档案</option>
                      <option value="PREFERENCE">偏好习惯</option>
                      <option value="PROJECT">进行中项目</option>
                      <option value="FACT">背景事实</option>
                    </select>
                    <input
                      v-model="editContent"
                      type="text"
                      maxlength="500"
                      class="min-w-0 flex-1 rounded-lg border border-neutral-300 bg-white px-2.5 py-1 text-xs text-neutral-900 focus:outline-none dark:border-neutral-600 dark:bg-surface-dark dark:text-neutral-100"
                      @keyup.enter="commitEdit(item.id)"
                      @keyup.esc="cancelEdit"
                    />
                  </div>
                  <div class="flex justify-end gap-1.5">
                    <button
                      type="button"
                      class="rounded-lg border border-neutral-200 px-2.5 py-1 text-[11px] text-neutral-600 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800"
                      @click="cancelEdit"
                    >
                      取消
                    </button>
                    <button
                      type="button"
                      :disabled="!editContent.trim() || savingEdit"
                      class="rounded-lg bg-neutral-900 px-2.5 py-1 text-[11px] font-medium text-white disabled:opacity-40 dark:bg-white dark:text-neutral-900"
                      @click="commitEdit(item.id)"
                    >
                      保存
                    </button>
                  </div>
                </div>

                <!-- Display Row -->
                <div v-else class="flex items-start justify-between gap-3">
                  <div class="min-w-0 flex-1">
                    <div class="flex flex-wrap items-center gap-1.5">
                      <span class="rounded-md border border-neutral-200 bg-surface-subtle px-1.5 py-0.5 text-[10px] font-medium text-neutral-600 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-300">
                        {{ categoryLabels[item.category] || item.category }}
                      </span>
                      <button
                        v-if="item.sourceSessionId"
                        type="button"
                        class="text-[10px] text-neutral-400 underline-offset-2 hover:text-neutral-700 hover:underline dark:hover:text-neutral-200"
                        title="跳转到提炼出该记忆的原对话"
                        @click="jumpToSourceSession(item.sourceSessionId)"
                      >
                        来源会话 #{{ item.sourceSessionId }}
                      </button>
                    </div>
                    <p class="mt-1.5 break-words text-xs leading-relaxed text-neutral-800 dark:text-neutral-200">
                      {{ item.content }}
                    </p>
                  </div>

                  <div class="flex shrink-0 items-center gap-1 pt-0.5">
                    <button
                      type="button"
                      role="switch"
                      :aria-checked="item.enabled"
                      :title="item.enabled ? '暂停注入此记忆' : '启用此记忆'"
                      :class="[
                        'relative inline-flex h-[18px] w-8 items-center rounded-full transition-colors',
                        item.enabled
                          ? 'bg-neutral-900 dark:bg-white'
                          : 'bg-neutral-300 dark:bg-neutral-600',
                      ]"
                      @click="handleToggleMemoryEnabled(item)"
                    >
                      <span
                        :class="[
                          'inline-block h-3 w-3 rounded-full bg-white transition-transform dark:bg-neutral-900',
                          item.enabled ? 'translate-x-4' : 'translate-x-0.5',
                        ]"
                      />
                    </button>

                    <button
                      type="button"
                      class="inline-flex h-6 w-6 items-center justify-center rounded-md text-neutral-400 hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                      title="编辑"
                      @click="beginEdit(item)"
                    >
                      <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                        <path d="M12 20h9" />
                        <path d="M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z" />
                      </svg>
                    </button>

                    <button
                      type="button"
                      class="inline-flex h-6 w-6 items-center justify-center rounded-md text-neutral-400 hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/40 dark:hover:text-red-400"
                      title="删除"
                      @click="handleDeleteMemory(item.id)"
                    >
                      <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                        <polyline points="3 6 5 6 21 6" />
                        <path d="M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6" />
                      </svg>
                    </button>
                  </div>
                </div>
              </div>
            </div>
          </div>

          <!-- Footer (Only Clear-All Action when non-empty) -->
          <div
            v-if="memories.length > 0"
            class="flex items-center justify-between border-t border-neutral-200/80 px-5 py-3 dark:border-neutral-700/80"
          >
            <span class="text-[11px] text-neutral-400">
              已启用 {{ memories.filter((m) => m.enabled).length }} 条 · 自动注入后续新对话
            </span>

            <div v-if="confirmClearAll" class="flex items-center gap-2">
              <span class="text-[11px] text-red-600 dark:text-red-400">确定清空全部 {{ memories.length }} 条记忆？</span>
              <button
                type="button"
                class="rounded-full border border-neutral-200 px-2.5 py-1 text-[11px] text-neutral-600 hover:bg-neutral-100 dark:border-neutral-600 dark:text-neutral-300 dark:hover:bg-neutral-700"
                @click="confirmClearAll = false"
              >
                取消
              </button>
              <button
                type="button"
                :disabled="clearingAll"
                class="rounded-full bg-red-600 px-3 py-1 text-[11px] font-medium text-white hover:bg-red-700 disabled:opacity-50"
                @click="handleClearAllMemories"
              >
                {{ clearingAll ? '清空中...' : '确认清空' }}
              </button>
            </div>
            <button
              v-else
              type="button"
              class="rounded-lg px-2.5 py-1 text-xs text-neutral-500 hover:bg-red-50 hover:text-red-600 dark:text-neutral-400 dark:hover:bg-red-950/40 dark:hover:text-red-400"
              @click="confirmClearAll = true"
            >
              清空记忆库
            </button>
          </div>
        </template>

        <!-- Tab 2: Free-Form Preference Instruction -->
        <template v-else>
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
                  长期偏好指令（出行节奏、饮食忌口、技术栈或回答风格）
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
              v-if="prefError"
              class="rounded-xl border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
            >
              {{ prefError }}
            </p>
            <p
              v-if="prefSuccess"
              class="rounded-xl border border-neutral-200 bg-surface-subtle px-3 py-2 text-xs text-neutral-700 dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-200"
            >
              {{ prefSuccess }}
            </p>
          </div>

          <!-- Footer -->
          <div class="flex items-center justify-between border-t border-neutral-200/80 px-5 py-3.5 dark:border-neutral-700/80">
            <button
              type="button"
              class="rounded-lg px-2.5 py-1.5 text-xs text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
              @click="preferenceText = ''"
            >
              清空指令
            </button>
            <button
              type="button"
              :disabled="savingPref"
              class="rounded-full bg-neutral-900 px-4 py-1.5 text-xs font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-50 dark:bg-white dark:text-neutral-900"
              @click="handleSavePreference"
            >
              {{ savingPref ? '保存中...' : '保存偏好' }}
            </button>
          </div>
        </template>
      </div>
    </div>
  </Teleport>
</template>
