<script setup lang="ts">
import { onMounted, watch } from 'vue'
import AuthModal from '@/components/auth/AuthModal.vue'
import ArchivedChatsModal from '@/components/chat/ArchivedChatsModal.vue'
import DeleteSessionModal from '@/components/chat/DeleteSessionModal.vue'
import ApiSettingsModal from '@/components/settings/ApiSettingsModal.vue'
import PreferenceMemoryModal from '@/components/settings/PreferenceMemoryModal.vue'
import UsageStatsModal from '@/components/settings/UsageStatsModal.vue'
import WorkspaceShell from '@/layouts/WorkspaceShell.vue'
import { useAuthStore } from '@/stores/auth'
import { useChatStore } from '@/stores/chat'
import { useExtensionStore } from '@/stores/extensions'
import { useProviderStore } from '@/stores/provider'
import { useThemeStore } from '@/stores/theme'

const themeStore = useThemeStore()
const authStore = useAuthStore()
const providerStore = useProviderStore()
const chatStore = useChatStore()
const extensionStore = useExtensionStore()

watch(
  () => authStore.isAuthenticated,
  (authenticated) => {
    if (authenticated) {
      void providerStore.loadProviders()
      void chatStore.loadSessions()
      void extensionStore.loadExtensions()
    } else {
      providerStore.clearSavedProviders()
      chatStore.resetForLogout()
      void extensionStore.loadExtensions()
    }
  }
)

onMounted(() => {
  themeStore.initThemeListener()
  void providerStore.loadDefaultFreeProviders()
  void authStore.bootstrapSession()
  void extensionStore.ensureLoaded()
})
</script>

<template>
  <WorkspaceShell>
    <RouterView />
  </WorkspaceShell>
  <AuthModal />
  <ApiSettingsModal />
  <PreferenceMemoryModal />
  <UsageStatsModal />
  <ArchivedChatsModal />
  <DeleteSessionModal />
</template>
