import { acceptHMRUpdate, defineStore } from 'pinia'
import { computed, ref } from 'vue'
import {
  compressChatSession,
  deleteChatSession,
  fetchChatSessions,
  fetchSessionMessages,
  updateChatSession,
  uploadChatAttachment,
  type ChatAttachmentVO,
  type ChatMessageVO,
  type ChatSessionVO,
  type ContextCompressVO,
} from '@/api/chat'
import {
  fetchImageModels,
  type ImageAspectRatio,
  type ImageModelOptionVO,
} from '@/api/images'
import { startSseStream, type SseStreamHandle } from '@/api/sse'
import { useAuthStore } from '@/stores/auth'
import { useProviderStore } from '@/stores/provider'
import type { SseBrowserFramePayload, SseImagePayload, SseSourceItem } from '@/types/api'

export interface UiChatMessage {
  key: string
  id?: number
  role: 'user' | 'assistant'
  content: string
  reasoningContent: string
  attachments: ChatAttachmentVO[]
  sources: SseSourceItem[]
  images: SseImagePayload[]
  browserFrames?: SseBrowserFramePayload[]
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

  const archivedSessions = ref<ChatSessionVO[]>([])
  const archivedLoading = ref(false)
  const archivedModalOpen = ref(false)
  const pendingDeleteSession = ref<ChatSessionVO | null>(null)

  const activeSessionId = ref<number | null>(null)
  const messages = ref<UiChatMessage[]>([])
  const messagesLoading = ref(false)

  const streaming = ref(false)
  const streamingStatusText = ref<string | null>(null)
  const temporaryMode = ref(false)
  const enableWebSearch = ref(false)
  const enableImageGen = ref(false)
  const enableBrowserUse = ref(false)
  const activeBrowserMessageKey = ref<string | null>(null)
  const imageAspectRatio = ref<ImageAspectRatio>('1:1')
  const availableImageModels = ref<ImageModelOptionVO[]>([])
  const selectedImageModelKey = ref<string>('')
  const selectedSkillCodes = ref<string[]>([])
  const guestRemaining = ref<number | null>(null)
  const pendingAttachments = ref<ChatAttachmentVO[]>([])
  const uploadingAttachment = ref(false)
  const compressingContext = ref(false)
  const chatError = ref<string | null>(null)

  let activeHandle: SseStreamHandle | null = null

  const activeSession = computed<ChatSessionVO | null>(() => {
    if (activeSessionId.value === null) return null
    return (
      sessions.value.find((s) => s.id === activeSessionId.value) ??
      archivedSessions.value.find((s) => s.id === activeSessionId.value) ??
      null
    )
  })

  const imageModelOptionKey = (m: ImageModelOptionVO): string => {
    if (m.providerId != null) {
      return `provider:${m.providerId}:${m.id}`
    }
    return `free:${m.freeProviderCode ?? 'zhipu'}:${m.id}`
  }

  const selectedImageModel = computed<ImageModelOptionVO | null>(() => {
    if (availableImageModels.value.length === 0) return null
    if (!selectedImageModelKey.value) {
      return (
        availableImageModels.value.find((m) => Boolean(m.freeProviderCode || m.isFree)) ??
        availableImageModels.value[0] ??
        null
      )
    }
    return (
      availableImageModels.value.find(
        (m) => imageModelOptionKey(m) === selectedImageModelKey.value
      ) ??
      availableImageModels.value[0] ??
      null
    )
  })

  const loadAvailableImageModels = async (): Promise<void> => {
    if (!authStore.isAuthenticated) {
      availableImageModels.value = []
      selectedImageModelKey.value = ''
      return
    }
    try {
      const list = await fetchImageModels()
      availableImageModels.value = list
      const stillValid = list.some((m) => imageModelOptionKey(m) === selectedImageModelKey.value)
      if (!stillValid && list.length > 0) {
        // Default to built-in free cogview-3-flash when available so chat image gen works immediately
        const preferred =
          list.find((m) => Boolean(m.freeProviderCode || m.isFree)) ?? list[0]
        if (preferred) {
          selectedImageModelKey.value = imageModelOptionKey(preferred)
        }
      }
    } catch {
      // Keep previous list on transient failure
    }
  }

  const loadSessions = async (query?: string): Promise<void> => {
    if (!authStore.isAuthenticated) {
      sessions.value = []
      return
    }
    const q = query !== undefined ? query : searchQuery.value
    sessionsLoading.value = true
    try {
      sessions.value = await fetchChatSessions(q, false)
    } catch {
      // Keep previous list on transient failure
    } finally {
      sessionsLoading.value = false
    }
  }

  const loadArchivedSessions = async (query?: string): Promise<void> => {
    if (!authStore.isAuthenticated) {
      archivedSessions.value = []
      return
    }
    archivedLoading.value = true
    try {
      archivedSessions.value = await fetchChatSessions(query, true)
    } catch {
      // Keep previous list on transient failure
    } finally {
      archivedLoading.value = false
    }
  }

  const openArchivedModal = (): void => {
    archivedModalOpen.value = true
  }

  const closeArchivedModal = (): void => {
    archivedModalOpen.value = false
  }

  const requestDeleteSession = (session: ChatSessionVO): void => {
    pendingDeleteSession.value = session
  }

  const cancelDeleteSession = (): void => {
    pendingDeleteSession.value = null
  }

  const selectSession = async (sessionId: number): Promise<void> => {
    if (streaming.value) {
      await stopStreaming()
    }
    temporaryMode.value = false
    activeBrowserMessageKey.value = null
    activeSessionId.value = sessionId
    chatError.value = null
    messagesLoading.value = true
    try {
      const rows = await fetchSessionMessages(sessionId)
      messages.value = rows.map(toUiMessage)
      const sessionMeta =
        sessions.value.find((s) => s.id === sessionId) ??
        archivedSessions.value.find((s) => s.id === sessionId)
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
    activeBrowserMessageKey.value = null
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

  const archiveSession = async (id: number): Promise<void> => {
    const updated = await updateChatSession(id, { archived: true })
    sessions.value = sessions.value.filter((s) => s.id !== id)
    archivedSessions.value = [
      updated,
      ...archivedSessions.value.filter((s) => s.id !== id),
    ]
    if (activeSessionId.value === id) {
      if (streaming.value) {
        await stopStreaming()
      }
      activeSessionId.value = null
      messages.value = []
      pendingAttachments.value = []
    }
  }

  const unarchiveSession = async (id: number): Promise<void> => {
    await updateChatSession(id, { archived: false })
    archivedSessions.value = archivedSessions.value.filter((s) => s.id !== id)
    await loadSessions()
  }

  const removeSession = async (id: number): Promise<void> => {
    await deleteChatSession(id)
    sessions.value = sessions.value.filter((s) => s.id !== id)
    archivedSessions.value = archivedSessions.value.filter((s) => s.id !== id)
    if (activeSessionId.value === id) {
      activeSessionId.value = null
      messages.value = []
    }
  }

  const confirmDeleteSession = async (): Promise<void> => {
    const target = pendingDeleteSession.value
    if (!target) return
    await removeSession(target.id)
    pendingDeleteSession.value = null
  }

  const compressActiveSession = async (focus?: string): Promise<ContextCompressVO | null> => {
    if (!authStore.isAuthenticated || temporaryMode.value || activeSessionId.value === null) {
      return null
    }
    if (compressingContext.value) return null
    compressingContext.value = true
    try {
      const res = await compressChatSession(activeSessionId.value, focus)
      const patchSession = (list: ChatSessionVO[]) => {
        const idx = list.findIndex((s) => s.id === res.sessionId)
        if (idx !== -1 && list[idx]) {
          list[idx] = {
            ...list[idx],
            contextSummary: res.contextSummary,
            summaryUntilMsgId: res.summaryUntilMsgId,
          }
        }
      }
      patchSession(sessions.value)
      patchSession(archivedSessions.value)
      return res
    } finally {
      compressingContext.value = false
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
      if (code === 'browser_operator' && authStore.isAuthenticated) {
        enableBrowserUse.value = true
        enableWebSearch.value = false
        enableImageGen.value = false
      }
    }
  }

  const activateSkill = (code: string): void => {
    if (!selectedSkillCodes.value.includes(code)) {
      selectedSkillCodes.value = [...selectedSkillCodes.value, code]
    }
    if (code === 'browser_operator' && authStore.isAuthenticated) {
      enableBrowserUse.value = true
      enableWebSearch.value = false
      enableImageGen.value = false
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

    if (enableBrowserUse.value && !authStore.isAuthenticated) {
      chatError.value = '浏览器自主操控模式请先登录账号'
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
      browserFrames: [],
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
      enableBrowserUse: enableBrowserUse.value,
      browserMaxSteps: 12,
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

    if (enableImageGen.value && selectedImageModel.value) {
      const imgOpt = selectedImageModel.value
      payload.imageModelId = imgOpt.id
      if (imgOpt.providerId != null) {
        payload.imageProviderId = imgOpt.providerId
      } else if (imgOpt.freeProviderCode) {
        payload.imageFreeProviderCode = imgOpt.freeProviderCode
      }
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
      onBrowserFrame: (frame) => {
        streamingStatusText.value = frame.actionText || '浏览器正在操作网页...'
        const list = targetAssistant.browserFrames ? [...targetAssistant.browserFrames] : []
        const prev = list[list.length - 1]
        if (prev && frame.action === 'finish' && prev.step === frame.step) {
          list[list.length - 1] = {
            ...frame,
            screenshot: frame.screenshot || prev.screenshot,
          }
        } else {
          list.push(frame)
        }
        targetAssistant.browserFrames = list
        activeBrowserMessageKey.value = targetAssistant.key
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
            if (donePayload.contextSummary !== undefined) {
              const sIdx = sessions.value.findIndex((s) => s.id === donePayload.sessionId)
              if (sIdx !== -1 && sessions.value[sIdx]) {
                sessions.value[sIdx] = {
                  ...sessions.value[sIdx],
                  contextSummary: donePayload.contextSummary ?? null,
                  summaryUntilMsgId:
                    donePayload.summaryUntilMsgId ?? sessions.value[sIdx].summaryUntilMsgId,
                }
              }
            }
            archivedSessions.value = archivedSessions.value.filter(
              (s) => s.id !== donePayload.sessionId
            )
          }
          void loadSessions()
          // Refresh once more shortly after reply so background auto-compression surfaces its inline boundary live
          const finishedSessionId = donePayload.sessionId ?? activeSessionId.value
          if (finishedSessionId !== null && messages.value.length >= 8) {
            window.setTimeout(() => {
              if (authStore.isAuthenticated && activeSessionId.value === finishedSessionId) {
                void loadSessions()
              }
            }, 3500)
          }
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

  const openBrowserDrawer = (msgKey: string): void => {
    activeBrowserMessageKey.value = msgKey
  }

  const closeBrowserDrawer = (): void => {
    activeBrowserMessageKey.value = null
  }

  const resetForLogout = (): void => {
    if (activeHandle) {
      void activeHandle.stop()
      activeHandle = null
    }
    sessions.value = []
    archivedSessions.value = []
    archivedModalOpen.value = false
    pendingDeleteSession.value = null
    activeSessionId.value = null
    activeBrowserMessageKey.value = null
    enableBrowserUse.value = false
    availableImageModels.value = []
    selectedImageModelKey.value = ''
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
    archivedSessions,
    archivedLoading,
    archivedModalOpen,
    pendingDeleteSession,
    activeSessionId,
    activeSession,
    messages,
    messagesLoading,
    streaming,
    streamingStatusText,
    temporaryMode,
    enableWebSearch,
    enableImageGen,
    enableBrowserUse,
    activeBrowserMessageKey,
    imageAspectRatio,
    availableImageModels,
    selectedImageModelKey,
    selectedImageModel,
    imageModelOptionKey,
    loadAvailableImageModels,
    selectedSkillCodes,
    guestRemaining,
    pendingAttachments,
    uploadingAttachment,
    compressingContext,
    chatError,
    loadSessions,
    loadArchivedSessions,
    openArchivedModal,
    closeArchivedModal,
    requestDeleteSession,
    cancelDeleteSession,
    confirmDeleteSession,
    compressActiveSession,
    selectSession,
    startNewChat,
    toggleTemporaryMode,
    renameSession,
    togglePinSession,
    archiveSession,
    unarchiveSession,
    removeSession,
    addAttachmentFile,
    removePendingAttachment,
    toggleCot,
    toggleSkillCode,
    activateSkill,
    removeSkillCode,
    sendMessage,
    stopStreaming,
    openBrowserDrawer,
    closeBrowserDrawer,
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

if (import.meta.hot) {
  import.meta.hot.accept(acceptHMRUpdate(useChatStore, import.meta.hot))
}
