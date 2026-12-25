import { acceptHMRUpdate, defineStore } from 'pinia'
import { ref } from 'vue'

const PET_ENABLED_STORAGE_KEY = 'yuuev-pet-enabled-v1'

function loadInitialPetEnabled(): boolean {
  try {
    const raw = localStorage.getItem(PET_ENABLED_STORAGE_KEY)
    if (raw === 'false') return false
    return true
  } catch {
    return true
  }
}

export const usePetStore = defineStore('pet', () => {
  const enabled = ref<boolean>(loadInitialPetEnabled())

  const setEnabled = (next: boolean): void => {
    enabled.value = next
    try {
      localStorage.setItem(PET_ENABLED_STORAGE_KEY, next ? 'true' : 'false')
    } catch {
      // Ignore storage quota errors
    }
  }

  const toggleEnabled = (): void => {
    setEnabled(!enabled.value)
  }

  return {
    enabled,
    setEnabled,
    toggleEnabled,
  }
})

if (import.meta.hot) {
  import.meta.hot.accept(acceptHMRUpdate(usePetStore, import.meta.hot))
}
