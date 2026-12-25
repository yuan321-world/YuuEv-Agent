import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import {
  fetchUserProfile,
  logoutAccount,
  refreshAuthToken,
  updateUserProfile,
  type AuthTokenVO,
  type UserProfileVO,
} from '@/api/auth'
import { getAccessToken, setAccessToken } from '@/api/http'
import { useThemeStore } from '@/stores/theme'
import type { ThemeMode } from '@/types/api'

export type AuthModalTab = 'login' | 'register' | 'reset'

export const useAuthStore = defineStore('auth', () => {
  const accessToken = ref<string | null>(getAccessToken())
  const user = ref<UserProfileVO | null>(null)
  const bootstrapping = ref(false)
  const modalOpen = ref(false)
  const modalTab = ref<AuthModalTab>('login')
  const usageModalOpen = ref(false)
  const oauthNotice = ref<string | null>(null)

  const isAuthenticated = computed(() => Boolean(accessToken.value && user.value))

  const openModal = (tab: AuthModalTab = 'login'): void => {
    modalTab.value = tab
    modalOpen.value = true
  }

  const closeModal = (): void => {
    modalOpen.value = false
  }

  const openUsageModal = (): void => {
    usageModalOpen.value = true
  }

  const closeUsageModal = (): void => {
    usageModalOpen.value = false
  }

  const applyAuthToken = (payload: AuthTokenVO): void => {
    accessToken.value = payload.accessToken
    user.value = payload.user
    setAccessToken(payload.accessToken)
    if (payload.user.themeMode) {
      const themeStore = useThemeStore()
      themeStore.setMode(payload.user.themeMode)
    }
  }

  const clearSession = (): void => {
    accessToken.value = null
    user.value = null
    usageModalOpen.value = false
    setAccessToken(null)
  }

  const bootstrapSession = async (): Promise<void> => {
    bootstrapping.value = true
    try {
      const params = new URLSearchParams(window.location.search)
      const oauthResult = params.get('oauth')
      if (oauthResult) {
        if (oauthResult === 'github_error') {
          oauthNotice.value = 'GitHub 授权登录未完成，请重试或使用账号密码登录'
        }
        params.delete('oauth')
        params.delete('reason')
        const nextQuery = params.toString()
        const cleanUrl = window.location.pathname + (nextQuery ? `?${nextQuery}` : '')
        window.history.replaceState({}, '', cleanUrl)
      }

      if (accessToken.value) {
        try {
          const profile = await fetchUserProfile()
          accessToken.value = getAccessToken()
          user.value = profile
          if (profile.themeMode) {
            useThemeStore().setMode(profile.themeMode)
          }
          return
        } catch {
          clearSession()
        }
      }

      // Attempt silent refresh via 7-day HttpOnly cookie
      try {
        const refreshed = await refreshAuthToken()
        applyAuthToken(refreshed)
      } catch {
        clearSession()
      }
    } finally {
      bootstrapping.value = false
    }
  }

  const logout = async (): Promise<void> => {
    try {
      await logoutAccount()
    } catch {
      // Clear client state even if network request fails
    } finally {
      clearSession()
    }
  }

  const syncThemeMode = async (mode: ThemeMode): Promise<void> => {
    if (!isAuthenticated.value) return
    try {
      const updated = await updateUserProfile({ themeMode: mode })
      user.value = updated
    } catch {
      // Keep local theme active even if remote sync temporarily fails
    }
  }

  return {
    accessToken,
    user,
    bootstrapping,
    modalOpen,
    modalTab,
    usageModalOpen,
    oauthNotice,
    isAuthenticated,
    openModal,
    closeModal,
    openUsageModal,
    closeUsageModal,
    applyAuthToken,
    clearSession,
    bootstrapSession,
    logout,
    syncThemeMode,
  }
})
