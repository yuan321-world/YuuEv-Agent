import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import {
  createExtensionApi,
  deleteExtensionApi,
  fetchExtensions,
  toggleExtensionApi,
  updateExtensionApi,
  type ExtensionVO,
  type SaveExtensionRequest,
} from '@/api/extensions'

export const useExtensionStore = defineStore('extensions', () => {
  const items = ref<ExtensionVO[]>([])
  const loading = ref(false)
  const loadedOnce = ref(false)
  const error = ref<string | null>(null)
  const preferenceModalOpen = ref(false)

  const plugins = computed(() => items.value.filter((i) => i.itemType === 'PLUGIN'))
  const mcpServers = computed(() => items.value.filter((i) => i.itemType === 'MCP'))
  const skills = computed(() => items.value.filter((i) => i.itemType === 'SKILL'))
  const enabledSkills = computed(() => skills.value.filter((s) => s.enabled))

  const isPluginEnabled = (code: string): boolean => {
    const found = plugins.value.find((p) => p.code === code)
    return found ? found.enabled : true
  }

  const loadExtensions = async (): Promise<void> => {
    loading.value = true
    error.value = null
    try {
      items.value = await fetchExtensions()
      loadedOnce.value = true
    } catch (err: unknown) {
      error.value = err instanceof Error ? err.message : '加载插件与技能列表失败'
    } finally {
      loading.value = false
    }
  }

  const ensureLoaded = async (): Promise<void> => {
    if (!loadedOnce.value && !loading.value) {
      await loadExtensions()
    }
  }

  const toggleItem = async (id: number, enabled?: boolean): Promise<ExtensionVO> => {
    const updated = await toggleExtensionApi(id, enabled)
    const idx = items.value.findIndex((i) => i.id === id)
    if (idx !== -1) {
      items.value[idx] = updated
    }
    return updated
  }

  const saveItem = async (payload: SaveExtensionRequest, id?: number): Promise<ExtensionVO> => {
    const saved =
      id !== undefined ? await updateExtensionApi(id, payload) : await createExtensionApi(payload)
    await loadExtensions()
    return saved
  }

  const removeItem = async (id: number): Promise<void> => {
    await deleteExtensionApi(id)
    items.value = items.value.filter((i) => i.id !== id)
  }

  const openPreferenceModal = (): void => {
    preferenceModalOpen.value = true
  }

  const closePreferenceModal = (): void => {
    preferenceModalOpen.value = false
  }

  return {
    items,
    loading,
    loadedOnce,
    error,
    preferenceModalOpen,
    plugins,
    mcpServers,
    skills,
    enabledSkills,
    isPluginEnabled,
    loadExtensions,
    ensureLoaded,
    toggleItem,
    saveItem,
    removeItem,
    openPreferenceModal,
    closePreferenceModal,
  }
})
