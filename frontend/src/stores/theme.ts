import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import type { ThemeMode } from '@/types/api'

const THEME_STORAGE_KEY = 'yuuev-theme'

export const useThemeStore = defineStore('theme', () => {
  const saved = localStorage.getItem(THEME_STORAGE_KEY) as ThemeMode | null
  const mode = ref<ThemeMode>(
    saved === 'light' || saved === 'dark' || saved === 'system' ? saved : 'system'
  )
  const systemPrefersDark = ref<boolean>(
    typeof window !== 'undefined' &&
      window.matchMedia('(prefers-color-scheme: dark)').matches
  )

  const resolvedTheme = computed<'light' | 'dark'>(() => {
    if (mode.value === 'system') {
      return systemPrefersDark.value ? 'dark' : 'light'
    }
    return mode.value
  })

  const applyDomClass = (): void => {
    document.documentElement.classList.toggle('dark', resolvedTheme.value === 'dark')
  }

  const setMode = (nextMode: ThemeMode): void => {
    mode.value = nextMode
    localStorage.setItem(THEME_STORAGE_KEY, nextMode)
    applyDomClass()
  }

  const toggleLightDark = (): void => {
    setMode(resolvedTheme.value === 'dark' ? 'light' : 'dark')
  }

  const initThemeListener = (): void => {
    applyDomClass()
    const media = window.matchMedia('(prefers-color-scheme: dark)')
    media.addEventListener('change', (event) => {
      systemPrefersDark.value = event.matches
      if (mode.value === 'system') {
        applyDomClass()
      }
    })
  }

  return {
    mode,
    resolvedTheme,
    setMode,
    toggleLightDark,
    initThemeListener,
  }
})
