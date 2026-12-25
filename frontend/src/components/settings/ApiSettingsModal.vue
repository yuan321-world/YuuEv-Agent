<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  discoverProviderModels,
  type ApiProviderVO,
  type DiscoveredModelVO,
} from '@/api/provider'
import { useAuthStore } from '@/stores/auth'
import { useProviderStore } from '@/stores/provider'

interface ProviderPreset {
  name: string
  baseUrl: string
}

const presets: ProviderPreset[] = [
  { name: '智谱 BigModel', baseUrl: 'https://open.bigmodel.cn/api/paas/v4' },
  { name: 'SiliconFlow', baseUrl: 'https://api.siliconflow.cn/v1' },
  { name: '魔搭 ModelScope', baseUrl: 'https://api-inference.modelscope.cn/v1' },
  { name: 'DeepSeek', baseUrl: 'https://api.deepseek.com/v1' },
  { name: 'DashScope (Qwen)', baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1' },
  { name: 'OpenRouter', baseUrl: 'https://openrouter.ai/api/v1' },
  { name: 'OpenAI', baseUrl: 'https://api.openai.com/v1' },
]

const authStore = useAuthStore()
const providerStore = useProviderStore()

const editingId = ref<number | null>(null)
const providerName = ref('')
const baseUrl = ref('')
const apiKey = ref('')
const showApiKey = ref(false)
const discoveredModels = ref<DiscoveredModelVO[]>([])
const selectedModelIds = ref<string[]>([])
const onlyShowSelected = ref(false)
const defaultChatModel = ref('')
const defaultImageModel = ref('')
const setAsActiveChat = ref(true)
const modelSearch = ref('')

const discovering = ref(false)
const saving = ref(false)
const busyProviderId = ref<number | null>(null)
const errorMsg = ref<string | null>(null)
const successMsg = ref<string | null>(null)

const selectedModels = computed(() => {
  const idSet = new Set(selectedModelIds.value)
  return discoveredModels.value.filter((m) => idSet.has(m.id))
})

const filteredModels = computed(() => {
  const q = modelSearch.value.trim().toLowerCase()
  const selectedSet = new Set(selectedModelIds.value)
  return discoveredModels.value.filter((m) => {
    if (onlyShowSelected.value && !selectedSet.has(m.id)) return false
    if (!q) return true
    return m.id.toLowerCase().includes(q) || m.caps.some((c) => c.toLowerCase().includes(q))
  })
})

const chatModelChoices = computed(() => {
  const pool = selectedModels.value.length > 0 ? selectedModels.value : discoveredModels.value
  const filtered = pool.filter(
    (m) => !m.supportsImage || m.caps.includes('对话') || m.caps.includes('推理') || m.caps.includes('视觉')
  )
  return filtered.length > 0 ? filtered : pool
})

const imageModelChoices = computed(() => {
  const pool = selectedModels.value.length > 0 ? selectedModels.value : discoveredModels.value
  return pool.filter((m) => m.supportsImage)
})

const isModelSelected = (id: string): boolean => selectedModelIds.value.includes(id)

const toggleModelSelection = (id: string): void => {
  if (selectedModelIds.value.includes(id)) {
    selectedModelIds.value = selectedModelIds.value.filter((item) => item !== id)
    if (defaultChatModel.value === id) {
      defaultChatModel.value = chatModelChoices.value[0]?.id ?? ''
    }
  } else {
    selectedModelIds.value = [...selectedModelIds.value, id]
    if (!defaultChatModel.value) {
      const m = discoveredModels.value.find((item) => item.id === id)
      if (m && !m.supportsImage) {
        defaultChatModel.value = m.id
      }
    }
  }
}

const selectAllFiltered = (): void => {
  const next = new Set(selectedModelIds.value)
  for (const m of filteredModels.value) {
    next.add(m.id)
  }
  selectedModelIds.value = Array.from(next)
}

const clearSelectedModels = (): void => {
  selectedModelIds.value = []
  onlyShowSelected.value = false
  defaultChatModel.value = ''
}

const resetFeedback = (): void => {
  errorMsg.value = null
  successMsg.value = null
}

const resetFormToNew = (): void => {
  editingId.value = null
  providerName.value = ''
  baseUrl.value = ''
  apiKey.value = ''
  showApiKey.value = false
  discoveredModels.value = []
  selectedModelIds.value = []
  onlyShowSelected.value = false
  defaultChatModel.value = ''
  defaultImageModel.value = ''
  setAsActiveChat.value =
    providerStore.settingsModalMode !== 'image' || providerStore.providers.length === 0
  modelSearch.value = ''
  resetFeedback()
}

const populateFromGuest = (): void => {
  const cfg = providerStore.guestConfig
  editingId.value = null
  providerName.value = cfg?.providerName ?? ''
  baseUrl.value = cfg?.baseUrl ?? ''
  apiKey.value = cfg?.apiKey ?? ''
  showApiKey.value = false
  discoveredModels.value = cfg?.models ? [...cfg.models] : []
  selectedModelIds.value = discoveredModels.value.map((m) => m.id)
  onlyShowSelected.value = false
  defaultChatModel.value = cfg?.defaultChatModel ?? ''
  defaultImageModel.value = cfg?.defaultImageModel ?? ''
  modelSearch.value = ''
  resetFeedback()
}

const startEditProvider = (item: ApiProviderVO): void => {
  editingId.value = item.id
  providerName.value = item.providerName
  baseUrl.value = item.baseUrl
  apiKey.value = ''
  showApiKey.value = false
  discoveredModels.value = [...(item.cachedModels ?? [])]
  selectedModelIds.value = discoveredModels.value.map((m) => m.id)
  onlyShowSelected.value = false
  defaultChatModel.value = item.defaultChatModel ?? ''
  defaultImageModel.value = item.defaultImageModel ?? ''
  setAsActiveChat.value = item.active
  modelSearch.value = ''
  resetFeedback()
}

const applyPreset = (preset: ProviderPreset): void => {
  if (!providerName.value.trim() || presets.some((p) => p.name === providerName.value.trim())) {
    providerName.value = preset.name
  }
  baseUrl.value = preset.baseUrl
  resetFeedback()
}

const handleDiscover = async (): Promise<void> => {
  resetFeedback()
  const trimmedUrl = baseUrl.value.trim()
  const trimmedKey = apiKey.value.trim()

  if (!editingId.value && (!trimmedUrl || !trimmedKey)) {
    errorMsg.value = '请先填写 Base URL 和 API Key，再拉取可用模型'
    return
  }

  discovering.value = true
  try {
    const previouslySelected = new Set(selectedModelIds.value)
    const res = await discoverProviderModels({
      providerId: editingId.value ?? undefined,
      baseUrl: trimmedUrl || undefined,
      apiKey: trimmedKey || undefined,
      persistCache: false,
    })
    discoveredModels.value = res.models
    onlyShowSelected.value = false

    const availableIds = new Set(res.models.map((m) => m.id))
    let nextSelected: string[] = []
    if (editingId.value !== null && previouslySelected.size > 0) {
      nextSelected = res.models.filter((m) => previouslySelected.has(m.id)).map((m) => m.id)
    }

    if (nextSelected.length === 0) {
      if (res.models.length <= 10) {
        nextSelected = res.models.map((m) => m.id)
      } else {
        const defaults = new Set<string>()
        if (res.suggestedChatModel && availableIds.has(res.suggestedChatModel)) {
          defaults.add(res.suggestedChatModel)
        }
        if (res.suggestedImageModel && availableIds.has(res.suggestedImageModel)) {
          defaults.add(res.suggestedImageModel)
        }
        if (defaults.size === 0 && res.models[0]) {
          defaults.add(res.models[0].id)
        }
        nextSelected = Array.from(defaults)
      }
    }
    selectedModelIds.value = nextSelected

    if (res.suggestedChatModel && (!defaultChatModel.value || !nextSelected.includes(defaultChatModel.value))) {
      defaultChatModel.value = nextSelected.includes(res.suggestedChatModel)
        ? res.suggestedChatModel
        : chatModelChoices.value[0]?.id ?? ''
    }
    if (res.suggestedImageModel && (!defaultImageModel.value || !availableIds.has(defaultImageModel.value))) {
      defaultImageModel.value = res.suggestedImageModel
    }
    if (res.models.length === 0) {
      errorMsg.value = '已连通接口，但未识别出可用对话或生图模型'
    } else if (res.models.length > 10) {
      successMsg.value = `共拉取 ${res.models.length} 个模型，已默认勾选 ${nextSelected.length} 个；请搜索并勾选你需要的模型后再保存`
    } else {
      successMsg.value = `成功拉取 ${res.models.length} 个可用模型，可在下方自由勾选需要的模型`
    }
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '拉取模型失败，请检查地址与 Key'
  } finally {
    discovering.value = false
  }
}

const handleSave = async (): Promise<void> => {
  resetFeedback()
  const name = providerName.value.trim() || '自定义 OpenAI 源'
  const url = baseUrl.value.trim()
  const key = apiKey.value.trim()

  if (!url) {
    errorMsg.value = '请填写 Base URL'
    return
  }

  if (discoveredModels.value.length > 0 && selectedModels.value.length === 0 && !defaultImageModel.value.trim()) {
    errorMsg.value = '请至少勾选 1 个要保留的模型，或在上方手填生图模型 ID'
    return
  }

  const modelsToSave = selectedModels.value
  const safeDefaultChat =
    defaultChatModel.value && modelsToSave.some((m) => m.id === defaultChatModel.value)
      ? defaultChatModel.value
      : modelsToSave.find((m) => !m.supportsImage)?.id || modelsToSave[0]?.id || null

  if (!authStore.isAuthenticated) {
    if (!key) {
      errorMsg.value = '游客临时体验需要填写 API Key（仅存在当前标签页内存）'
      return
    }
    providerStore.saveGuestTempConfig({
      providerName: name,
      baseUrl: url.replace(/\/+$/, ''),
      apiKey: key,
      models: modelsToSave,
      defaultChatModel: safeDefaultChat,
      defaultImageModel: defaultImageModel.value.trim() || null,
    })
    successMsg.value = `已应用临时 API 配置（已选 ${modelsToSave.length} 个模型，不会写入服务端数据库）`
    return
  }

  if (!editingId.value && !key) {
    errorMsg.value = '新增配置时必须填写 API Key'
    return
  }

  saving.value = true
  try {
    await providerStore.saveProviderAndRefresh({
      id: editingId.value ?? undefined,
      providerName: name,
      baseUrl: url,
      apiKey: key || undefined,
      cachedModels: modelsToSave,
      defaultChatModel: safeDefaultChat,
      defaultImageModel: defaultImageModel.value.trim() || null,
      active: setAsActiveChat.value,
    })
    successMsg.value = editingId.value
      ? `API 配置已更新（保留 ${modelsToSave.length} 个模型）`
      : setAsActiveChat.value
        ? `API 配置已 AES-256 加密保存并激活（已保留 ${modelsToSave.length} 个模型）`
        : `API 配置已 AES-256 加密保存（保留 ${modelsToSave.length} 个模型，不影响原对话源）`
    resetFormToNew()
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '保存 API 配置失败'
  } finally {
    saving.value = false
  }
}

const handleActivate = async (id: number): Promise<void> => {
  resetFeedback()
  busyProviderId.value = id
  try {
    await providerStore.activateProviderById(id)
    successMsg.value = '已切换当前激活服务商'
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '切换激活失败'
  } finally {
    busyProviderId.value = null
  }
}

const handleRefreshRow = async (item: ApiProviderVO): Promise<void> => {
  startEditProvider(item)
  await handleDiscover()
}

const handleDelete = async (id: number): Promise<void> => {
  resetFeedback()
  busyProviderId.value = id
  try {
    await providerStore.removeProviderById(id)
    if (editingId.value === id) {
      resetFormToNew()
    }
    successMsg.value = '已删除该服务商配置'
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '删除失败'
  } finally {
    busyProviderId.value = null
  }
}

const handleClearGuest = (): void => {
  providerStore.clearGuestTempConfig()
  resetFormToNew()
  successMsg.value = '已清除本地临时 API 配置'
}

const goToLogin = (): void => {
  providerStore.closeSettingsModal()
  authStore.openModal('login')
}

watch(
  () => providerStore.settingsModalOpen,
  async (open) => {
    if (!open) return
    if (authStore.isAuthenticated) {
      resetFormToNew()
      await providerStore.loadProviders()
      if (!editingId.value && providerStore.settingsModalMode === 'image' && providerStore.providers.length > 0) {
        setAsActiveChat.value = false
      }
    } else {
      populateFromGuest()
    }
  }
)
</script>

<template>
  <Teleport to="body">
    <div
      v-if="providerStore.settingsModalOpen"
      class="fixed inset-0 z-50 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
      @click.self="providerStore.closeSettingsModal()"
    >
      <div class="flex max-h-[88vh] w-full max-w-2xl flex-col overflow-hidden rounded-2xl border border-neutral-200 bg-white shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark">
        <!-- Modal Header -->
        <div class="flex items-center justify-between border-b border-neutral-200/80 px-5 py-4 dark:border-neutral-700/80">
          <div>
            <h2 class="text-base font-medium text-neutral-900 dark:text-neutral-100">
              API 与模型自动识别设置
            </h2>
            <p class="mt-0.5 text-xs text-neutral-500 dark:text-neutral-400">
              接入任意 OpenAI 兼容服务商，自动拉取 `/v1/models` 并打标推理、视觉与生图能力
            </p>
          </div>
          <button
            type="button"
            class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-700 dark:hover:text-neutral-100"
            title="关闭"
            @click="providerStore.closeSettingsModal()"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <line x1="18" y1="6" x2="6" y2="18" />
              <line x1="6" y1="6" x2="18" y2="18" />
            </svg>
          </button>
        </div>

        <!-- Scrollable Body -->
        <div class="flex-1 space-y-5 overflow-y-auto px-5 py-4">
          <!-- Guest Notice -->
          <div
            v-if="!authStore.isAuthenticated"
            class="flex items-start justify-between gap-3 rounded-xl border border-neutral-200 bg-surface-subtle px-3.5 py-2.5 text-xs text-neutral-600 dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-300"
          >
            <p class="leading-relaxed">
              当前为游客模式：API Key 仅保存在当前标签页会话（sessionStorage），关闭标签页即失效，不会写入服务端数据库。登录后可 AES-256 加密保存多组服务商。
            </p>
            <button
              type="button"
              class="shrink-0 rounded-lg border border-neutral-300 px-2.5 py-1 text-xs font-medium text-neutral-800 hover:bg-neutral-100 dark:border-neutral-600 dark:text-neutral-100 dark:hover:bg-neutral-800"
              @click="goToLogin"
            >
              去登录
            </button>
          </div>

          <!-- Saved Providers List (Authenticated) -->
          <section v-if="authStore.isAuthenticated" class="space-y-2.5">
            <div class="flex items-center justify-between">
              <h3 class="text-xs font-medium uppercase tracking-wider text-neutral-500 dark:text-neutral-400">
                已加密保存的服务商（{{ providerStore.providers.length }}）
              </h3>
              <button
                v-if="editingId !== null"
                type="button"
                class="text-xs text-neutral-600 underline-offset-2 hover:text-neutral-900 hover:underline dark:text-neutral-300 dark:hover:text-white"
                @click="resetFormToNew"
              >
                + 新增服务商
              </button>
            </div>

            <div
              v-if="providerStore.loading"
              class="rounded-xl border border-neutral-200/80 px-4 py-3 text-xs text-neutral-500 dark:border-neutral-700"
            >
              正在加载已保存配置...
            </div>

            <div
              v-else-if="providerStore.providers.length === 0"
              class="rounded-xl border border-dashed border-neutral-300 px-4 py-3 text-xs text-neutral-500 dark:border-neutral-700 dark:text-neutral-400"
            >
              尚未保存任何 API 配置，请在下方填写服务商地址与 Key 并拉取模型。
            </div>

            <div v-else class="space-y-2">
              <div
                v-for="item in providerStore.providers"
                :key="item.id"
                :class="[
                  'flex flex-wrap items-center justify-between gap-2 rounded-xl border px-3.5 py-2.5 transition-colors',
                  item.active
                    ? 'border-neutral-900 bg-surface-subtle/70 dark:border-neutral-300 dark:bg-surface-dark'
                    : 'border-neutral-200/90 bg-white dark:border-neutral-700/80 dark:bg-surface-dark/50',
                ]"
              >
                <div class="min-w-0 flex-1">
                  <div class="flex items-center gap-2">
                    <span class="truncate text-sm font-medium text-neutral-900 dark:text-neutral-100">
                      {{ item.providerName }}
                    </span>
                    <span
                      v-if="item.active"
                      class="rounded-full bg-neutral-900 px-2 py-0.5 text-[10px] font-medium text-white dark:bg-neutral-100 dark:text-neutral-900"
                    >
                      当前激活
                    </span>
                    <span class="rounded-full border border-neutral-200 px-2 py-0.5 text-[10px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400">
                      {{ item.cachedModels.length }} 个模型
                    </span>
                    <span
                      v-if="item.defaultImageModel"
                      class="max-w-[150px] truncate rounded-full border border-neutral-200 bg-neutral-100 px-2 py-0.5 text-[10px] text-neutral-600 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-300"
                      :title="`生图模型: ${item.defaultImageModel}`"
                    >
                      生图: {{ item.defaultImageModel }}
                    </span>
                  </div>
                  <p class="mt-0.5 truncate text-[11px] text-neutral-500 dark:text-neutral-400">
                    {{ item.baseUrl }} · Key: {{ item.apiKeyMasked || '****' }}
                  </p>
                </div>

                <div class="flex items-center gap-1.5 text-xs">
                  <button
                    v-if="!item.active"
                    type="button"
                    :disabled="busyProviderId === item.id"
                    class="rounded-lg border border-neutral-200 px-2 py-1 text-neutral-700 hover:bg-neutral-100 disabled:opacity-50 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-neutral-700"
                    @click="handleActivate(item.id)"
                  >
                    激活
                  </button>
                  <button
                    type="button"
                    :disabled="busyProviderId === item.id"
                    class="rounded-lg border border-neutral-200 px-2 py-1 text-neutral-700 hover:bg-neutral-100 disabled:opacity-50 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-neutral-700"
                    @click="handleRefreshRow(item)"
                  >
                    刷新模型
                  </button>
                  <button
                    type="button"
                    :disabled="busyProviderId === item.id"
                    class="rounded-lg border border-neutral-200 px-2 py-1 text-neutral-700 hover:bg-neutral-100 disabled:opacity-50 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-neutral-700"
                    @click="startEditProvider(item)"
                  >
                    编辑
                  </button>
                  <button
                    type="button"
                    :disabled="busyProviderId === item.id"
                    class="rounded-lg border border-neutral-200 px-2 py-1 text-red-600 hover:bg-red-50 disabled:opacity-50 dark:border-neutral-700 dark:text-red-400 dark:hover:bg-red-950/40"
                    @click="handleDelete(item.id)"
                  >
                    删除
                  </button>
                </div>
              </div>
            </div>
          </section>

          <!-- Provider Form -->
          <section class="space-y-3 rounded-xl border border-neutral-200/80 p-4 dark:border-neutral-700/80">
            <div class="flex flex-wrap items-center justify-between gap-2">
              <h3 class="text-xs font-medium text-neutral-800 dark:text-neutral-200">
                {{ editingId ? '编辑已保存服务商' : authStore.isAuthenticated ? '新增 OpenAI 兼容服务商' : '配置游客临时 API' }}
              </h3>
              <div class="flex flex-wrap gap-1.5">
                <button
                  v-for="preset in presets"
                  :key="preset.name"
                  type="button"
                  class="rounded-full border border-neutral-200 px-2.5 py-0.5 text-[11px] text-neutral-600 transition-colors hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:text-neutral-400 dark:hover:border-neutral-500 dark:hover:text-neutral-100"
                  @click="applyPreset(preset)"
                >
                  {{ preset.name }}
                </button>
              </div>
            </div>

            <div class="grid gap-3 sm:grid-cols-2">
              <div>
                <label class="mb-1 block text-xs text-neutral-600 dark:text-neutral-300">服务商名称</label>
                <input
                  v-model="providerName"
                  type="text"
                  placeholder="例如 DeepSeek / SiliconFlow"
                  class="w-full rounded-xl border border-neutral-200 bg-white px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                />
              </div>

              <div>
                <label class="mb-1 block text-xs text-neutral-600 dark:text-neutral-300">Base URL</label>
                <input
                  v-model="baseUrl"
                  type="url"
                  placeholder="https://api.deepseek.com/v1"
                  class="w-full rounded-xl border border-neutral-200 bg-white px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                />
              </div>
            </div>

            <div>
              <label class="mb-1 block text-xs text-neutral-600 dark:text-neutral-300">API Key</label>
              <div class="flex gap-2">
                <div class="relative flex-1">
                  <input
                    v-model="apiKey"
                    :type="showApiKey ? 'text' : 'password'"
                    autocomplete="off"
                    :placeholder="editingId ? '留空则保留已加密保存的 Key' : 'sk-...'"
                    class="w-full rounded-xl border border-neutral-200 bg-white py-2 pl-3 pr-9 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                  />
                  <button
                    type="button"
                    class="absolute right-2.5 top-1/2 -translate-y-1/2 text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200"
                    :title="showApiKey ? '隐藏 Key' : '显示 Key'"
                    @click="showApiKey = !showApiKey"
                  >
                    <svg v-if="showApiKey" class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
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

                <button
                  type="button"
                  :disabled="discovering"
                  class="shrink-0 rounded-xl border border-neutral-300 px-3.5 py-2 text-xs font-medium text-neutral-800 transition-colors hover:bg-neutral-100 disabled:opacity-50 dark:border-neutral-600 dark:text-neutral-100 dark:hover:bg-neutral-700"
                  @click="handleDiscover"
                >
                  {{ discovering ? '拉取中...' : '拉取可用模型' }}
                </button>
              </div>
            </div>

            <!-- Custom Image Model ID (Always accessible, supports manual input without /v1/models) -->
            <div class="space-y-1.5">
              <div class="flex items-center justify-between gap-2">
                <label class="block text-xs text-neutral-600 dark:text-neutral-300">
                  自定义 / 默认生图模型 ID（可选，支持直接手填）
                </label>
                <span class="text-[11px] text-neutral-400">
                  保存后可在图片画室按服务商直接切换
                </span>
              </div>
              <input
                v-model="defaultImageModel"
                type="text"
                placeholder="例如 cogview-4 / dall-e-3 / gpt-image-1 / Kwai-Kolors/Kolors / Qwen/Qwen-Image"
                class="w-full rounded-xl border border-neutral-200 bg-white px-3 py-2 font-mono text-xs text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
              />
              <div v-if="imageModelChoices.length > 0" class="flex flex-wrap items-center gap-1.5 pt-0.5">
                <span class="text-[11px] text-neutral-400">已识别生图模型：</span>
                <button
                  v-for="m in imageModelChoices.slice(0, 8)"
                  :key="m.id"
                  type="button"
                  :class="[
                    'rounded-full border px-2 py-0.5 font-mono text-[10px] transition-colors',
                    defaultImageModel === m.id
                      ? 'border-neutral-900 bg-neutral-900 text-white dark:border-neutral-100 dark:bg-neutral-100 dark:text-neutral-900'
                      : 'border-neutral-200 text-neutral-600 hover:border-neutral-400 dark:border-neutral-700 dark:text-neutral-300 dark:hover:border-neutral-500',
                  ]"
                  @click="defaultImageModel = m.id"
                >
                  {{ m.id }}
                </button>
              </div>
            </div>

            <label
              v-if="authStore.isAuthenticated && providerStore.providers.length > 0"
              class="flex cursor-pointer items-center gap-2 text-xs text-neutral-600 dark:text-neutral-300"
            >
              <input
                v-model="setAsActiveChat"
                type="checkbox"
                class="h-3.5 w-3.5 rounded border-neutral-300 accent-neutral-900 dark:border-neutral-600 dark:accent-white"
              />
              <span>同时设为当前激活的对话服务商（取消勾选可仅保存给图片画室使用，不影响当前对话模型）</span>
            </label>

            <!-- Discovered Models Preview -->
            <div v-if="discoveredModels.length > 0" class="space-y-3 border-t border-neutral-200/70 pt-3 dark:border-neutral-700/70">
              <div>
                <label class="mb-1 block text-xs text-neutral-600 dark:text-neutral-300">默认对话模型</label>
                <select
                  v-model="defaultChatModel"
                  class="w-full rounded-xl border border-neutral-200 bg-white px-3 py-2 text-xs text-neutral-900 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                >
                  <option value="">自动选择</option>
                  <option v-for="m in chatModelChoices" :key="m.id" :value="m.id">
                    {{ m.id }} [{{ m.caps.join('/') }}]
                  </option>
                </select>
              </div>

              <div>
                <div class="mb-2 flex flex-wrap items-center justify-between gap-2">
                  <div class="flex flex-wrap items-center gap-2 text-xs">
                    <span class="font-medium text-neutral-700 dark:text-neutral-200">
                      已勾选 {{ selectedModelIds.length }} / 共 {{ discoveredModels.length }} 个
                    </span>
                    <button
                      type="button"
                      class="rounded-md border border-neutral-200 px-2 py-0.5 text-[11px] text-neutral-600 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800"
                      @click="selectAllFiltered"
                    >
                      全选当前
                    </button>
                    <button
                      type="button"
                      class="rounded-md border border-neutral-200 px-2 py-0.5 text-[11px] text-neutral-600 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800"
                      @click="clearSelectedModels"
                    >
                      清空
                    </button>
                    <button
                      type="button"
                      :class="[
                        'rounded-md border px-2 py-0.5 text-[11px] transition-colors',
                        onlyShowSelected
                          ? 'border-neutral-900 bg-neutral-900 text-white dark:border-neutral-100 dark:bg-neutral-100 dark:text-neutral-900'
                          : 'border-neutral-200 text-neutral-600 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800',
                      ]"
                      @click="onlyShowSelected = !onlyShowSelected"
                    >
                      只看已选
                    </button>
                  </div>
                  <input
                    v-model="modelSearch"
                    type="text"
                    placeholder="搜索模型名或能力标签..."
                    class="w-48 rounded-lg border border-neutral-200 bg-white px-2.5 py-1 text-xs text-neutral-800 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                  />
                </div>
                <div class="max-h-48 divide-y divide-neutral-100 overflow-y-auto rounded-xl border border-neutral-200/80 dark:divide-neutral-800 dark:border-neutral-700/80">
                  <div
                    v-if="filteredModels.length === 0"
                    class="px-3 py-4 text-center text-xs text-neutral-400"
                  >
                    当前筛选下暂无匹配模型
                  </div>
                  <label
                    v-for="model in filteredModels"
                    :key="model.id"
                    :class="[
                      'flex cursor-pointer items-center justify-between gap-2 px-3 py-1.5 text-xs transition-colors hover:bg-neutral-50 dark:hover:bg-neutral-800/60',
                      isModelSelected(model.id) ? 'bg-surface-subtle/60 dark:bg-surface-dark/60' : '',
                    ]"
                  >
                    <span class="flex min-w-0 items-center gap-2">
                      <input
                        type="checkbox"
                        :checked="isModelSelected(model.id)"
                        class="h-3.5 w-3.5 shrink-0 rounded border-neutral-300 accent-neutral-900 dark:border-neutral-600 dark:accent-white"
                        @change="toggleModelSelection(model.id)"
                      />
                      <span class="truncate font-mono text-[11px] text-neutral-800 dark:text-neutral-200">
                        {{ model.id }}
                      </span>
                    </span>
                    <div class="flex shrink-0 items-center gap-1">
                      <span
                        v-for="cap in model.caps"
                        :key="cap"
                        :class="[
                          'rounded px-1.5 py-0.5 text-[10px]',
                          cap === '推理'
                            ? 'bg-neutral-900 text-white dark:bg-neutral-100 dark:text-neutral-900'
                            : 'bg-neutral-100 text-neutral-600 dark:bg-neutral-800 dark:text-neutral-300',
                        ]"
                      >
                        {{ cap }}
                      </span>
                    </div>
                  </label>
                </div>
              </div>
            </div>

            <!-- Feedback Banners -->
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
          </section>
        </div>

        <!-- Footer -->
        <div class="flex items-center justify-between border-t border-neutral-200/80 px-5 py-3.5 dark:border-neutral-700/80">
          <div>
            <button
              v-if="!authStore.isAuthenticated && providerStore.guestConfig"
              type="button"
              class="rounded-lg px-2.5 py-1.5 text-xs text-red-600 hover:bg-red-50 dark:text-red-400 dark:hover:bg-red-950/40"
              @click="handleClearGuest"
            >
              清除临时配置
            </button>
          </div>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="rounded-full border border-neutral-200 px-4 py-1.5 text-xs font-medium text-neutral-700 hover:bg-neutral-100 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-neutral-700"
              @click="providerStore.closeSettingsModal()"
            >
              关闭
            </button>
            <button
              type="button"
              :disabled="saving"
              class="rounded-full bg-neutral-900 px-4 py-1.5 text-xs font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-50 dark:bg-white dark:text-neutral-900"
              @click="handleSave"
            >
            {{
              saving
                ? '保存中...'
                : !authStore.isAuthenticated
                  ? '应用临时配置'
                  : editingId
                    ? '保存修改'
                    : setAsActiveChat
                      ? '加密保存并激活'
                      : '加密保存'
            }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </Teleport>
</template>
