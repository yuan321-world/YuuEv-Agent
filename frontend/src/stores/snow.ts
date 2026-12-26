import { acceptHMRUpdate, defineStore } from 'pinia'
import { ref } from 'vue'

const SNOW_ENABLED_STORAGE_KEY = 'yuuev-snow-enabled-v1'

function loadInitialSnowEnabled(): boolean {
  try {
    const raw = localStorage.getItem(SNOW_ENABLED_STORAGE_KEY)
    if (raw === 'false') return false
    return true
  } catch {
    return true
  }
}

export type YuuSnowEventKind = 'dusted' | 'swept' | 'frosted'

export const useSnowStore = defineStore('snow', () => {
  const enabled = ref<boolean>(loadInitialSnowEnabled())
  const yuuSnowEvent = ref<{ seq: number; kind: YuuSnowEventKind }>({
    seq: 0,
    kind: 'dusted',
  })

  let lastDustedTs = 0
  let lastSweptTs = 0
  let lastFrostedTs = 0

  const setEnabled = (next: boolean): void => {
    enabled.value = next
    try {
      localStorage.setItem(SNOW_ENABLED_STORAGE_KEY, next ? 'true' : 'false')
    } catch {
      // Ignore storage quota errors
    }
  }

  const toggleEnabled = (): void => {
    setEnabled(!enabled.value)
  }

  const notifyYuuSnow = (kind: YuuSnowEventKind): void => {
    if (!enabled.value) return
    const now = Date.now()
    if (kind === 'dusted') {
      if (now - lastDustedTs < 55_000) return
      lastDustedTs = now
    } else if (kind === 'frosted') {
      if (now - lastFrostedTs < 180_000) return
      lastFrostedTs = now
    } else {
      if (now - lastSweptTs < 10_000) return
      lastSweptTs = now
    }
    yuuSnowEvent.value = {
      seq: yuuSnowEvent.value.seq + 1,
      kind,
    }
  }

  return {
    enabled,
    yuuSnowEvent,
    setEnabled,
    toggleEnabled,
    notifyYuuSnow,
  }
})

if (import.meta.hot) {
  import.meta.hot.accept(acceptHMRUpdate(useSnowStore, import.meta.hot))
}
