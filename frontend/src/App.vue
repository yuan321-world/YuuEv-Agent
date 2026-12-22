<script setup lang="ts">
import { onMounted, watch } from 'vue'
import AuthModal from '@/components/auth/AuthModal.vue'
import ApiSettingsModal from '@/components/settings/ApiSettingsModal.vue'
import WorkspaceShell from '@/layouts/WorkspaceShell.vue'
import { useAuthStore } from '@/stores/auth'
import { useChatStore } from '@/stores/chat'
import { useProviderStore } from '@/stores/provider'
import { useThemeStore } from '@/stores/theme'

const themeStore = useThemeStore()
const authStore = useAuthStore()
const providerStore = useProviderStore()
const chatStore = useChatStore()

watch(
  () => authStore.isAuthenticated,
  (authenticated) => {
    if (authenticated) {
      void providerStore.loadProviders()
      void chatStore.loadSessions()
    } else {
      providerStore.clearSavedProviders()
      chatStore.resetForLogout()
    }
  }
)

onMounted(() => {
  themeStore.initThemeListener()
  void providerStore.loadDefaultFreeProviders()
  void authStore.bootstrapSession()
})
</script>

<template>
  <WorkspaceShell>
    <RouterView />
  </WorkspaceShell>
  <AuthModal />
  <ApiSettingsModal />
</template>
