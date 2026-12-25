import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import {
  activateApiProvider,
  deleteApiProvider,
  discoverProviderModels,
  fetchApiProviders,
  fetchDefaultFreeProviders,
  saveApiProvider,
  type ApiProviderVO,
  type DefaultFreeProviderVO,
  type DiscoveredModelVO,
  type DiscoverModelsVO,
  type SaveApiProviderRequest,
} from '@/api/provider'
import { useAuthStore } from '@/stores/auth'
import type { ReasoningEffort } from '@/types/api'

const GUEST_PROVIDER_KEY = 'yuuev-guest-provider'
const EFFORT_STORAGE_KEY = 'yuuev-reasoning-effort'

export interface GuestTempProvider {
  providerName: string
  baseUrl: string
  apiKey: string
  models: DiscoveredModelVO[]
  defaultChatModel: string | null
  defaultImageModel: string | null
}

function readGuestProvider(): GuestTempProvider | null {
  try {
    const raw = sessionStorage.getItem(GUEST_PROVIDER_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw) as Partial<GuestTempProvider>
    if (!parsed.baseUrl || !parsed.apiKey) return null
    return {
      providerName: parsed.providerName || '临时 API',
      baseUrl: parsed.baseUrl,
      apiKey: parsed.apiKey,
      models: Array.isArray(parsed.models) ? parsed.models : [],
      defaultChatModel: parsed.defaultChatModel ?? null,
      defaultImageModel: parsed.defaultImageModel ?? null,
    }
  } catch {
    return null
  }
}

function readStoredEffort(): ReasoningEffort {
  const val = localStorage.getItem(EFFORT_STORAGE_KEY)
  if (val === 'none' || val === 'low' || val === 'high' || val === 'xhigh') {
    return val
  }
  return 'high'
}

export const useProviderStore = defineStore('provider', () => {
  const authStore = useAuthStore()

  const providers = ref<ApiProviderVO[]>([])
  const defaultFreeProviders = ref<DefaultFreeProviderVO[]>([])
  const guestConfig = ref<GuestTempProvider | null>(readGuestProvider())
  const loading = ref(false)
  const settingsModalOpen = ref(false)
  const settingsModalMode = ref<'chat' | 'image'>('chat')
  const selectedModelId = ref<string>('')
  const selectedFreeProviderCode = ref<string | null>(null)
  const reasoningEffort = ref<ReasoningEffort>(readStoredEffort())

  const activeProvider = computed<ApiProviderVO | null>(() => {
    if (!authStore.isAuthenticated) return null
    return providers.value.find((p) => p.active) ?? providers.value[0] ?? null
  })

  const availableModels = computed<DiscoveredModelVO[]>(() => {
    if (authStore.isAuthenticated) {
      return activeProvider.value?.cachedModels ?? []
    }
    return guestConfig.value?.models ?? []
  })

  const chatModels = computed<DiscoveredModelVO[]>(() => {
    const nonPureImage = availableModels.value.filter(
      (m) => !m.supportsImage || m.caps.includes('对话') || m.caps.includes('推理') || m.caps.includes('视觉')
    )
    return nonPureImage.length > 0 ? nonPureImage : availableModels.value
  })

  const imageModels = computed<DiscoveredModelVO[]>(() => {
    return availableModels.value.filter((m) => m.supportsImage)
  })

  const hasFreeDefaults = computed<boolean>(() => {
    return defaultFreeProviders.value.some((fp) => fp.models.length > 0)
  })

  const primaryFreeDefault = computed<{
    providerCode: string
    providerName: string
    model: DiscoveredModelVO
  } | null>(() => {
    const first = defaultFreeProviders.value.find((fp) => fp.models.length > 0)
    const firstModel = first?.models[0]
    if (!first || !firstModel) return null
    return {
      providerCode: first.providerCode,
      providerName: first.providerName,
      model: firstModel,
    }
  })

  const isPrimaryDefaultModel = (providerCode: string, modelId: string): boolean => {
    return Boolean(
      primaryFreeDefault.value &&
        primaryFreeDefault.value.providerCode === providerCode &&
        primaryFreeDefault.value.model.id === modelId
    )
  }

  const hasCustomApi = computed<boolean>(() => {
    if (!authStore.isAuthenticated) return false
    return activeProvider.value !== null
  })

  const hasConfiguredApi = computed<boolean>(() => {
    return hasCustomApi.value || hasFreeDefaults.value
  })

  const activeFreeProvider = computed<DefaultFreeProviderVO | null>(() => {
    if (!selectedFreeProviderCode.value) return null
    return (
      defaultFreeProviders.value.find((fp) => fp.providerCode === selectedFreeProviderCode.value) ??
      null
    )
  })

  const activeProviderLabel = computed<string>(() => {
    if (!authStore.isAuthenticated) {
      return primaryFreeDefault.value ? '默认模型' : '登录后可用'
    }
    if (selectedFreeProviderCode.value && activeFreeProvider.value) {
      return activeFreeProvider.value.providerName
    }
    if (activeProvider.value) {
      return activeProvider.value.providerName
    }
    if (defaultFreeProviders.value.length > 0) {
      return defaultFreeProviders.value[0]?.providerName ?? '内置免费'
    }
    return '未配置 API'
  })

  const selectedModel = computed<DiscoveredModelVO | null>(() => {
    if (!selectedModelId.value) return null
    if (selectedFreeProviderCode.value) {
      const fp = activeFreeProvider.value
      return fp?.models.find((m) => m.id === selectedModelId.value) ?? null
    }
    return availableModels.value.find((m) => m.id === selectedModelId.value) ?? null
  })

  const selectedModelSupportsReasoning = computed<boolean>(() => {
    return Boolean(selectedModel.value?.supportsReasoning)
  })

  const syncSelectedModel = (): void => {
    // Unauthenticated guests are strictly locked to the primary system default model
    if (!authStore.isAuthenticated) {
      if (primaryFreeDefault.value) {
        selectedFreeProviderCode.value = primaryFreeDefault.value.providerCode
        selectedModelId.value = primaryFreeDefault.value.model.id
      } else {
        selectedFreeProviderCode.value = null
        selectedModelId.value = ''
      }
      return
    }

    // Keep explicit free model selection if still valid
    if (selectedFreeProviderCode.value) {
      const fp = defaultFreeProviders.value.find(
        (item) => item.providerCode === selectedFreeProviderCode.value
      )
      if (fp && fp.models.some((m) => m.id === selectedModelId.value)) {
        return
      }
      selectedFreeProviderCode.value = null
    }

    // Prefer user's saved personal API models if available
    const candidates = chatModels.value
    if (candidates.length > 0) {
      if (selectedModelId.value && candidates.some((m) => m.id === selectedModelId.value)) {
        return
      }
      const preferred = activeProvider.value?.defaultChatModel
      if (preferred && candidates.some((m) => m.id === preferred)) {
        selectedModelId.value = preferred
        return
      }
      selectedModelId.value = candidates[0]?.id ?? ''
      return
    }

    // Fallback to built-in free default provider (SiliconFlow DeepSeek / Zhipu)
    if (primaryFreeDefault.value) {
      selectedFreeProviderCode.value = primaryFreeDefault.value.providerCode
      selectedModelId.value = primaryFreeDefault.value.model.id
      return
    }

    selectedModelId.value = ''
  }

  const loadDefaultFreeProviders = async (): Promise<void> => {
    try {
      defaultFreeProviders.value = await fetchDefaultFreeProviders()
    } catch {
      defaultFreeProviders.value = []
    } finally {
      syncSelectedModel()
    }
  }

  const openSettingsModal = (mode: 'chat' | 'image' = 'chat'): void => {
    if (!authStore.isAuthenticated) {
      authStore.openModal('login')
      return
    }
    settingsModalMode.value = mode
    settingsModalOpen.value = true
    if (providers.value.length === 0) {
      void loadProviders()
    }
  }

  const closeSettingsModal = (): void => {
    settingsModalOpen.value = false
  }

  const loadProviders = async (): Promise<void> => {
    if (!authStore.isAuthenticated) {
      providers.value = []
      syncSelectedModel()
      return
    }
    loading.value = true
    try {
      providers.value = await fetchApiProviders()
      if (providers.value.length > 0) {
        selectedFreeProviderCode.value = null
      }
      syncSelectedModel()
    } catch {
      providers.value = []
    } finally {
      loading.value = false
    }
  }

  const clearSavedProviders = (): void => {
    providers.value = []
    selectedModelId.value = ''
    selectedFreeProviderCode.value = null
    syncSelectedModel()
  }

  const saveProviderAndRefresh = async (payload: SaveApiProviderRequest): Promise<ApiProviderVO> => {
    const saved = await saveApiProvider(payload)
    providers.value = await fetchApiProviders()
    if (saved.active) {
      selectedFreeProviderCode.value = null
      if (saved.defaultChatModel) {
        selectedModelId.value = saved.defaultChatModel
      }
    }
    syncSelectedModel()
    return saved
  }

  const activateProviderById = async (id: number): Promise<void> => {
    const activated = await activateApiProvider(id)
    providers.value = await fetchApiProviders()
    selectedFreeProviderCode.value = null
    selectedModelId.value = activated.defaultChatModel || ''
    syncSelectedModel()
  }

  const removeProviderById = async (id: number): Promise<void> => {
    await deleteApiProvider(id)
    providers.value = await fetchApiProviders()
    selectedModelId.value = ''
    selectedFreeProviderCode.value = null
    syncSelectedModel()
  }

  const refreshSavedProviderModels = async (providerId: number): Promise<DiscoverModelsVO> => {
    const discovered = await discoverProviderModels({ providerId })
    providers.value = await fetchApiProviders()
    syncSelectedModel()
    return discovered
  }

  const saveGuestTempConfig = (cfg: GuestTempProvider): void => {
    guestConfig.value = cfg
    sessionStorage.setItem(GUEST_PROVIDER_KEY, JSON.stringify(cfg))
    selectedFreeProviderCode.value = null
    selectedModelId.value = cfg.defaultChatModel || cfg.models[0]?.id || ''
    syncSelectedModel()
  }

  const clearGuestTempConfig = (): void => {
    guestConfig.value = null
    sessionStorage.removeItem(GUEST_PROVIDER_KEY)
    selectedModelId.value = ''
    selectedFreeProviderCode.value = null
    syncSelectedModel()
  }

  const selectModel = (modelId: string): void => {
    if (!authStore.isAuthenticated) return
    selectedFreeProviderCode.value = null
    selectedModelId.value = modelId
  }

  const selectFreeModel = (providerCode: string, modelId: string): void => {
    if (!authStore.isAuthenticated && !isPrimaryDefaultModel(providerCode, modelId)) {
      return
    }
    selectedFreeProviderCode.value = providerCode
    selectedModelId.value = modelId
  }

  const setReasoningEffort = (effort: ReasoningEffort): void => {
    reasoningEffort.value = effort
    localStorage.setItem(EFFORT_STORAGE_KEY, effort)
  }

  syncSelectedModel()

  return {
    providers,
    defaultFreeProviders,
    guestConfig,
    loading,
    settingsModalOpen,
    settingsModalMode,
    selectedModelId,
    selectedFreeProviderCode,
    reasoningEffort,
    activeProvider,
    availableModels,
    chatModels,
    imageModels,
    hasFreeDefaults,
    primaryFreeDefault,
    isPrimaryDefaultModel,
    hasCustomApi,
    hasConfiguredApi,
    activeProviderLabel,
    selectedModel,
    selectedModelSupportsReasoning,
    loadDefaultFreeProviders,
    openSettingsModal,
    closeSettingsModal,
    loadProviders,
    clearSavedProviders,
    saveProviderAndRefresh,
    activateProviderById,
    removeProviderById,
    refreshSavedProviderModels,
    saveGuestTempConfig,
    clearGuestTempConfig,
    selectModel,
    selectFreeModel,
    setReasoningEffort,
    syncSelectedModel,
  }
})
