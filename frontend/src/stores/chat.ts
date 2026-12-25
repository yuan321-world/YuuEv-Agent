import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import {
  deleteChatSession,
  fetchChatSessions,
  fetchSessionMessages,
  updateChatSession,
  uploadChatAttachment,
  type ChatAttachmentVO,
  type ChatMessageVO,
  type ChatSessionVO,
} from '@/api/chat'
import type { ImageAspectRatio } from '@/api/images'
import { startSseStream, type SseStreamHandle } from '@/api/sse'
import { useAuthStore } from '@/stores/auth'
import { useProviderStore } from '@/stores/provider'
import type { SseImagePayload, SseSourceItem } from '@/types/api'

export interface UiChatMessage {
  key: string
  id?: number
  role: 'user' | 'assistant'
  content: string
  reasoningContent: string
  attachments: ChatAttachmentVO[]
  sources: SseSourceItem[]
  images: SseImagePayload[]
  streaming?: boolean
  stopped?: boolean
  error?: string
  cotExpanded: boolean
  promptTokens?: number
  completionTokens?: number
}

function makeKey(prefix: string): string {
  return `${prefix}_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`
}

export const useChatStore = defineStore('chat', () => {
  const authStore = useAuthStore()
  const providerStore = useProviderStore()

  const sessions = ref<ChatSessionVO[]>([])
  const sessionsLoading = ref(false)
  const searchQuery = ref('')

  const activeSessionId = ref<number | null>(null)
  const messages = ref<UiChatMessage[]>([])
  const messagesLoading = ref(false)

  const streaming = ref(false)
  const streamingStatusText = ref<string | null>(null)
  const temporaryMode = ref(false)
  const enableWebSearch = ref(false)
  const enableImageGen = ref(false)
  const imageAspectRatio = ref<ImageAspectRatio>('1:1')
  const selectedSkillCodes = ref<string[]>([])
  const guestRemaining = ref<number | null>(null)
  const pendingAttachments = ref<ChatAttachmentVO[]>([])
  const uploadingAttachment = ref(false)
  const chatError = ref<string | null>(null)

  let activeHandle: SseStreamHandle | null = null

  const activeSession = computed<ChatSessionVO | null>(() => {
    if (activeSessionId.value === null) return null
    return sessions.value.find((s) => s.id === activeSessionId.value) ?? null
  })

  const loadSessions = async (query?: string): Promise<void> => {
    if (!authStore.isAuthenticated) {
      sessions.value = []
      return
    }
    const q = query !== undefined ? query : searchQuery.value
    sessionsLoading.value = true
    try {
      sessions.value = await fetchChatSessions(q)
    } catch {
      // Keep previous list on transient failure
    } finally {
      sessionsLoading.value = false
    }
  }

  const selectSession = async (sessionId: number): Promise<void> => {
    if (streaming.value) {
      await stopStreaming()
    }
    temporaryMode.value = false
    activeSessionId.value = sessionId
    chatError.value = null
    messagesLoading.value = true
    try {
      const rows = await fetchSessionMessages(sessionId)
      messages.value = rows.map(toUiMessage)
      const sessionMeta = sessions.value.find((s) => s.id === sessionId)
      if (sessionMeta?.reasoningEffort) {
        providerStore.setReasoningEffort(sessionMeta.reasoningEffort)
      }
    } catch (err: unknown) {
      chatError.value = err instanceof Error ? err.message : '加载历史消息失败'
    } finally {
      messagesLoading.value = false
    }
  }

  const startNewChat = async (asTemporary = false): Promise<void> => {
    if (streaming.value) {
      await stopStreaming()
    }
    activeSessionId.value = null
    temporaryMode.value = asTemporary
    messages.value = []
    pendingAttachments.value = []
    chatError.value = null
  }

  const toggleTemporaryMode = async (): Promise<void> => {
    if (streaming.value) return
    if (!temporaryMode.value) {
      activeSessionId.value = null
      messages.value = []
      temporaryMode.value = true
    } else {
      temporaryMode.value = false
      messages.value = []
    }
    chatError.value = null
  }

  const renameSession = async (id: number, title: string): Promise<void> => {
    const trimmed = title.trim()
    if (!trimmed) return
    const updated = await updateChatSession(id, { title: trimmed })
    const idx = sessions.value.findIndex((s) => s.id === id)
    if (idx !== -1) {
      sessions.value[idx] = updated
    }
  }

  const togglePinSession = async (id: number): Promise<void> => {
    const target = sessions.value.find((s) => s.id === id)
    if (!target) return
    await updateChatSession(id, { pinned: !target.pinned })
    await loadSessions()
  }

  const removeSession = async (id: number): Promise<void> => {
    await deleteChatSession(id)
    sessions.value = sessions.value.filter((s) => s.id !== id)
    if (activeSessionId.value === id) {
      activeSessionId.value = null
      messages.value = []
    }
  }

  const addAttachmentFile = async (file: File): Promise<void> => {
    chatError.value = null
    if (!authStore.isAuthenticated) {
      chatError.value = '粘贴或上传文档/图片附件请先登录账号'
      return
    }
    uploadingAttachment.value = true
    try {
      const uploaded = await uploadChatAttachment(file)
      const isImg = Boolean(
        uploaded.isImage || uploaded.image || file.type.startsWith('image/') || uploaded.mimeType?.startsWith('image/')
      )
      uploaded.isImage = isImg
      if (isImg) {
        uploaded.previewUrl = URL.createObjectURL(file)
      }
      pendingAttachments.value.push(uploaded)
    } catch (err: unknown) {
      chatError.value = err instanceof Error ? err.message : '附件上传失败'
    } finally {
      uploadingAttachment.value = false
    }
  }

  const removePendingAttachment = (fileId: string): void => {
    pendingAttachments.value = pendingAttachments.value.filter((a) => a.fileId !== fileId)
  }

  const toggleCot = (msgKey: string): void => {
    const target = messages.value.find((m) => m.key === msgKey)
    if (target) {
      target.cotExpanded = !target.cotExpanded
    }
  }

  const toggleSkillCode = (code: string): void => {
    if (selectedSkillCodes.value.includes(code)) {
      selectedSkillCodes.value = selectedSkillCodes.value.filter((c) => c !== code)
    } else {
      selectedSkillCodes.value = [...selectedSkillCodes.value, code]
    }
  }

  const activateSkill = (code: string): void => {
    if (!selectedSkillCodes.value.includes(code)) {
      selectedSkillCodes.value = [...selectedSkillCodes.value, code]
    }
  }

  const removeSkillCode = (code: string): void => {
    selectedSkillCodes.value = selectedSkillCodes.value.filter((c) => c !== code)
  }

  const sendMessage = async (
    rawContent: string,
    truncateFromMessageId?: number,
    onAccepted?: () => void
  ): Promise<boolean> => {
    const trimmed = rawContent.trim()
    const hasPending = pendingAttachments.value.length > 0
    if (!trimmed && !hasPending) return false
    const hasPendingImage = pendingAttachments.value.some(
      (a) => a.isImage || a.image || a.mimeType?.startsWith('image/')
    )
    const content = trimmed || (hasPendingImage ? '请查看并分析这张图片' : '请分析上传的附件内容')
    chatError.value = null

    if (!enableImageGen.value && !providerStore.hasConfiguredApi) {
      providerStore.openSettingsModal()
      return false
    }

    if (enableImageGen.value && !authStore.isAuthenticated) {
      chatError.value = '对话生图与图片画廊同步请先登录账号'
      authStore.openModal('login')
      return false
    }

    // Prevent doomed 400 error when sending an image to a non-vision model; keep user's draft & image intact
    if (!enableImageGen.value && hasPendingImage && !providerStore.selectedModel?.supportsVision) {
      const currentName = providerStore.selectedModel?.id || '当前模型'
      chatError.value = `当前模型（${currentName}）不支持识图，请先点击输入框上方按钮切换至带「视觉」标签的模型（如 glm-4.1v-thinking-flash）后再发送`
      return false
    }

    onAccepted?.()

    // If AI is currently streaming, gracefully stop it first (persisting partial output) before sending the new turn
    if (streaming.value) {
      await stopStreaming()
    }

    const attachmentsToSend = [...pendingAttachments.value]
    pendingAttachments.value = []

    // Capture history before appending optimistic messages (for guest or temporary chat)
    const localHistory = messages.value
      .filter((m) => !m.error && m.content.trim().length > 0)
      .slice(-20)
      .map((m) => ({ role: m.role, content: m.content }))

    const userMsg: UiChatMessage = {
      key: makeKey('u'),
      role: 'user',
      content,
      reasoningContent: '',
      attachments: attachmentsToSend,
      sources: [],
      images: [],
      cotExpanded: false,
    }
    const assistantMsg: UiChatMessage = {
      key: makeKey('a'),
      role: 'assistant',
      content: '',
      reasoningContent: '',
      attachments: [],
      sources: [],
      images: [],
      streaming: true,
      cotExpanded: true,
    }
    messages.value.push(userMsg, assistantMsg)

    const requestId = `req_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 10)}`
    const payload: Record<string, unknown> = {
      requestId,
      content,
      modelId: providerStore.selectedModelId || undefined,
      reasoningEffort: providerStore.selectedModelSupportsReasoning
        ? providerStore.reasoningEffort
        : 'none',
      temporary: temporaryMode.value,
      attachmentIds: attachmentsToSend.map((a) => a.fileId),
      enableWebSearch: enableWebSearch.value,
      enableImageGen: enableImageGen.value,
      imageAspectRatio: imageAspectRatio.value,
      skillCodes: selectedSkillCodes.value,
    }

    if (authStore.isAuthenticated && !temporaryMode.value && activeSessionId.value !== null) {
      payload.sessionId = activeSessionId.value
      if (truncateFromMessageId !== undefined) {
        payload.truncateFromMessageId = truncateFromMessageId
      }
    } else if (localHistory.length > 0) {
      payload.history = localHistory
    }

    if (providerStore.selectedFreeProviderCode) {
      payload.freeProviderCode = providerStore.selectedFreeProviderCode
    }

    streaming.value = true
    streamingStatusText.value = '正在连接模型...'

    const targetUser = messages.value[messages.value.length - 2]
    const targetAssistant = messages.value[messages.value.length - 1]
    if (!targetAssistant) return false

    const handle = startSseStream('/api/chat/stream', payload, {
      onStatus: (statusPayload) => {
        streamingStatusText.value = statusPayload.text || null
        if (targetUser && statusPayload.userMessageId && !targetUser.id) {
          targetUser.id = statusPayload.userMessageId
        }
        if (
          authStore.isAuthenticated &&
          !temporaryMode.value &&
          statusPayload.sessionId &&
          activeSessionId.value !== statusPayload.sessionId
        ) {
          activeSessionId.value = statusPayload.sessionId
          void loadSessions()
        }
      },
      onCot: (delta) => {
        streamingStatusText.value = '深度思考中...'
        targetAssistant.reasoningContent += delta.delta
      },
      onToken: (delta) => {
        streamingStatusText.value = null
        targetAssistant.content += delta.delta
      },
      onSources: (sourceItems) => {
        if (Array.isArray(sourceItems) && sourceItems.length > 0) {
          targetAssistant.sources = sourceItems
        }
      },
      onImage: (imgPayload) => {
        streamingStatusText.value = null
        targetAssistant.images = [...targetAssistant.images, imgPayload]
      },
      onDone: (donePayload) => {
        targetAssistant.streaming = false
        targetAssistant.stopped = Boolean(donePayload.stopped)
        if (donePayload.messageId) {
          targetAssistant.id = donePayload.messageId
        }
        if (donePayload.usage) {
          targetAssistant.promptTokens = donePayload.usage.promptTokens
          targetAssistant.completionTokens = donePayload.usage.completionTokens
          const deltaTok =
            (donePayload.usage.promptTokens || 0) + (donePayload.usage.completionTokens || 0)
          if (authStore.user && deltaTok > 0) {
            authStore.user = {
              ...authStore.user,
              totalTokens: (authStore.user.totalTokens || 0) + deltaTok,
            }
          }
        }
        if (typeof donePayload.guestRemaining === 'number') {
          guestRemaining.value = donePayload.guestRemaining
        }
        // Collapse CoT nicely once final answer is done so reading is clean
        if (targetAssistant.reasoningContent && targetAssistant.content) {
          targetAssistant.cotExpanded = false
        }
        if (authStore.isAuthenticated && !temporaryMode.value) {
          if (donePayload.sessionId) {
            activeSessionId.value = donePayload.sessionId
          }
          void loadSessions()
        }
      },
      onError: (err) => {
        targetAssistant.streaming = false
        targetAssistant.error = err.message
        chatError.value = err.message
      },
    })

    activeHandle = handle
    await handle.finished
    targetAssistant.streaming = false
    // Guard against clobbering a newer stream that interrupted this one
    if (activeHandle === handle) {
      streaming.value = false
      streamingStatusText.value = null
      activeHandle = null
    }
    return true
  }

  const stopStreaming = async (): Promise<void> => {
    const handle = activeHandle
    if (!handle) {
      streaming.value = false
      streamingStatusText.value = null
      return
    }
    activeHandle = null
    const last = messages.value[messages.value.length - 1]
    if (last && last.role === 'assistant') {
      last.streaming = false
      last.stopped = true
    }
    streaming.value = false
    streamingStatusText.value = null
    await handle.stop()
    await handle.finished
  }

  const editAndResend = async (msgKey: string, nextContent: string): Promise<void> => {
    const trimmed = nextContent.trim()
    if (!trimmed) return
    if (streaming.value) {
      await stopStreaming()
    }
    const idx = messages.value.findIndex((m) => m.key === msgKey && m.role === 'user')
    if (idx === -1) return
    const targetMsg = messages.value[idx]
    const truncateId = targetMsg?.id

    messages.value = messages.value.slice(0, idx)
    await sendMessage(trimmed, truncateId)
  }

  const regenerateLast = async (): Promise<void> => {
    if (streaming.value || messages.value.length === 0) return
    let lastUserIdx = -1
    for (let i = messages.value.length - 1; i >= 0; i--) {
      if (messages.value[i]?.role === 'user') {
        lastUserIdx = i
        break
      }
    }
    if (lastUserIdx === -1) return
    const targetUser = messages.value[lastUserIdx]
    const lastUserContent = targetUser?.content ?? ''
    if (!lastUserContent) return

    messages.value = messages.value.slice(0, lastUserIdx)
    await sendMessage(lastUserContent, targetUser?.id)
  }

  const resetForLogout = (): void => {
    if (activeHandle) {
      void activeHandle.stop()
      activeHandle = null
    }
    sessions.value = []
    activeSessionId.value = null
    messages.value = []
    pendingAttachments.value = []
    streaming.value = false
    streamingStatusText.value = null
    chatError.value = null
  }

  return {
    sessions,
    sessionsLoading,
    searchQuery,
    activeSessionId,
    activeSession,
    messages,
    messagesLoading,
    streaming,
    streamingStatusText,
    temporaryMode,
    enableWebSearch,
    enableImageGen,
    imageAspectRatio,
    selectedSkillCodes,
    guestRemaining,
    pendingAttachments,
    uploadingAttachment,
    chatError,
    loadSessions,
    selectSession,
    startNewChat,
    toggleTemporaryMode,
    renameSession,
    togglePinSession,
    removeSession,
    addAttachmentFile,
    removePendingAttachment,
    toggleCot,
    toggleSkillCode,
    activateSkill,
    removeSkillCode,
    sendMessage,
    stopStreaming,
    editAndResend,
    regenerateLast,
    resetForLogout,
  }
})

function toUiMessage(row: ChatMessageVO): UiChatMessage {
  return {
    key: `db_${row.id}`,
    id: row.id,
    role: row.role,
    content: row.content,
    reasoningContent: row.reasoningContent ?? '',
    attachments: row.attachments ?? [],
    sources: row.sources ?? [],
    images: (row.images ?? []).map((img) => ({
      imageId: img.id,
      url: img.url,
      model: img.modelId,
      ratio: img.aspectRatio,
      prompt: img.prompt,
    })),
    cotExpanded: false,
    promptTokens: row.promptTokens,
    completionTokens: row.completionTokens,
  }
}
