<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch, type CSSProperties } from 'vue'
import BrowserLiveDrawer from '@/components/chat/BrowserLiveDrawer.vue'
import CodePreviewDrawer from '@/components/chat/CodePreviewDrawer.vue'
import ReasoningEffortControl from '@/components/chat/ReasoningEffortControl.vue'
import VoiceRecorderBar, { type VoiceRecorderState } from '@/components/chat/VoiceRecorderBar.vue'
import YuuEvOrb from '@/components/chat/YuuEvOrb.vue'
import ComposerFrostOverlay from '@/components/effects/ComposerFrostOverlay.vue'
import { useAuthStore } from '@/stores/auth'
import { useChatStore, type UiChatMessage } from '@/stores/chat'
import { useExtensionStore } from '@/stores/extensions'
import { useProviderStore } from '@/stores/provider'
import {
  buildArtifactFromCodeBlock,
  extractLatestRunnableArtifact,
  type CodePreviewArtifact,
  type RunnableCodeKind,
} from '@/utils/codePreview'
import { renderSafeMarkdown } from '@/utils/markdown'

const authStore = useAuthStore()
const providerStore = useProviderStore()
const chatStore = useChatStore()
const extensionStore = useExtensionStore()

const promptText = ref('')
const modelPickerOpen = ref(false)
const plusMenuOpen = ref(false)
const skillPickerOpen = ref(false)
const skillFilterQuery = ref('')
const slashMenuDismissed = ref(false)
const slashActiveIndex = ref(0)
const slashNotice = ref<string | null>(null)
const summaryExpanded = ref(false)
let slashNoticeTimer: number | null = null
const copiedMsgKey = ref<string | null>(null)
const editingMsgKey = ref<string | null>(null)
const editDraftText = ref('')
const lightboxImage = ref<{ src: string; name: string } | null>(null)
const activePreview = ref<CodePreviewArtifact | null>(null)
const previewWidthPx = ref(520)
const browserWidthPx = ref(540)
const messagesContainerRef = ref<HTMLElement | null>(null)
const fileInputRef = ref<HTMLInputElement | null>(null)
const autoScrollPinned = ref(true)
let lastScrollTop = 0
let programmaticScroll = false

const composerFocused = ref(false)
const typingPulse = ref(0)
const sendPulse = ref(0)

// Offline local SenseVoice live streaming ASR state
const promptTextareaRef = ref<HTMLTextAreaElement | null>(null)
const plusBtnRef = ref<HTMLElement | null>(null)
const modelBtnRef = ref<HTMLElement | null>(null)
const plusPopoverStyle = ref<CSSProperties>({})
const modelPopoverStyle = ref<CSSProperties>({})
const voiceRecorderRef = ref<InstanceType<typeof VoiceRecorderBar> | null>(null)

const syncComposerPopoverPositions = (): void => {
  const vw = window.innerWidth
  const vh = window.innerHeight
  if (plusBtnRef.value) {
    const r = plusBtnRef.value.getBoundingClientRect()
    plusPopoverStyle.value = {
      left: `${Math.round(Math.max(12, Math.min(vw - 224 - 12, r.left)))}px`,
      bottom: `${Math.round(Math.max(12, vh - r.top + 8))}px`,
    }
  }
  if (modelBtnRef.value) {
    const r = modelBtnRef.value.getBoundingClientRect()
    modelPopoverStyle.value = {
      left: `${Math.round(Math.max(12, Math.min(vw - 320 - 12, r.left)))}px`,
      bottom: `${Math.round(Math.max(12, vh - r.top + 8))}px`,
    }
  }
}

const togglePlusMenu = (): void => {
  if (!plusMenuOpen.value) {
    syncComposerPopoverPositions()
  }
  plusMenuOpen.value = !plusMenuOpen.value
  modelPickerOpen.value = false
}
const voiceState = ref<VoiceRecorderState>('idle')
const voiceError = ref<string | null>(null)
let voiceErrorTimer: number | null = null
let voiceCommittedBase = ''
let voiceLiveSegment = ''
const speechListening = computed(() => voiceState.value !== 'idle')

const isEmptyWelcome = computed(
  () => chatStore.messages.length === 0 && !chatStore.messagesLoading
)

const orbActive = computed(
  () => composerFocused.value || speechListening.value || promptText.value.trim().length > 0
)

const reasoningDisabled = computed(() => !providerStore.selectedModelSupportsReasoning)

const hasAnyPickerModels = computed(() => {
  return providerStore.chatModels.length > 0 || providerStore.hasFreeDefaults
})

const canSend = computed(() => {
  return (
    (promptText.value.trim().length > 0 || chatStore.pendingAttachments.length > 0) &&
    !chatStore.uploadingAttachment
  )
})

interface SlashCommandDef {
  command: '/compact' | '/browser' | '/memory' | '/new'
  label: string
  description: string
  hint?: string
}

const SLASH_COMMANDS: SlashCommandDef[] = [
  {
    command: '/compact',
    label: '压缩当前对话上下文',
    description: '将较早消息滚动压缩为摘要并保留最近原文，可空格追加重点说明',
    hint: '可附重点',
  },
  {
    command: '/browser',
    label: '切换浏览器自主操控模式',
    description: '启用无头浏览器自动搜索与浏览网页，右侧实时直播操作画面（上限 12 步）',
    hint: '必应中文',
  },
  {
    command: '/memory',
    label: '打开个人记忆库',
    description: '管理跨会话长期记忆条目、偏好指令与历史检索开关',
  },
  {
    command: '/new',
    label: '开启新对话',
    description: '清空当前消息流并开始一段全新对话',
  },
]

const slashMatch = computed(() => {
  if (promptText.value.includes('\n')) return null
  return promptText.value.match(/^\/([a-z]*)$/i)
})

const filteredSlashCommands = computed(() => {
  if (!slashMatch.value) return []
  const q = (slashMatch.value[1] ?? '').toLowerCase()
  return SLASH_COMMANDS.filter((c) => c.command.slice(1).startsWith(q))
})

const slashMenuOpen = computed(
  () => !slashMenuDismissed.value && slashMatch.value !== null && filteredSlashCommands.value.length > 0
)

const activeContextSummary = computed(() => {
  if (chatStore.temporaryMode) return ''
  return chatStore.activeSession?.contextSummary?.trim() ?? ''
})

const compressionBoundaryIndex = computed(() => {
  if (!activeContextSummary.value) return -1
  const boundaryId = chatStore.activeSession?.summaryUntilMsgId ?? 0
  if (boundaryId <= 0) return -1
  let lastIdx = -1
  for (let i = 0; i < chatStore.messages.length; i++) {
    const msgId = chatStore.messages[i]?.id
    if (msgId !== undefined && msgId <= boundaryId) {
      lastIdx = i
    }
  }
  return lastIdx
})

const activeBrowserFrames = computed(() => {
  const key = chatStore.activeBrowserMessageKey
  if (!key) return []
  const msg = chatStore.messages.find((m) => m.key === key)
  return msg?.browserFrames ?? []
})

const hasPendingImage = computed(() => {
  return chatStore.pendingAttachments.some((a) => a.isImage)
})

const filteredEnabledSkills = computed(() => {
  const q = skillFilterQuery.value.trim().toLowerCase()
  const list = extensionStore.enabledSkills
  if (!q) return list
  return list.filter(
    (s) =>
      s.code.toLowerCase().includes(q) ||
      s.name.toLowerCase().includes(q) ||
      (s.description ?? '').toLowerCase().includes(q)
  )
})

const resolveSkillLabel = (code: string): string => {
  const found = extensionStore.skills.find((s) => s.code === code)
  return found ? `${found.name} (@${found.code})` : `@${code}`
}

const suggestedVisionModel = computed<{
  source: 'custom' | 'free'
  providerCode?: string
  modelId: string
} | null>(() => {
  if (!authStore.isAuthenticated) return null
  const customVision = providerStore.chatModels.find((m) => m.supportsVision)
  if (customVision) {
    return { source: 'custom', modelId: customVision.id }
  }
  for (const fp of providerStore.defaultFreeProviders) {
    const found = fp.models.find((m) => m.supportsVision)
    if (found) {
      return { source: 'free', providerCode: fp.providerCode, modelId: found.id }
    }
  }
  return null
})

const switchToSuggestedVisionModel = (): void => {
  const target = suggestedVisionModel.value
  if (!target) return
  if (target.source === 'custom') {
    providerStore.selectModel(target.modelId)
  } else if (target.providerCode) {
    providerStore.selectFreeModel(target.providerCode, target.modelId)
  }
}

const normalizeClipboardImageFile = (file: File): File => {
  const mime = (file.type || 'image/png').toLowerCase()
  const extMap: Record<string, string> = {
    'image/png': 'png',
    'image/jpeg': 'jpg',
    'image/jpg': 'jpg',
    'image/webp': 'webp',
    'image/gif': 'gif',
  }
  const ext = extMap[mime] ?? 'png'
  const hasValidExt = /\.(png|jpe?g|webp|gif)$/i.test(file.name)
  if (file.name && hasValidExt) {
    return file
  }
  const stamp = new Date().toISOString().replace(/\D/g, '').slice(0, 14)
  return new File([file], `screenshot_${stamp}.${ext}`, { type: mime })
}

const handleTextareaPaste = async (event: ClipboardEvent): Promise<void> => {
  const items = event.clipboardData?.items
  if (!items || items.length === 0) return

  const imageFiles: File[] = []
  for (let i = 0; i < items.length; i++) {
    const item = items[i]
    if (item && item.kind === 'file' && item.type.startsWith('image/')) {
      const rawFile = item.getAsFile()
      if (rawFile) {
        imageFiles.push(normalizeClipboardImageFile(rawFile))
      }
    }
  }

  if (imageFiles.length === 0) return
  event.preventDefault()

  if (!authStore.isAuthenticated) {
    chatStore.chatError = '粘贴截图识图请先登录账号'
    authStore.openModal('login')
    return
  }

  for (const imgFile of imageFiles) {
    await chatStore.addAttachmentFile(imgFile)
  }
}

const isDragOverComposer = ref(false)

const handleComposerDrop = async (event: DragEvent): Promise<void> => {
  isDragOverComposer.value = false
  const files = event.dataTransfer?.files
  if (!files || files.length === 0) return

  if (!authStore.isAuthenticated) {
    chatStore.chatError = '上传截图或附件请先登录账号'
    authStore.openModal('login')
    return
  }

  for (let i = 0; i < files.length; i++) {
    const file = files[i]
    if (!file) continue
    const prepared = file.type.startsWith('image/')
      ? normalizeClipboardImageFile(file)
      : file
    await chatStore.addAttachmentFile(prepared)
  }
}

const isNearBottom = (el: HTMLElement): boolean => {
  return el.scrollHeight - el.scrollTop - el.clientHeight <= 72
}

const handleMessagesWheel = (event: WheelEvent): void => {
  if (event.deltaY < 0) {
    autoScrollPinned.value = false
  }
}

const handleMessagesScroll = (): void => {
  const el = messagesContainerRef.value
  if (!el) return
  if (programmaticScroll) {
    lastScrollTop = el.scrollTop
    return
  }
  const currentTop = el.scrollTop
  if (currentTop < lastScrollTop - 2) {
    // User intentionally scrolled upward: immediately detach sticky bottom
    autoScrollPinned.value = false
  } else if (isNearBottom(el)) {
    autoScrollPinned.value = true
  }
  lastScrollTop = currentTop
}

const scrollToBottom = async (force = false, smooth = false): Promise<void> => {
  await nextTick()
  const el = messagesContainerRef.value
  if (!el) return
  if (!force && !autoScrollPinned.value) return
  if (force) {
    autoScrollPinned.value = true
  }
  programmaticScroll = true
  if (smooth) {
    el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' })
    window.setTimeout(() => {
      programmaticScroll = false
      lastScrollTop = el.scrollTop
    }, 260)
  } else {
    el.scrollTop = el.scrollHeight
    lastScrollTop = el.scrollTop
    window.requestAnimationFrame(() => {
      programmaticScroll = false
    })
  }
}

const showSlashNotice = (text: string, autoClearMs = 5000): void => {
  slashNotice.value = text
  if (slashNoticeTimer !== null) {
    window.clearTimeout(slashNoticeTimer)
    slashNoticeTimer = null
  }
  if (autoClearMs > 0) {
    slashNoticeTimer = window.setTimeout(() => {
      slashNotice.value = null
      slashNoticeTimer = null
    }, autoClearMs)
  }
}

const executeSlashCommand = async (
  command: '/compact' | '/browser' | '/memory' | '/new',
  focusArg = ''
): Promise<void> => {
  slashMenuDismissed.value = true
  chatStore.chatError = null

  if (command === '/browser') {
    promptText.value = ''
    handleToggleBrowserUse()
    if (chatStore.enableBrowserUse) {
      showSlashNotice('已开启「浏览器自主操控」模式，直接输入任务即可在右侧实时观摩浏览器操作', 4500)
    }
    return
  }

  if (command === '/new') {
    promptText.value = ''
    summaryExpanded.value = false
    await chatStore.startNewChat(false)
    return
  }

  if (command === '/memory') {
    promptText.value = ''
    if (!authStore.isAuthenticated) {
      authStore.openModal('login')
      return
    }
    extensionStore.openPreferenceModal()
    return
  }

  // /compact
  if (!authStore.isAuthenticated) {
    promptText.value = ''
    chatStore.chatError = '上下文压缩仅支持登录后保存的会话，请先登录账号'
    authStore.openModal('login')
    return
  }
  if (chatStore.temporaryMode) {
    promptText.value = ''
    chatStore.chatError = '无痕临时对话不落库，暂不支持上下文压缩'
    return
  }
  if (chatStore.streaming) {
    chatStore.chatError = '请等待当前 AI 回复完成后再执行 /compact 压缩'
    return
  }
  if (chatStore.activeSessionId === null || chatStore.messages.length < 4) {
    promptText.value = ''
    chatStore.chatError = '当前对话消息较少（至少需要 4 条消息），暂无需压缩'
    return
  }

  promptText.value = ''
  const trimmedFocus = focusArg.trim()
  showSlashNotice(
    trimmedFocus
      ? `正在按「${trimmedFocus}」压缩较早对话上下文...`
      : '正在压缩较早对话上下文，请稍候...',
    0
  )
  try {
    const res = await chatStore.compressActiveSession(trimmedFocus || undefined)
    if (!res) {
      slashNotice.value = null
      return
    }
    showSlashNotice(res.message, 6000)
    if (res.compressed) {
      summaryExpanded.value = true
    }
  } catch (err: unknown) {
    slashNotice.value = null
    chatStore.chatError = err instanceof Error ? err.message : '上下文压缩失败，请稍后重试'
  }
}

const tryHandleSlashInput = async (rawText: string): Promise<boolean> => {
  const trimmed = rawText.trim()
  if (!trimmed.startsWith('/')) return false

  const compactMatch = trimmed.match(/^\/compact(?:\s+([\s\S]+))?$/i)
  if (compactMatch) {
    await executeSlashCommand('/compact', compactMatch[1] ?? '')
    return true
  }
  if (/^\/browser\s*$/i.test(trimmed)) {
    await executeSlashCommand('/browser')
    return true
  }
  if (/^\/memory\s*$/i.test(trimmed)) {
    await executeSlashCommand('/memory')
    return true
  }
  if (/^\/new\s*$/i.test(trimmed)) {
    await executeSlashCommand('/new')
    return true
  }
  return false
}

const handleSend = async (): Promise<void> => {
  if (!canSend.value) return
  if (voiceState.value === 'recording') {
    void voiceRecorderRef.value?.stopRecording(false)
  }
  const text = promptText.value
  voiceCommittedBase = ''
  voiceLiveSegment = ''
  if (chatStore.pendingAttachments.length === 0 && (await tryHandleSlashInput(text))) {
    return
  }
  autoScrollPinned.value = true
  sendPulse.value += 1
  await chatStore.sendMessage(text, undefined, () => {
    promptText.value = ''
  })
}

const handleTextareaKeydown = (event: KeyboardEvent): void => {
  if (slashMenuOpen.value && !event.isComposing) {
    const list = filteredSlashCommands.value
    if (event.key === 'ArrowDown') {
      event.preventDefault()
      slashActiveIndex.value = (slashActiveIndex.value + 1) % list.length
      return
    }
    if (event.key === 'ArrowUp') {
      event.preventDefault()
      slashActiveIndex.value = (slashActiveIndex.value - 1 + list.length) % list.length
      return
    }
    if (event.key === 'Escape') {
      event.preventDefault()
      slashMenuDismissed.value = true
      return
    }
    if (event.key === 'Tab') {
      event.preventDefault()
      const chosen = list[slashActiveIndex.value] ?? list[0]
      if (chosen) {
        promptText.value = chosen.command === '/compact' ? '/compact ' : chosen.command
        slashMenuDismissed.value = chosen.command !== '/compact'
      }
      return
    }
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault()
      const chosen = list[slashActiveIndex.value] ?? list[0]
      if (chosen) {
        void executeSlashCommand(chosen.command)
      }
      return
    }
  }
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void handleSend()
  }
}

const handleModelButtonClick = (): void => {
  plusMenuOpen.value = false
  if (!hasAnyPickerModels.value) {
    providerStore.openSettingsModal()
    return
  }
  modelPickerOpen.value = !modelPickerOpen.value
}

const pickCustomModel = (modelId: string): void => {
  providerStore.selectModel(modelId)
  modelPickerOpen.value = false
}

const pickFreeModel = (providerCode: string, modelId: string): void => {
  if (!authStore.isAuthenticated && !providerStore.isPrimaryDefaultModel(providerCode, modelId)) {
    modelPickerOpen.value = false
    authStore.openModal('login')
    return
  }
  providerStore.selectFreeModel(providerCode, modelId)
  modelPickerOpen.value = false
}

const openSettingsFromPicker = (): void => {
  modelPickerOpen.value = false
  providerStore.openSettingsModal()
}

const triggerFileUpload = (): void => {
  plusMenuOpen.value = false
  if (!authStore.isAuthenticated) {
    chatStore.chatError = '上传文档或图片附件需要先登录账号'
    authStore.openModal('login')
    return
  }
  fileInputRef.value?.click()
}

const handleFileSelected = async (event: Event): Promise<void> => {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (file) {
    await chatStore.addAttachmentFile(file)
  }
}

const handleToggleTemporary = async (): Promise<void> => {
  plusMenuOpen.value = false
  await chatStore.toggleTemporaryMode()
}

const handleToggleWebSearch = (): void => {
  plusMenuOpen.value = false
  if (!chatStore.enableWebSearch && !extensionStore.isPluginEnabled('web_search')) {
    chatStore.chatError = '你已在「插件与 Skill」中心停用联网实时检索插件，请先重新启用'
    return
  }
  chatStore.enableWebSearch = !chatStore.enableWebSearch
  if (chatStore.enableWebSearch) {
    chatStore.enableImageGen = false
    chatStore.enableBrowserUse = false
  }
}

const handleToggleBrowserUse = (): void => {
  plusMenuOpen.value = false
  if (!chatStore.enableBrowserUse) {
    if (!authStore.isAuthenticated) {
      chatStore.chatError = '浏览器自主操控模式需要先登录账号'
      authStore.openModal('login')
      return
    }
    if (!extensionStore.isPluginEnabled('browser_use')) {
      chatStore.chatError = '你已在「插件与 Skill」中心停用「浏览器自主操作」插件，请先重新启用'
      return
    }
  }
  chatStore.enableBrowserUse = !chatStore.enableBrowserUse
  if (chatStore.enableBrowserUse) {
    chatStore.enableWebSearch = false
    chatStore.enableImageGen = false
  }
}

const handlePickSkill = (code: string): void => {
  chatStore.toggleSkillCode(code)
  // If user typed trailing "@keyword" to summon picker, clean it from prompt text
  promptText.value = promptText.value.replace(/(?:^|\s)@[a-zA-Z0-9_\u4e00-\u9fa5-]*$/, (match) =>
    match.startsWith(' ') ? ' ' : ''
  )
  skillPickerOpen.value = false
  skillFilterQuery.value = ''
}

const handlePromptInput = (): void => {
  typingPulse.value += 1
  slashMenuDismissed.value = false
  slashActiveIndex.value = 0
  if (voiceState.value !== 'idle') {
    // Keep manual user edits intact while live mic is open
    voiceCommittedBase = promptText.value
    voiceLiveSegment = ''
  }
  const match = promptText.value.match(/(?:^|\s)@([a-zA-Z0-9_\u4e00-\u9fa5-]*)$/)
  if (match) {
    skillFilterQuery.value = match[1] ?? ''
    skillPickerOpen.value = true
    void extensionStore.ensureLoaded()
  } else if (skillPickerOpen.value && skillFilterQuery.value !== '') {
    skillPickerOpen.value = false
    skillFilterQuery.value = ''
  }
}

const handleToggleImageGen = (): void => {
  plusMenuOpen.value = false
  if (!authStore.isAuthenticated) {
    chatStore.chatError = '对话生图与画廊同步需要先登录账号'
    authStore.openModal('login')
    return
  }
  if (!chatStore.enableImageGen && !extensionStore.isPluginEnabled('image_gen')) {
    chatStore.chatError = '你已在「插件与 Skill」中心停用 AI 文生图插件，请先重新启用'
    return
  }
  chatStore.enableImageGen = !chatStore.enableImageGen
  if (chatStore.enableImageGen) {
    chatStore.enableWebSearch = false
    chatStore.enableBrowserUse = false
    void chatStore.loadAvailableImageModels()
  }
}

const copyMarkdown = async (msg: UiChatMessage): Promise<void> => {
  try {
    await navigator.clipboard.writeText(msg.content)
    copiedMsgKey.value = msg.key
    window.setTimeout(() => {
      if (copiedMsgKey.value === msg.key) {
        copiedMsgKey.value = null
      }
    }, 1800)
  } catch {
    // Clipboard unavailable
  }
}

const handleMarkdownClick = async (
  event: MouseEvent,
  msg: UiChatMessage
): Promise<void> => {
  const target = event.target as HTMLElement | null

  const previewBtn = target?.closest('[data-preview-code]') as HTMLButtonElement | null
  if (previewBtn) {
    const codeBlockEl = previewBtn.closest('.code-block')
    const rawCode = codeBlockEl?.querySelector('pre code')?.textContent ?? ''
    if (!rawCode.trim()) return
    const langAttr: RunnableCodeKind =
      previewBtn.getAttribute('data-preview-lang') === 'svg' ? 'svg' : 'html'
    const container = previewBtn.closest('.markdown-body')
    const allBlocks = container ? Array.from(container.querySelectorAll('.code-block')) : []
    const blockIndex = codeBlockEl ? Math.max(0, allBlocks.indexOf(codeBlockEl)) : 0
    activePreview.value = buildArtifactFromCodeBlock({
      rawCode,
      language: langAttr,
      messageMarkdown: msg.content,
      messageKey: msg.key,
      blockIndex,
    })
    chatStore.closeBrowserDrawer()
    return
  }

  const btn = target?.closest('[data-copy-code]') as HTMLButtonElement | null
  if (!btn) return
  const codeEl = btn.closest('.code-block')?.querySelector('pre code')
  const rawCode = codeEl?.textContent ?? ''
  if (!rawCode) return
  try {
    await navigator.clipboard.writeText(rawCode)
    btn.textContent = '已复制'
    window.setTimeout(() => {
      btn.textContent = '复制'
    }, 1800)
  } catch {
    btn.textContent = '复制失败'
    window.setTimeout(() => {
      btn.textContent = '复制'
    }, 1800)
  }
}

const handlePreviewCodeEdit = (nextCode: string): void => {
  if (!activePreview.value) return
  activePreview.value = {
    ...activePreview.value,
    code: nextCode,
  }
}

const handleFixPreviewErrors = async (errors: string[], currentCode: string): Promise<void> => {
  if (!activePreview.value || errors.length === 0) return
  const errorLines = errors.slice(0, 5).map((e, i) => `${i + 1}. ${e}`).join('\n')
  const langLabel = activePreview.value.language.toUpperCase()
  const prompt =
    `刚才运行的 ${langLabel} 代码在沙盒中出现以下报错，请直接修复并输出完整可运行的单文件 ${langLabel} 代码：\n` +
    `${errorLines}\n\n` +
    `（当前代码约 ${currentCode.length} 字符，请确保修复后所有交互功能正常。）`
  autoScrollPinned.value = true
  await chatStore.sendMessage(prompt)
}

const beginEditUserMessage = (msg: UiChatMessage): void => {
  if (chatStore.streaming) return
  editingMsgKey.value = msg.key
  editDraftText.value = msg.content
}

const cancelEditUserMessage = (): void => {
  editingMsgKey.value = null
  editDraftText.value = ''
}

const submitEditUserMessage = async (msg: UiChatMessage): Promise<void> => {
  const nextText = editDraftText.value.trim()
  if (!nextText || chatStore.streaming) return
  editingMsgKey.value = null
  editDraftText.value = ''
  await chatStore.editAndResend(msg.key, nextText)
}

const handleEditKeydown = (event: KeyboardEvent, msg: UiChatMessage): void => {
  if (event.key === 'Escape') {
    event.preventDefault()
    cancelEditUserMessage()
  } else if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void submitEditUserMessage(msg)
  }
}

const joinVoiceText = (base: string, tail: string): string => {
  const cleanTail = tail.trim()
  if (!cleanTail) return base
  if (!base) return cleanTail
  const needsSpace = /[A-Za-z0-9]$/.test(base) && /^[A-Za-z0-9]/.test(cleanTail)
  return `${base}${needsSpace ? ' ' : ''}${cleanTail}`
}

const showVoiceError = (message: string): void => {
  voiceError.value = message
  if (voiceErrorTimer !== null) {
    window.clearTimeout(voiceErrorTimer)
  }
  voiceErrorTimer = window.setTimeout(() => {
    voiceError.value = null
  }, 5600)
}

const handleVoiceStateChange = (next: VoiceRecorderState): void => {
  voiceState.value = next
  if (next === 'recording') {
    voiceError.value = null
    voiceCommittedBase = promptText.value
    voiceLiveSegment = ''
    plusMenuOpen.value = false
    modelPickerOpen.value = false
    void nextTick(() => {
      promptTextareaRef.value?.focus()
    })
  } else if (next === 'idle') {
    voiceCommittedBase = promptText.value
    voiceLiveSegment = ''
  }
}

const handleVoiceLiveUpdate = (liveText: string): void => {
  voiceError.value = null
  voiceLiveSegment = liveText
  promptText.value = joinVoiceText(voiceCommittedBase, voiceLiveSegment)
  typingPulse.value += 1
}

const handleVoiceCommit = (finalText: string): void => {
  voiceError.value = null
  voiceCommittedBase = joinVoiceText(voiceCommittedBase, finalText)
  voiceLiveSegment = ''
  promptText.value = voiceCommittedBase
  typingPulse.value += 1
  void nextTick(() => {
    promptTextareaRef.value?.focus()
  })
}

const toggleSpeechInput = (): void => {
  if (voiceState.value === 'flushing') return
  if (voiceState.value === 'recording') {
    void voiceRecorderRef.value?.stopRecording(true)
  } else {
    voiceError.value = null
    void voiceRecorderRef.value?.startRecording()
  }
}

const openLightbox = (src: string, name: string): void => {
  lightboxImage.value = { src, name }
}

const closeLightbox = (): void => {
  lightboxImage.value = null
}

const handleGlobalKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape' && lightboxImage.value) {
    closeLightbox()
  }
}

const closeMenusOnOutsideClick = (event: MouseEvent): void => {
  const target = event.target as HTMLElement | null
  if (!target?.closest('[data-model-picker]')) {
    modelPickerOpen.value = false
  }
  if (!target?.closest('[data-plus-menu]')) {
    plusMenuOpen.value = false
  }
  if (!target?.closest('[data-skill-picker]')) {
    skillPickerOpen.value = false
  }
}

const handleInlineImageLoad = (): void => {
  if (autoScrollPinned.value) {
    void scrollToBottom(false, false)
  }
}

watch(
  () => {
    const last = chatStore.messages[chatStore.messages.length - 1]
    return `${chatStore.messages.length}:${last?.content.length ?? 0}:${last?.reasoningContent.length ?? 0}:${last?.images?.length ?? 0}`
  },
  () => {
    if (autoScrollPinned.value) {
      void scrollToBottom(false, false)
    }
  }
)

watch(
  () => chatStore.activeBrowserMessageKey,
  (nextKey) => {
    if (nextKey) {
      activePreview.value = null
    }
  }
)

watch(
  () => chatStore.activeSessionId,
  () => {
    activePreview.value = null
    summaryExpanded.value = false
    slashNotice.value = null
    autoScrollPinned.value = true
    void scrollToBottom(true, false)
  }
)

watch(
  () => chatStore.streaming,
  (isStreaming, wasStreaming) => {
    if (wasStreaming && !isStreaming && activePreview.value) {
      const last = chatStore.messages[chatStore.messages.length - 1]
      if (last && last.role === 'assistant' && last.key !== activePreview.value.messageKey) {
        const updated = extractLatestRunnableArtifact(last.content, last.key)
        if (updated) {
          activePreview.value = updated
        }
      }
    }
  }
)

const handleViewportSync = (): void => {
  if (plusMenuOpen.value || modelPickerOpen.value) {
    syncComposerPopoverPositions()
  }
}

watch(modelPickerOpen, (isOpen) => {
  if (isOpen) {
    syncComposerPopoverPositions()
  }
})

onMounted(() => {
  window.addEventListener('click', closeMenusOnOutsideClick)
  window.addEventListener('keydown', handleGlobalKeydown)
  window.addEventListener('resize', handleViewportSync)
  window.addEventListener('scroll', handleViewportSync, true)
  if (chatStore.enableImageGen && authStore.isAuthenticated) {
    void chatStore.loadAvailableImageModels?.()
  }
  if (chatStore.messages.length > 0) {
    autoScrollPinned.value = true
    void scrollToBottom(true, false).then(() => {
      requestAnimationFrame(() => {
        if (autoScrollPinned.value) {
          void scrollToBottom(true, false)
        }
      })
    })
  }
})

onUnmounted(() => {
  window.removeEventListener('click', closeMenusOnOutsideClick)
  window.removeEventListener('keydown', handleGlobalKeydown)
  window.removeEventListener('resize', handleViewportSync)
  window.removeEventListener('scroll', handleViewportSync, true)
  if (slashNoticeTimer !== null) {
    window.clearTimeout(slashNoticeTimer)
  }
  if (voiceErrorTimer !== null) {
    window.clearTimeout(voiceErrorTimer)
  }
})
</script>

<template>
  <div class="flex h-full w-full overflow-hidden">
    <div class="relative h-full min-w-0 flex-1 overflow-hidden">
      <!-- Starlight Ambient Depth Backdrop (Empty Welcome State Only) -->
      <div
        v-if="isEmptyWelcome"
        class="pointer-events-none absolute inset-0 overflow-hidden select-none"
        aria-hidden="true"
      >
        <!-- Soft Radial Starlight Canopy Glow Centered Behind Y Orb (Never Clips Top Edge) -->
        <div
          class="welcome-canopy-glow absolute left-1/2 top-[39%] h-[460px] w-[680px] -translate-x-1/2 -translate-y-1/2 rounded-full"
        />
        <!-- Feathered Micro-Dot Architectural Matrix -->
        <div class="welcome-dot-grid absolute inset-0" />
      </div>

      <div
        :class="[
          'relative z-10 mx-auto flex h-full max-w-3xl flex-col px-4 sm:px-6',
          isEmptyWelcome ? 'justify-center pb-14 pt-4' : 'pb-6 pt-2',
        ]"
      >
    <!-- Centered Minimalist Welcome Hero (Empty State Only) -->
    <div
      v-if="isEmptyWelcome"
      class="mb-7 flex flex-col items-center text-center"
    >
      <div class="relative flex items-center justify-center">
        <!-- Whisper-Thin Horizontal Starlight Horizon Beam Anchored Dead-Center to Y Orb -->
        <div
          class="pointer-events-none absolute left-1/2 top-1/2 h-px w-[520px] max-w-[82vw] -translate-x-1/2 -translate-y-1/2 bg-gradient-to-r from-transparent via-sky-400/22 to-transparent dark:via-sky-300/20"
          aria-hidden="true"
        />
        <YuuEvOrb :active="orbActive" :typing-pulse="typingPulse" />
      </div>
      <h1 class="mt-1 bg-gradient-to-b from-neutral-950 via-neutral-800 to-slate-500 bg-clip-text text-2xl font-medium tracking-[0.015em] text-transparent dark:from-white dark:via-neutral-100 dark:to-slate-400 sm:text-[27px]">
        今天想探索哪里，或聊聊什么？
      </h1>
    </div>

    <!-- Conversation Stream -->
    <div v-else class="relative min-h-0 flex-1">
      <div
        ref="messagesContainerRef"
        class="h-full overflow-y-auto px-1 py-4"
        @scroll.passive="handleMessagesScroll"
        @wheel.passive="handleMessagesWheel"
      >
      <!-- Loading Session Messages -->
      <div
        v-if="chatStore.messagesLoading"
        class="flex h-full items-center justify-center text-xs text-neutral-400"
      >
        正在加载历史消息...
      </div>

      <!-- De-carded Message Stream -->
      <div v-else class="space-y-6 pb-4">
        <!-- Fallback Compression Summary Banner (when boundary predates loaded messages) -->
        <div
          v-if="activeContextSummary && compressionBoundaryIndex === -1"
          class="py-1"
        >
          <div class="flex items-center gap-3">
            <div class="h-px flex-1 bg-neutral-200 dark:bg-neutral-800" />
            <button
              type="button"
              class="inline-flex items-center gap-1.5 rounded-full border border-neutral-200 bg-surface-subtle/90 px-3 py-1 text-[11px] text-neutral-600 transition-colors hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:bg-surface-elevatedDark dark:text-neutral-300 dark:hover:border-neutral-500 dark:hover:text-white"
              @click="summaryExpanded = !summaryExpanded"
            >
              <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <polyline points="4 14 10 14 10 20" />
                <polyline points="20 10 14 10 14 4" />
                <line x1="14" y1="10" x2="21" y2="3" />
                <line x1="3" y1="21" x2="10" y2="14" />
              </svg>
              <span>较早对话已压缩为上下文摘要</span>
              <span class="text-neutral-400">· {{ summaryExpanded ? '收起' : '查看' }}</span>
            </button>
            <div class="h-px flex-1 bg-neutral-200 dark:bg-neutral-800" />
          </div>
          <div
            v-if="summaryExpanded"
            class="mt-2.5 rounded-2xl border border-neutral-200/90 bg-surface-subtle/60 p-3.5 text-xs leading-relaxed text-neutral-700 dark:border-neutral-700/80 dark:bg-surface-elevatedDark/70 dark:text-neutral-300"
          >
            <div class="mb-2 flex items-center justify-between gap-2 text-[11px] text-neutral-500 dark:text-neutral-400">
              <span class="font-medium text-neutral-700 dark:text-neutral-200">上下文滚动摘要</span>
              <button
                type="button"
                :disabled="chatStore.compressingContext || chatStore.streaming"
                class="rounded-full border border-neutral-200 px-2.5 py-0.5 text-[10px] hover:border-neutral-400 hover:text-neutral-900 disabled:opacity-40 dark:border-neutral-600 dark:hover:border-neutral-400 dark:hover:text-white"
                @click="executeSlashCommand('/compact')"
              >
                {{ chatStore.compressingContext ? '压缩中...' : '更新摘要' }}
              </button>
            </div>
            <div class="whitespace-pre-wrap">{{ activeContextSummary }}</div>
          </div>
        </div>

        <template
          v-for="(msg, idx) in chatStore.messages"
          :key="msg.key"
        >
        <div
          :class="msg.role === 'user' ? 'flex flex-col items-end' : 'flex flex-col items-start'"
        >
          <!-- User Message (Hover Copy + Inline Edit & Resend) -->
          <template v-if="msg.role === 'user'">
            <div class="group flex w-full flex-col items-end">
              <div
                v-if="msg.attachments.length > 0"
                class="mb-1.5 flex flex-wrap justify-end gap-2"
              >
                <template v-for="att in msg.attachments" :key="att.fileId">
                  <img
                    v-if="att.isImage && att.previewUrl"
                    :src="att.previewUrl"
                    :alt="att.name"
                    title="点击放大查看"
                    class="max-h-44 max-w-[240px] cursor-zoom-in rounded-xl border border-neutral-200 object-cover shadow-sm transition-opacity hover:opacity-90 dark:border-neutral-700"
                    @click="openLightbox(att.previewUrl, att.name)"
                  />
                  <span
                    v-else
                    class="inline-flex items-center gap-1 rounded-full border border-neutral-200 bg-surface-subtle px-2.5 py-0.5 text-[11px] text-neutral-600 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-300"
                  >
                    <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M21.44 11.05l-9.19 9.19a6 6 0 0 1-8.49-8.49l9.19-9.19a4 4 0 0 1 5.66 5.66l-9.2 9.19a2 2 0 0 1-2.83-2.83l8.49-8.48" />
                    </svg>
                    <span class="max-w-[160px] truncate">{{ att.name }}</span>
                  </span>
                </template>
              </div>

              <!-- Inline Edit Mode -->
              <div
                v-if="editingMsgKey === msg.key"
                class="w-full max-w-[85%] rounded-2xl border border-neutral-300 bg-neutral-100 p-3 dark:border-neutral-600 dark:bg-neutral-800"
              >
                <textarea
                  v-model="editDraftText"
                  rows="3"
                  autofocus
                  class="w-full resize-none bg-transparent text-sm leading-relaxed text-neutral-900 focus:outline-none dark:text-neutral-100"
                  @keydown="handleEditKeydown($event, msg)"
                />
                <div class="mt-2 flex items-center justify-end gap-2">
                  <button
                    type="button"
                    class="rounded-full border border-neutral-300 px-3 py-1 text-xs text-neutral-600 hover:bg-neutral-200/70 dark:border-neutral-600 dark:text-neutral-300 dark:hover:bg-neutral-700"
                    @click="cancelEditUserMessage"
                  >
                    取消
                  </button>
                  <button
                    type="button"
                    :disabled="!editDraftText.trim() || chatStore.streaming"
                    class="rounded-full bg-neutral-900 px-3.5 py-1 text-xs font-medium text-white hover:opacity-90 disabled:opacity-40 dark:bg-white dark:text-neutral-900"
                    @click="submitEditUserMessage(msg)"
                  >
                    发送
                  </button>
                </div>
              </div>

              <!-- Normal User Bubble + Subtle Hover Toolbar -->
              <template v-else>
                <div class="max-w-[85%] select-text whitespace-pre-wrap rounded-2xl bg-neutral-100 px-4 py-2.5 text-sm leading-relaxed text-neutral-900 dark:bg-neutral-800 dark:text-neutral-100">
                  {{ msg.content }}
                </div>

                <div class="mt-1 flex items-center gap-1.5 text-[11px] text-neutral-400 opacity-100 transition-opacity sm:opacity-0 sm:group-hover:opacity-100">
                  <button
                    type="button"
                    class="inline-flex items-center gap-1 rounded-md px-1.5 py-0.5 hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                    title="复制内容"
                    @click="copyMarkdown(msg)"
                  >
                    <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                      <rect x="9" y="9" width="13" height="13" rx="2" />
                      <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                    </svg>
                    <span>{{ copiedMsgKey === msg.key ? '已复制' : '复制' }}</span>
                  </button>

                  <button
                    v-if="!chatStore.streaming"
                    type="button"
                    class="inline-flex items-center gap-1 rounded-md px-1.5 py-0.5 hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                    title="编辑并重新发送"
                    @click="beginEditUserMessage(msg)"
                  >
                    <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 20h9" />
                      <path d="M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z" />
                    </svg>
                    <span>编辑</span>
                  </button>
                </div>
              </template>
            </div>
          </template>

          <!-- Assistant Message (Borderless Minimalist Prose) -->
          <template v-else>
            <div class="group w-full max-w-full">
              <!-- Collapsible CoT Block -->
              <div v-if="msg.reasoningContent" class="mb-2.5">
                <button
                  type="button"
                  class="inline-flex items-center gap-1.5 rounded-lg px-2 py-1 text-xs text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-800 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                  @click="chatStore.toggleCot(msg.key)"
                >
                  <svg
                    :class="[
                      'h-3.5 w-3.5 transition-transform duration-150',
                      msg.cotExpanded ? 'rotate-90' : '',
                    ]"
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.8"
                    stroke-linecap="round"
                    stroke-linejoin="round"
                  >
                    <polyline points="9 18 15 12 9 6" />
                  </svg>
                  <span>{{ msg.streaming && !msg.content ? '正在深度思考...' : '已思考过程' }}</span>
                </button>

                <div
                  v-if="msg.cotExpanded"
                  class="mt-1.5 whitespace-pre-wrap border-l-2 border-neutral-200 pl-3.5 text-xs leading-6 text-neutral-500 dark:border-neutral-700 dark:text-neutral-400"
                >
                  {{ msg.reasoningContent }}
                </div>
              </div>

              <!-- Streaming Status Before First Token -->
              <div
                v-if="msg.streaming && !msg.content && !msg.reasoningContent"
                class="flex items-center gap-2 py-1 text-xs text-neutral-400 dark:text-neutral-500"
              >
                <span class="inline-block h-2 w-2 animate-pulse rounded-full bg-neutral-400 dark:bg-neutral-500" />
                <span>{{ chatStore.streamingStatusText || '正在生成回复...' }}</span>
              </div>

              <!-- Browser Use Live Trace Pill (Opens Right-Side Browser Drawer) -->
              <div
                v-if="msg.browserFrames && msg.browserFrames.length > 0"
                class="mb-2.5"
              >
                <button
                  type="button"
                  :class="[
                    'inline-flex items-center gap-2 rounded-full border px-3 py-1 text-xs transition-colors',
                    chatStore.activeBrowserMessageKey === msg.key
                      ? 'border-neutral-900 bg-neutral-900 text-white dark:border-white dark:bg-white dark:text-neutral-900'
                      : 'border-neutral-200 bg-surface-subtle/90 text-neutral-700 hover:border-neutral-400 hover:text-neutral-950 dark:border-neutral-700 dark:bg-surface-elevatedDark dark:text-neutral-200 dark:hover:border-neutral-500 dark:hover:text-white',
                  ]"
                  @click="activePreview = null; chatStore.openBrowserDrawer(msg.key)"
                >
                  <span
                    :class="[
                      'inline-block h-1.5 w-1.5 rounded-full',
                      msg.streaming && msg.browserFrames[msg.browserFrames.length - 1]?.status === 'running'
                        ? 'animate-pulse bg-emerald-400'
                        : 'bg-current opacity-60',
                    ]"
                  />
                  <span>
                    {{
                      msg.streaming && msg.browserFrames[msg.browserFrames.length - 1]?.status === 'running'
                        ? `无头浏览器操作中 · 第 ${msg.browserFrames[msg.browserFrames.length - 1]?.step ?? msg.browserFrames.length} 步`
                        : `查看浏览器操作轨迹（${msg.browserFrames.length} 步）`
                    }}
                  </span>
                </button>
              </div>

              <!-- Generated Images Inside Assistant Message (Synced with Image Gallery) -->
              <div
                v-if="msg.images && msg.images.length > 0"
                class="mb-2.5 flex flex-wrap gap-2.5"
              >
                <div
                  v-for="img in msg.images"
                  :key="img.imageId"
                  class="group relative overflow-hidden rounded-2xl border border-neutral-200 bg-neutral-50 dark:border-neutral-700 dark:bg-neutral-900"
                >
                  <img
                    :src="img.url"
                    :alt="img.prompt || 'AI 生成图片'"
                    class="max-h-80 max-w-[320px] cursor-zoom-in object-cover transition-opacity hover:opacity-95"
                    @load="handleInlineImageLoad"
                    @click="openLightbox(img.url, img.prompt || `${img.model} (${img.ratio})`)"
                  />
                  <div class="flex items-center justify-between gap-2 border-t border-neutral-200/80 px-2.5 py-1.5 text-[10px] text-neutral-500 dark:border-neutral-800 dark:text-neutral-400">
                    <span class="truncate font-mono">{{ img.model }} · {{ img.ratio }}</span>
                    <a
                      :href="img.url"
                      :download="`yuuev_${img.imageId}.png`"
                      class="shrink-0 font-medium text-neutral-700 hover:underline dark:text-neutral-200"
                    >
                      下载
                    </a>
                  </div>
                </div>
              </div>

              <!-- Rendered Markdown + KaTeX + Highlight (DOMPurify Sanitized) -->
              <div
                v-if="msg.content"
                class="markdown-body text-sm text-neutral-900 dark:text-neutral-100"
                @click="handleMarkdownClick($event, msg)"
                v-html="renderSafeMarkdown(msg.content, { enableCodePreview: true })"
              />

              <!-- Clickable Web Search & Cross-Session Memory Citation Sources -->
              <div
                v-if="msg.sources && msg.sources.length > 0"
                class="mt-3 flex flex-wrap items-center gap-1.5"
              >
                <span class="text-[11px] text-neutral-400">参考来源：</span>
                <template v-for="(src, sIdx) in msg.sources" :key="`${msg.key}_src_${sIdx}`">
                  <button
                    v-if="src.sessionId"
                    type="button"
                    class="inline-flex max-w-[240px] items-center gap-1 rounded-full border border-neutral-300/90 bg-neutral-100/80 px-2.5 py-0.5 text-[11px] text-neutral-700 transition-colors hover:border-neutral-500 hover:bg-neutral-200/70 hover:text-neutral-950 dark:border-neutral-600 dark:bg-neutral-800/80 dark:text-neutral-200 dark:hover:border-neutral-400 dark:hover:text-white"
                    :title="`点击跳转至历史会话：${src.label}`"
                    @click="chatStore.selectSession(src.sessionId)"
                  >
                    <svg class="h-3 w-3 shrink-0 text-neutral-500 dark:text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                      <circle cx="12" cy="12" r="9" />
                      <polyline points="12 7 12 12 15 14" />
                    </svg>
                    <span class="truncate">{{ src.label }}</span>
                  </button>
                  <a
                    v-else
                    :href="src.url"
                    target="_blank"
                    rel="noopener noreferrer"
                    class="inline-flex max-w-[230px] items-center gap-1 rounded-full border border-neutral-200 bg-surface-subtle/70 px-2.5 py-0.5 text-[11px] text-neutral-600 transition-colors hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:bg-surface-elevatedDark dark:text-neutral-300 dark:hover:border-neutral-500 dark:hover:text-white"
                    :title="src.label"
                  >
                    <span class="shrink-0 font-mono text-[10px] text-neutral-400">[{{ sIdx + 1 }}]</span>
                    <span class="truncate">{{ src.label }}</span>
                  </a>
                </template>
              </div>

              <!-- Error or Stopped Badges -->
              <p
                v-if="msg.error"
                class="mt-2 rounded-xl border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
              >
                {{ msg.error }}
              </p>
              <p
                v-else-if="msg.stopped"
                class="mt-1.5 text-[11px] text-neutral-400 dark:text-neutral-500"
              >
                已手动中止生成
              </p>

              <!-- Minimalist Action Bar -->
              <div
                v-if="!msg.streaming && (msg.content || msg.error)"
                class="mt-2 flex items-center gap-2 text-[11px] text-neutral-400 opacity-100 transition-opacity sm:opacity-0 sm:group-hover:opacity-100"
              >
                <button
                  v-if="msg.content"
                  type="button"
                  class="inline-flex items-center gap-1 rounded-md px-1.5 py-0.5 hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                  @click="copyMarkdown(msg)"
                >
                  <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="9" y="9" width="13" height="13" rx="2" />
                    <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                  </svg>
                  <span>{{ copiedMsgKey === msg.key ? '已复制' : '复制' }}</span>
                </button>

                <button
                  v-if="idx === chatStore.messages.length - 1"
                  type="button"
                  class="inline-flex items-center gap-1 rounded-md px-1.5 py-0.5 hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                  @click="chatStore.regenerateLast()"
                >
                  <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                    <polyline points="23 4 23 10 17 10" />
                    <path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10" />
                  </svg>
                  <span>重新生成</span>
                </button>

                <span
                  v-if="(msg.promptTokens || 0) + (msg.completionTokens || 0) > 0"
                  class="ml-auto tabular-nums text-[10px] text-neutral-400"
                >
                  {{ (msg.promptTokens || 0) + (msg.completionTokens || 0) }} tok
                </span>
              </div>
            </div>
          </template>
        </div>

        <!-- Inline Context Compression Boundary Divider -->
        <div
          v-if="activeContextSummary && idx === compressionBoundaryIndex"
          class="py-1"
        >
          <div class="flex items-center gap-3">
            <div class="h-px flex-1 bg-neutral-200 dark:bg-neutral-800" />
            <button
              type="button"
              class="inline-flex items-center gap-1.5 rounded-full border border-neutral-200 bg-surface-subtle/90 px-3 py-1 text-[11px] text-neutral-600 transition-colors hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:bg-surface-elevatedDark dark:text-neutral-300 dark:hover:border-neutral-500 dark:hover:text-white"
              @click="summaryExpanded = !summaryExpanded"
            >
              <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <polyline points="4 14 10 14 10 20" />
                <polyline points="20 10 14 10 14 4" />
                <line x1="14" y1="10" x2="21" y2="3" />
                <line x1="3" y1="21" x2="10" y2="14" />
              </svg>
              <span>以上较早对话已压缩为上下文摘要</span>
              <span class="text-neutral-400">· {{ summaryExpanded ? '收起' : '展开查看' }}</span>
            </button>
            <div class="h-px flex-1 bg-neutral-200 dark:bg-neutral-800" />
          </div>

          <div
            v-if="summaryExpanded"
            class="mt-2.5 rounded-2xl border border-neutral-200/90 bg-surface-subtle/60 p-3.5 text-xs leading-relaxed text-neutral-700 dark:border-neutral-700/80 dark:bg-surface-elevatedDark/70 dark:text-neutral-300"
          >
            <div class="mb-2 flex items-center justify-between gap-2 text-[11px] text-neutral-500 dark:text-neutral-400">
              <span class="font-medium text-neutral-700 dark:text-neutral-200">上下文滚动摘要（后续对话将自动携带此摘要 + 下方原文）</span>
              <button
                type="button"
                :disabled="chatStore.compressingContext || chatStore.streaming"
                class="shrink-0 rounded-full border border-neutral-200 px-2.5 py-0.5 text-[10px] hover:border-neutral-400 hover:text-neutral-900 disabled:opacity-40 dark:border-neutral-600 dark:hover:border-neutral-400 dark:hover:text-white"
                @click="executeSlashCommand('/compact')"
              >
                {{ chatStore.compressingContext ? '压缩中...' : '重新压缩' }}
              </button>
            </div>
            <div class="whitespace-pre-wrap">{{ activeContextSummary }}</div>
          </div>
        </div>
        </template>
      </div>
      </div>

      <!-- Floating Scroll-to-Bottom Button when User Detached -->
      <Transition
        enter-active-class="transition duration-150 ease-out"
        enter-from-class="translate-y-2 opacity-0"
        enter-to-class="translate-y-0 opacity-100"
        leave-active-class="transition duration-100 ease-in"
        leave-from-class="translate-y-0 opacity-100"
        leave-to-class="translate-y-2 opacity-0"
      >
        <button
          v-if="!autoScrollPinned && chatStore.messages.length > 0"
          type="button"
          class="absolute bottom-3 left-1/2 z-20 inline-flex h-8 -translate-x-1/2 items-center gap-1 rounded-full border border-neutral-200 bg-white/95 px-3 text-xs text-neutral-700 shadow-md backdrop-blur-sm transition-colors hover:bg-neutral-50 dark:border-neutral-700 dark:bg-surface-elevatedDark/95 dark:text-neutral-200 dark:hover:bg-neutral-700"
          title="回到底部并恢复跟随"
          @click="scrollToBottom(true, true)"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <line x1="12" y1="5" x2="12" y2="19" />
            <polyline points="19 12 12 19 5 12" />
          </svg>
          <span>回到底部</span>
        </button>
      </Transition>
    </div>

    <!-- Slash Command Feedback Notice Above Composer -->
    <div
      v-if="slashNotice"
      class="mb-2 flex items-center justify-between gap-2 rounded-xl border border-neutral-200 bg-surface-subtle px-3 py-1.5 text-xs text-neutral-700 dark:border-neutral-700 dark:bg-surface-elevatedDark dark:text-neutral-200"
    >
      <span class="flex min-w-0 items-center gap-2 truncate">
        <span
          v-if="chatStore.compressingContext"
          class="inline-block h-2 w-2 shrink-0 animate-pulse rounded-full bg-neutral-500 dark:bg-neutral-300"
        />
        <span class="truncate">{{ slashNotice }}</span>
      </span>
      <button
        v-if="!chatStore.compressingContext"
        type="button"
        class="shrink-0 text-[11px] text-neutral-400 hover:text-neutral-800 dark:hover:text-white"
        @click="slashNotice = null"
      >
        关闭
      </button>
    </div>

    <!-- Error Notice Above Composer -->
    <div
      v-if="chatStore.chatError"
      class="mb-2 flex items-center justify-between gap-2 rounded-xl border border-red-200 bg-red-50 px-3 py-1.5 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
    >
      <span class="truncate">{{ chatStore.chatError }}</span>
      <button
        type="button"
        class="shrink-0 text-[11px] underline underline-offset-2"
        @click="chatStore.chatError = null"
      >
        关闭
      </button>
    </div>

    <!-- Minimalist Frosted-Glass Composer Shell (Supports Ctrl+V Screenshot Paste & File Drop) -->
    <div
      data-snow-ledge="composer"
      :class="[
        'composer-shell relative w-full shrink-0 rounded-3xl border bg-white/88 p-3 backdrop-blur-xl transition-all duration-300 dark:bg-[#22242a]/85',
        isDragOverComposer
          ? 'border-neutral-900 ring-2 ring-neutral-900/10 dark:border-sky-200/60 dark:ring-sky-200/15'
          : composerFocused
            ? 'border-slate-400/75 shadow-[0_14px_38px_rgba(15,23,42,0.09),0_0_0_1px_rgba(56,130,190,0.14)] dark:border-sky-200/30 dark:shadow-[0_16px_46px_rgba(0,0,0,0.52),0_0_0_1px_rgba(186,230,253,0.14),0_0_30px_rgba(186,230,253,0.07)]'
            : 'border-neutral-200/90 shadow-[0_8px_28px_rgba(15,23,42,0.05)] dark:border-white/[0.09] dark:shadow-[0_12px_36px_rgba(0,0,0,0.36)]',
      ]"
      @dragover.prevent="isDragOverComposer = true"
      @dragleave.self="isDragOverComposer = false"
      @drop.prevent="handleComposerDrop"
    >
      <!-- Dynamic Winter Corner Frost & Hairline Ice Cracks Overlay -->
      <ComposerFrostOverlay
        :typing-pulse="typingPulse"
        :send-pulse="sendPulse"
      />
      <!-- Top Specular Metallic Rim Highlight -->
      <span
        :class="[
          'pointer-events-none absolute inset-x-7 top-0 h-px transition-opacity duration-300',
          composerFocused
            ? 'bg-gradient-to-r from-transparent via-sky-500/45 to-transparent opacity-100 dark:via-sky-200/55'
            : 'bg-gradient-to-r from-transparent via-neutral-400/35 to-transparent opacity-80 dark:via-white/25',
        ]"
        aria-hidden="true"
      />
      <!-- Pending Attachments (Image Thumbnails + File Chips) & Mode Chips Bar -->
      <div
        v-if="
          chatStore.pendingAttachments.length > 0 ||
          chatStore.temporaryMode ||
          chatStore.enableWebSearch ||
          chatStore.enableImageGen ||
          chatStore.enableBrowserUse ||
          chatStore.selectedSkillCodes.length > 0 ||
          chatStore.uploadingAttachment
        "
        class="mb-2 flex flex-wrap items-center gap-2 px-1"
      >
        <span
          v-if="chatStore.enableBrowserUse"
          class="inline-flex items-center gap-1.5 rounded-full border border-neutral-900 bg-neutral-900 px-2.5 py-0.5 text-[11px] text-white dark:border-neutral-200 dark:bg-white dark:text-neutral-900"
        >
          <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <rect x="2" y="3" width="20" height="14" rx="2" />
            <line x1="8" y1="21" x2="16" y2="21" />
            <line x1="12" y1="17" x2="12" y2="21" />
          </svg>
          <span>浏览器操控 · 12 步</span>
          <button
            type="button"
            class="ml-0.5 opacity-80 hover:opacity-100"
            title="关闭浏览器操控模式"
            @click="chatStore.enableBrowserUse = false"
          >
            ×
          </button>
        </span>
        <span
          v-if="chatStore.enableWebSearch"
          class="inline-flex items-center gap-1.5 rounded-full border border-neutral-900 bg-neutral-900 px-2.5 py-0.5 text-[11px] text-white dark:border-neutral-200 dark:bg-white dark:text-neutral-900"
        >
          <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="12" cy="12" r="10" />
            <line x1="2" y1="12" x2="22" y2="12" />
            <path d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z" />
          </svg>
          <span>联网搜索</span>
          <button
            type="button"
            class="ml-0.5 opacity-80 hover:opacity-100"
            title="关闭联网搜索"
            @click="chatStore.enableWebSearch = false"
          >
            ×
          </button>
        </span>

        <span
          v-for="code in chatStore.selectedSkillCodes"
          :key="`skill_${code}`"
          class="inline-flex items-center gap-1 rounded-full border border-neutral-300 bg-surface-subtle px-2.5 py-0.5 text-[11px] text-neutral-800 dark:border-neutral-600 dark:bg-surface-dark dark:text-neutral-200"
        >
          <span class="font-mono text-[10px] text-neutral-500">@</span>
          <span>{{ resolveSkillLabel(code) }}</span>
          <button
            type="button"
            class="ml-0.5 text-neutral-400 hover:text-neutral-900 dark:hover:text-white"
            title="移除该技能"
            @click="chatStore.removeSkillCode(code)"
          >
            ×
          </button>
        </span>

        <span
          v-if="chatStore.enableImageGen"
          class="inline-flex flex-wrap items-center gap-1.5 rounded-full border border-neutral-900 bg-neutral-900 px-2.5 py-0.5 text-[11px] text-white dark:border-neutral-200 dark:bg-white dark:text-neutral-900"
        >
          <span>生成图片</span>
          <select
            v-if="(chatStore.availableImageModels?.length ?? 0) > 0"
            v-model="chatStore.selectedImageModelKey"
            class="max-w-[170px] cursor-pointer truncate rounded-full bg-white/15 px-2 py-0.5 text-[10px] text-white focus:outline-none dark:bg-black/10 dark:text-neutral-900"
            title="选择对话生图模型"
          >
            <option
              v-for="m in (chatStore.availableImageModels ?? [])"
              :key="chatStore.imageModelOptionKey ? chatStore.imageModelOptionKey(m) : m.id"
              :value="chatStore.imageModelOptionKey ? chatStore.imageModelOptionKey(m) : m.id"
              class="bg-white text-neutral-900 dark:bg-neutral-900 dark:text-neutral-100"
            >
              {{ (m.freeProviderCode || m.isFree) ? `免费 · ${m.id}` : `${m.providerName} · ${m.id}` }}
            </option>
          </select>
          <span class="inline-flex items-center gap-0.5 rounded-full bg-white/15 px-1 py-0.5 text-[10px] dark:bg-black/10">
            <button
              v-for="r in (['1:1', '16:9', '3:4'] as const)"
              :key="r"
              type="button"
              :class="[
                'rounded-full px-1.5 transition-colors',
                chatStore.imageAspectRatio === r
                  ? 'bg-white text-neutral-900 dark:bg-neutral-900 dark:text-white'
                  : 'opacity-75 hover:opacity-100',
              ]"
              @click="chatStore.imageAspectRatio = r"
            >
              {{ r }}
            </button>
          </span>
          <button
            type="button"
            class="ml-0.5 opacity-80 hover:opacity-100"
            title="退出生图模式"
            @click="chatStore.enableImageGen = false"
          >
            ×
          </button>
        </span>

        <span
          v-if="chatStore.temporaryMode"
          class="inline-flex items-center gap-1 rounded-full border border-neutral-300 bg-surface-subtle px-2.5 py-0.5 text-[11px] text-neutral-700 dark:border-neutral-600 dark:bg-surface-dark dark:text-neutral-200"
        >
          <span>无痕临时对话（不落库）</span>
          <button
            type="button"
            class="ml-0.5 text-neutral-400 hover:text-neutral-800 dark:hover:text-white"
            @click="chatStore.toggleTemporaryMode()"
          >
            ×
          </button>
        </span>

        <template v-for="att in chatStore.pendingAttachments" :key="att.fileId">
          <div
            v-if="att.isImage && att.previewUrl"
            class="group relative h-14 w-14 overflow-hidden rounded-xl border border-neutral-200 bg-neutral-50 dark:border-neutral-700 dark:bg-surface-dark"
            :title="`${att.name}（点击放大预览）`"
          >
            <img
              :src="att.previewUrl"
              :alt="att.name"
              class="h-full w-full cursor-zoom-in object-cover transition-transform duration-150 group-hover:scale-105"
              @click="openLightbox(att.previewUrl, att.name)"
            />
            <button
              type="button"
              class="absolute right-1 top-1 inline-flex h-4 w-4 items-center justify-center rounded-full bg-black/70 text-[10px] leading-none text-white hover:bg-black"
              title="移除图片"
              @click.stop="chatStore.removePendingAttachment(att.fileId)"
            >
              ×
            </button>
          </div>

          <span
            v-else
            class="inline-flex items-center gap-1 rounded-full border border-neutral-200 bg-surface-subtle px-2.5 py-0.5 text-[11px] text-neutral-700 dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-200"
          >
            <span class="max-w-[160px] truncate">{{ att.name }}</span>
            <button
              type="button"
              class="ml-0.5 text-neutral-400 hover:text-neutral-800 dark:hover:text-white"
              @click="chatStore.removePendingAttachment(att.fileId)"
            >
              ×
            </button>
          </span>
        </template>

        <span
          v-if="chatStore.uploadingAttachment"
          class="text-[11px] text-neutral-400"
        >
          正在上传图片/附件...
        </span>

        <!-- One-click Switch Hint when Image Pasted on Non-Vision Model -->
        <div
          v-if="hasPendingImage && !providerStore.selectedModel?.supportsVision"
          class="flex flex-wrap items-center gap-2 rounded-xl border border-amber-200 bg-amber-50/90 px-2.5 py-1 text-[11px] text-amber-800 dark:border-amber-900/60 dark:bg-amber-950/40 dark:text-amber-200"
        >
          <span>当前模型（{{ providerStore.selectedModel?.id || '未选择' }}）不支持识图</span>
          <button
            v-if="suggestedVisionModel"
            type="button"
            class="rounded-full bg-neutral-900 px-2.5 py-0.5 text-[11px] font-medium text-white transition-opacity hover:opacity-90 dark:bg-white dark:text-neutral-900"
            @click="switchToSuggestedVisionModel"
          >
            一键切到 {{ suggestedVisionModel.modelId }}
          </button>
        </div>
      </div>

      <!-- Floating / Slash Command Popover -->
      <div
        v-if="slashMenuOpen"
        class="mb-2 rounded-2xl border border-neutral-200 bg-white p-1.5 shadow-md dark:border-neutral-700 dark:bg-surface-elevatedDark"
      >
        <div class="flex items-center justify-between px-2.5 py-1 text-[11px] text-neutral-400">
          <span>快捷斜杠指令（↑↓ 选择，Enter 执行，Tab 补全）</span>
          <button
            type="button"
            class="text-neutral-500 hover:text-neutral-900 dark:hover:text-white"
            @click="slashMenuDismissed = true"
          >
            Esc
          </button>
        </div>
        <div class="space-y-0.5">
          <button
            v-for="(cmd, cIdx) in filteredSlashCommands"
            :key="cmd.command"
            type="button"
            :class="[
              'flex w-full items-center justify-between gap-2 rounded-xl px-2.5 py-1.5 text-left text-xs transition-colors',
              cIdx === slashActiveIndex
                ? 'bg-neutral-100 text-neutral-950 dark:bg-neutral-800 dark:text-white'
                : 'text-neutral-700 hover:bg-neutral-100/70 dark:text-neutral-300 dark:hover:bg-neutral-800/70',
            ]"
            @mouseenter="slashActiveIndex = cIdx"
            @click="executeSlashCommand(cmd.command)"
          >
            <div class="min-w-0 flex-1">
              <div class="flex items-center gap-2">
                <span class="font-mono font-medium text-neutral-900 dark:text-neutral-100">{{ cmd.command }}</span>
                <span class="text-neutral-700 dark:text-neutral-200">{{ cmd.label }}</span>
              </div>
              <p class="mt-0.5 truncate text-[11px] text-neutral-500 dark:text-neutral-400">
                {{ cmd.description }}
              </p>
            </div>
            <span
              v-if="cmd.hint"
              class="shrink-0 rounded-full border border-neutral-200 px-2 py-0.5 text-[10px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400"
            >
              {{ cmd.hint }}
            </span>
          </button>
        </div>
      </div>

      <!-- Floating @Skill Picker Popover -->
      <div
        v-if="skillPickerOpen"
        data-skill-picker
        class="mb-2 rounded-2xl border border-neutral-200 bg-white p-1.5 shadow-md dark:border-neutral-700 dark:bg-surface-elevatedDark"
      >
        <div class="flex items-center justify-between px-2.5 py-1 text-[11px] text-neutral-400">
          <span>选择要注入上下文的 SKILL.md 技能（输入 @ 可快捷召唤）</span>
          <button
            type="button"
            class="text-neutral-500 hover:text-neutral-900 dark:hover:text-white"
            @click="skillPickerOpen = false"
          >
            关闭
          </button>
        </div>
        <div
          v-if="filteredEnabledSkills.length === 0"
          class="px-2.5 py-2 text-xs text-neutral-400"
        >
          暂无匹配的已启用技能，可在左侧「插件与 Skill」中启用或新建。
        </div>
        <div v-else class="max-h-44 space-y-0.5 overflow-y-auto">
          <button
            v-for="sk in filteredEnabledSkills"
            :key="sk.id"
            type="button"
            class="flex w-full items-center justify-between gap-2 rounded-xl px-2.5 py-1.5 text-left text-xs transition-colors hover:bg-neutral-100 dark:hover:bg-neutral-800"
            @click="handlePickSkill(sk.code)"
          >
            <div class="min-w-0 flex-1">
              <div class="flex items-center gap-1.5">
                <span class="font-medium text-neutral-900 dark:text-neutral-100">{{ sk.name }}</span>
                <span class="font-mono text-[10px] text-neutral-400">@{{ sk.code }}</span>
              </div>
              <p v-if="sk.description" class="truncate text-[11px] text-neutral-500 dark:text-neutral-400">
                {{ sk.description }}
              </p>
            </div>
            <span
              :class="[
                'shrink-0 rounded-full px-2 py-0.5 text-[10px]',
                chatStore.selectedSkillCodes.includes(sk.code)
                  ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
                  : 'bg-neutral-100 text-neutral-500 dark:bg-neutral-800 dark:text-neutral-400',
              ]"
            >
              {{ chatStore.selectedSkillCodes.includes(sk.code) ? '已选' : '选择' }}
            </span>
          </button>
        </div>
      </div>

      <textarea
        ref="promptTextareaRef"
        v-model="promptText"
        rows="2"
        placeholder="输入问题，输入 / 调用指令（如 /compact），输入 @ 召唤 Skill，或 Ctrl+V 粘贴截图..."
        class="w-full resize-none bg-transparent px-2 py-1 text-sm text-neutral-900 placeholder-neutral-400 focus:outline-none dark:text-neutral-100 dark:placeholder-neutral-500"
        @focus="composerFocused = true"
        @blur="composerFocused = false"
        @input="handlePromptInput"
        @keydown="handleTextareaKeydown"
        @paste="handleTextareaPaste"
      />

      <!-- Live Microphone Waveform Recorder Bar (Local Offline SenseVoice Real-Time Streaming ASR) -->
      <VoiceRecorderBar
        ref="voiceRecorderRef"
        @state-change="handleVoiceStateChange"
        @live-update="handleVoiceLiveUpdate"
        @commit="handleVoiceCommit"
        @error="showVoiceError"
      />

      <!-- Voice Error Hint Banner -->
      <div
        v-if="voiceError"
        data-voice-error
        class="mt-1.5 flex items-center justify-between gap-2 rounded-xl border border-red-200/80 bg-red-50/80 px-2.5 py-1.5 text-xs text-red-600 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-400"
      >
        <span class="min-w-0 flex-1">{{ voiceError }}</span>
        <button
          type="button"
          class="shrink-0 rounded p-0.5 opacity-70 hover:opacity-100"
          title="关闭提示"
          @click="voiceError = null"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
            <line x1="18" y1="6" x2="6" y2="18" />
            <line x1="6" y1="6" x2="18" y2="18" />
          </svg>
        </button>
      </div>

      <input
        ref="fileInputRef"
        type="file"
        accept=".txt,.md,.csv,.json,.xml,.yml,.yaml,.py,.java,.ts,.js,.vue,.html,.css,.sql,.log,.png,.jpg,.jpeg,.webp,.gif"
        class="hidden"
        @change="handleFileSelected"
      />

      <div class="mt-2 flex flex-wrap items-center justify-between gap-2 px-1">
        <!-- Left: + Menu & Grouped Model Picker -->
        <div class="flex items-center gap-2">
          <!-- + Popover Menu -->
          <div class="relative" data-plus-menu>
            <button
              ref="plusBtnRef"
              type="button"
              class="inline-flex h-8 w-8 items-center justify-center rounded-full border border-neutral-200 text-neutral-600 transition-colors hover:bg-neutral-100 dark:border-neutral-600 dark:text-neutral-300 dark:hover:bg-neutral-700"
              title="附件与对话模式"
              @click="togglePlusMenu"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round">
                <line x1="12" y1="5" x2="12" y2="19" />
                <line x1="5" y1="12" x2="19" y2="12" />
              </svg>
            </button>

            <Teleport to="body">
              <div
                v-if="plusMenuOpen"
                data-plus-menu
                :style="plusPopoverStyle"
                class="fixed z-[60] w-56 rounded-2xl border border-neutral-200 bg-white p-1.5 shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark"
              >
              <button
                type="button"
                class="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-left text-xs text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
                @click="triggerFileUpload"
              >
                <svg class="h-4 w-4 text-neutral-500" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M21.44 11.05l-9.19 9.19a6 6 0 0 1-8.49-8.49l9.19-9.19a4 4 0 0 1 5.66 5.66l-9.2 9.19a2 2 0 0 1-2.83-2.83l8.49-8.48" />
                </svg>
                <span>上传文档或图片</span>
              </button>

              <button
                type="button"
                class="flex w-full items-center justify-between rounded-xl px-3 py-2 text-left text-xs text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
                @click="handleToggleWebSearch"
              >
                <span class="flex items-center gap-2.5">
                  <svg class="h-4 w-4 text-neutral-500" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                    <circle cx="12" cy="12" r="10" />
                    <line x1="2" y1="12" x2="22" y2="12" />
                    <path d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z" />
                  </svg>
                  <span>联网实时搜索</span>
                </span>
                <span
                  :class="[
                    'rounded-full px-1.5 py-0.5 text-[10px]',
                    chatStore.enableWebSearch
                      ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
                      : 'bg-neutral-100 text-neutral-400 dark:bg-neutral-800',
                  ]"
                >
                  {{ chatStore.enableWebSearch ? '开' : '关' }}
                </span>
              </button>

              <button
                type="button"
                class="flex w-full items-center justify-between rounded-xl px-3 py-2 text-left text-xs text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
                @click="handleToggleImageGen"
              >
                <span class="flex items-center gap-2.5">
                  <svg class="h-4 w-4 text-neutral-500" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="3" y="3" width="18" height="18" rx="2" />
                    <circle cx="8.5" cy="8.5" r="1.5" />
                    <polyline points="21 15 16 10 5 21" />
                  </svg>
                  <span>生成图片（同步画廊）</span>
                </span>
                <span
                  :class="[
                    'rounded-full px-1.5 py-0.5 text-[10px]',
                    chatStore.enableImageGen
                      ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
                      : 'bg-neutral-100 text-neutral-400 dark:bg-neutral-800',
                  ]"
                >
                  {{ chatStore.enableImageGen ? '开' : '关' }}
                </span>
              </button>

              <button
                type="button"
                class="flex w-full items-center justify-between rounded-xl px-3 py-2 text-left text-xs text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
                @click="handleToggleTemporary"
              >
                <span class="flex items-center gap-2.5">
                  <svg class="h-4 w-4 text-neutral-500" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94" />
                    <path d="M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19" />
                    <line x1="1" y1="1" x2="23" y2="23" />
                  </svg>
                  <span>无痕临时对话</span>
                </span>
                <span
                  :class="[
                    'rounded-full px-1.5 py-0.5 text-[10px]',
                    chatStore.temporaryMode
                      ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
                      : 'bg-neutral-100 text-neutral-400 dark:bg-neutral-800',
                  ]"
                >
                  {{ chatStore.temporaryMode ? '开' : '关' }}
                </span>
              </button>
              </div>
            </Teleport>
          </div>

          <!-- Grouped Model Picker Trigger & Popover -->
          <div class="relative" data-model-picker>
            <button
              ref="modelBtnRef"
              type="button"
              class="inline-flex max-w-[240px] items-center gap-1.5 rounded-full border border-neutral-200 px-3 py-1 text-xs text-neutral-700 transition-colors hover:bg-neutral-100 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-neutral-700"
              @click="handleModelButtonClick"
            >
              <span class="truncate font-medium">
                {{ providerStore.selectedModel ? providerStore.selectedModel.id : '配置 API 与模型' }}
              </span>
              <span
                v-if="providerStore.selectedFreeProviderCode"
                class="shrink-0 rounded border border-neutral-300 px-1 py-0.5 text-[9px] leading-none text-neutral-600 dark:border-neutral-600 dark:text-neutral-300"
              >
                免费
              </span>
              <span
                v-if="providerStore.selectedModel?.supportsReasoning"
                class="shrink-0 rounded bg-neutral-900 px-1 py-0.5 text-[9px] leading-none text-white dark:bg-neutral-100 dark:text-neutral-900"
              >
                推理
              </span>
              <svg class="h-3.5 w-3.5 shrink-0 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <polyline points="6 9 12 15 18 9" />
              </svg>
            </button>

            <Teleport to="body">
              <div
                v-if="modelPickerOpen"
                data-model-picker
                data-model-picker-popover
                :style="modelPopoverStyle"
                class="fixed z-[60] w-80 overflow-hidden rounded-2xl border border-neutral-200 bg-white shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark"
              >
              <div class="max-h-72 overflow-y-auto">
                <!-- Personal API Models (Authenticated Only) -->
                <template v-if="authStore.isAuthenticated && providerStore.chatModels.length > 0">
                  <div class="flex items-center justify-between border-b border-neutral-100 bg-surface-subtle/60 px-3 py-1.5 text-[11px] text-neutral-500 dark:border-neutral-700/80 dark:bg-surface-dark/50 dark:text-neutral-400">
                    <span class="truncate">我的 API · {{ providerStore.activeProvider?.providerName }}</span>
                    <span>{{ providerStore.chatModels.length }}</span>
                  </div>
                  <div class="divide-y divide-neutral-100 dark:divide-neutral-800">
                    <button
                      v-for="model in providerStore.chatModels"
                      :key="`custom_${model.id}`"
                      type="button"
                      :class="[
                        'flex w-full items-center justify-between gap-2 px-3 py-2 text-left text-xs transition-colors',
                        !providerStore.selectedFreeProviderCode && providerStore.selectedModelId === model.id
                          ? 'bg-neutral-100 font-medium text-neutral-950 dark:bg-neutral-800 dark:text-white'
                          : 'text-neutral-700 hover:bg-neutral-50 dark:text-neutral-200 dark:hover:bg-neutral-800/60',
                      ]"
                      @click="pickCustomModel(model.id)"
                    >
                      <span class="truncate font-mono text-[11px]">{{ model.id }}</span>
                      <span class="flex shrink-0 items-center gap-1">
                        <span
                          v-for="cap in model.caps"
                          :key="cap"
                          :class="[
                            'rounded px-1.5 py-0.5 text-[10px]',
                            cap === '推理'
                              ? 'bg-neutral-900 text-white dark:bg-neutral-100 dark:text-neutral-900'
                              : 'bg-neutral-100 text-neutral-500 dark:bg-neutral-700 dark:text-neutral-300',
                          ]"
                        >
                          {{ cap }}
                        </span>
                      </span>
                    </button>
                  </div>
                </template>

                <!-- Built-in Free Default Providers (Guest Locked to Primary Default) -->
                <template v-for="fp in providerStore.defaultFreeProviders" :key="fp.providerCode">
                  <div class="flex items-center justify-between border-y border-neutral-100 bg-surface-subtle/60 px-3 py-1.5 text-[11px] text-neutral-500 dark:border-neutral-700/80 dark:bg-surface-dark/50 dark:text-neutral-400">
                    <span class="truncate">{{ fp.providerName }}</span>
                    <span>免费</span>
                  </div>
                  <div class="divide-y divide-neutral-100 dark:divide-neutral-800">
                    <button
                      v-for="model in fp.models"
                      :key="`${fp.providerCode}_${model.id}`"
                      type="button"
                      :class="[
                        'flex w-full items-center justify-between gap-2 px-3 py-2 text-left text-xs transition-colors',
                        !authStore.isAuthenticated && !providerStore.isPrimaryDefaultModel(fp.providerCode, model.id)
                          ? 'cursor-pointer text-neutral-400 opacity-55 hover:bg-neutral-50 dark:text-neutral-500 dark:hover:bg-neutral-800/40'
                          : providerStore.selectedFreeProviderCode === fp.providerCode && providerStore.selectedModelId === model.id
                            ? 'bg-neutral-100 font-medium text-neutral-950 dark:bg-neutral-800 dark:text-white'
                            : 'text-neutral-700 hover:bg-neutral-50 dark:text-neutral-200 dark:hover:bg-neutral-800/60',
                      ]"
                      :title="
                        !authStore.isAuthenticated && !providerStore.isPrimaryDefaultModel(fp.providerCode, model.id)
                          ? '未登录用户仅可使用默认模型，点击登录解锁'
                          : model.id
                      "
                      @click="pickFreeModel(fp.providerCode, model.id)"
                    >
                      <span class="flex min-w-0 items-center gap-1.5">
                        <svg
                          v-if="!authStore.isAuthenticated && !providerStore.isPrimaryDefaultModel(fp.providerCode, model.id)"
                          class="h-3 w-3 shrink-0 text-neutral-400"
                          viewBox="0 0 24 24"
                          fill="none"
                          stroke="currentColor"
                          stroke-width="1.8"
                          stroke-linecap="round"
                          stroke-linejoin="round"
                        >
                          <rect x="3" y="11" width="18" height="11" rx="2" />
                          <path d="M7 11V7a5 5 0 0 1 10 0v4" />
                        </svg>
                        <span class="truncate font-mono text-[11px]">{{ model.id }}</span>
                      </span>
                      <span class="flex shrink-0 items-center gap-1">
                        <span
                          v-if="providerStore.isPrimaryDefaultModel(fp.providerCode, model.id)"
                          class="rounded border border-neutral-300 px-1 py-0.5 text-[10px] text-neutral-600 dark:border-neutral-600 dark:text-neutral-300"
                        >
                          默认
                        </span>
                        <span
                          v-for="cap in model.caps"
                          :key="cap"
                          :class="[
                            'rounded px-1.5 py-0.5 text-[10px]',
                            cap === '推理'
                              ? 'bg-neutral-900 text-white dark:bg-neutral-100 dark:text-neutral-900'
                              : 'bg-neutral-100 text-neutral-500 dark:bg-neutral-700 dark:text-neutral-300',
                          ]"
                        >
                          {{ cap }}
                        </span>
                      </span>
                    </button>
                  </div>
                </template>
              </div>

              <div class="border-t border-neutral-100 p-2 dark:border-neutral-700/80">
                <button
                  type="button"
                  class="flex w-full items-center justify-center gap-1.5 rounded-xl py-1.5 text-xs text-neutral-600 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-300 dark:hover:bg-neutral-700 dark:hover:text-white"
                  @click="openSettingsFromPicker"
                >
                  <span>{{ authStore.isAuthenticated ? '管理 API 配置与刷新模型' : '登录后解锁更多模型与个人 API' }}</span>
                </button>
              </div>
              </div>
            </Teleport>
          </div>
        </div>

        <!-- Right Controls: Reasoning Effort Slider Popover + Voice + Send/Stop -->
        <div class="flex items-center gap-2">
          <ReasoningEffortControl
            :model-value="providerStore.reasoningEffort"
            :disabled="reasoningDisabled"
            :model-name="providerStore.selectedModel?.id"
            @update:model-value="providerStore.setReasoningEffort($event)"
          />

          <!-- Offline Local Live ASR Microphone Button -->
          <button
            type="button"
            data-voice-trigger
            :disabled="voiceState === 'flushing'"
            :title="
              voiceState === 'flushing'
                ? '正在收尾最后一句…'
                : voiceState === 'recording'
                  ? '点击关闭麦克风 (Esc)'
                  : '点击开麦，边说边实时转文字'
            "
            :class="[
              'inline-flex h-8 w-8 items-center justify-center rounded-full border transition-colors disabled:cursor-wait disabled:opacity-60',
              voiceState === 'recording'
                ? 'border-neutral-900 bg-neutral-900 text-white dark:border-white dark:bg-white dark:text-neutral-900'
                : 'border-neutral-200 text-neutral-600 hover:bg-neutral-100 dark:border-neutral-600 dark:text-neutral-300 dark:hover:bg-neutral-700',
            ]"
            @click="toggleSpeechInput"
          >
            <svg
              v-if="voiceState === 'flushing'"
              class="h-3.5 w-3.5 animate-spin"
              viewBox="0 0 24 24"
              fill="none"
            >
              <circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="3" />
              <path class="opacity-90" fill="currentColor" d="M4 12a8 8 0 0 1 8-8v3a5 5 0 0 0-5 5H4z" />
            </svg>
            <svg
              v-else-if="voiceState === 'recording'"
              class="h-3.5 w-3.5"
              viewBox="0 0 24 24"
              fill="currentColor"
            >
              <rect x="6" y="6" width="12" height="12" rx="2.5" />
            </svg>
            <svg
              v-else
              class="h-4 w-4"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.6"
              stroke-linecap="round"
              stroke-linejoin="round"
            >
              <path d="M12 1a3 3 0 0 0-3 3v8a3 3 0 0 0 6 0V4a3 3 0 0 0-3-3z" />
              <path d="M19 10v2a7 7 0 0 1-14 0v-2" />
              <line x1="12" y1="19" x2="12" y2="23" />
              <line x1="8" y1="23" x2="16" y2="23" />
            </svg>
          </button>

          <!-- Stop Button (shown while streaming) -->
          <button
            v-if="chatStore.streaming"
            type="button"
            :class="[
              'inline-flex h-8 w-8 items-center justify-center rounded-full transition-colors',
              canSend
                ? 'border border-neutral-300 text-neutral-700 hover:bg-neutral-100 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-neutral-700'
                : 'bg-neutral-900 text-white hover:opacity-90 dark:bg-white dark:text-neutral-900',
            ]"
            title="立即中止生成"
            @click="chatStore.stopStreaming()"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="currentColor">
              <rect x="6" y="6" width="12" height="12" rx="2" />
            </svg>
          </button>

          <!-- Send Button (always active when input is non-empty, interrupts active stream if needed) -->
          <button
            v-if="!chatStore.streaming || canSend"
            type="button"
            :disabled="!canSend"
            class="inline-flex h-8 w-8 items-center justify-center rounded-full bg-neutral-900 text-white transition-opacity hover:opacity-90 disabled:cursor-not-allowed disabled:opacity-35 dark:bg-white dark:text-neutral-900"
            :title="chatStore.streaming ? '中止当前生成并立即发送' : '发送消息'"
            @click="handleSend"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <line x1="12" y1="19" x2="12" y2="5" />
              <polyline points="5 12 12 5 19 12" />
            </svg>
          </button>
        </div>
      </div>
    </div>

    <!-- Subtle Guest Quota Caption -->
    <p
      v-if="!authStore.isAuthenticated && chatStore.guestRemaining !== null"
      class="mt-2 text-center text-[11px] text-neutral-400 dark:text-neutral-500"
    >
      游客今日剩余体验轮数：{{ chatStore.guestRemaining }} 轮（对话不写入数据库）·
      <button
        type="button"
        class="underline underline-offset-2 hover:text-neutral-700 dark:hover:text-neutral-200"
        @click="authStore.openModal('login')"
      >
        登录解除限制
      </button>
    </p>

    <!-- Fullscreen Image Lightbox -->
    <Teleport to="body">
      <Transition
        enter-active-class="transition duration-150 ease-out"
        enter-from-class="opacity-0"
        enter-to-class="opacity-100"
        leave-active-class="transition duration-100 ease-in"
        leave-from-class="opacity-100"
        leave-to-class="opacity-0"
      >
        <div
          v-if="lightboxImage"
          class="fixed inset-0 z-50 flex flex-col items-center justify-center bg-black/80 p-6 backdrop-blur-sm"
          @click.self="closeLightbox"
        >
          <button
            type="button"
            class="fixed right-5 top-5 inline-flex h-9 w-9 items-center justify-center rounded-full bg-white/15 text-white transition-colors hover:bg-white/25"
            title="关闭预览 (Esc)"
            @click="closeLightbox"
          >
            <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <line x1="18" y1="6" x2="6" y2="18" />
              <line x1="6" y1="6" x2="18" y2="18" />
            </svg>
          </button>

          <img
            :src="lightboxImage.src"
            :alt="lightboxImage.name"
            class="max-h-[84vh] max-w-[90vw] rounded-xl object-contain shadow-2xl"
          />

          <p class="mt-3 max-w-[80vw] truncate text-xs text-white/75">
            {{ lightboxImage.name }}
          </p>
        </div>
      </Transition>
    </Teleport>
      </div>
    </div>

    <!-- Sandboxed Live Code Preview Side Drawer (Artifacts / Canvas Style) -->
    <CodePreviewDrawer
      v-if="activePreview"
      :artifact="activePreview"
      :width-px="previewWidthPx"
      :streaming="chatStore.streaming"
      @update:width-px="previewWidthPx = $event"
      @update:code="handlePreviewCodeEdit"
      @fix-errors="handleFixPreviewErrors"
      @close="activePreview = null"
    />

    <!-- Headless Browser Use Live Viewport Side Drawer -->
    <BrowserLiveDrawer
      v-else-if="chatStore.activeBrowserMessageKey && activeBrowserFrames.length > 0"
      :frames="activeBrowserFrames"
      :width-px="browserWidthPx"
      :streaming="chatStore.streaming"
      @update:width-px="browserWidthPx = $event"
      @stop="chatStore.stopStreaming()"
      @close="chatStore.closeBrowserDrawer()"
    />
  </div>
</template>

<style scoped>
.welcome-canopy-glow {
  background: radial-gradient(
    ellipse 56% 52% at 50% 50%,
    rgba(125, 211, 252, 0.24) 0%,
    rgba(199, 210, 254, 0.12) 42%,
    transparent 70%
  );
  animation: welcome-canopy-breathe 9s ease-in-out infinite;
}

:global(.dark) .welcome-canopy-glow {
  background: radial-gradient(
    ellipse 58% 52% at 50% 50%,
    rgba(56, 189, 248, 0.115) 0%,
    rgba(129, 140, 248, 0.055) 36%,
    rgba(30, 41, 59, 0.02) 56%,
    transparent 70%
  );
}

.welcome-dot-grid {
  background-image: radial-gradient(rgba(15, 23, 42, 0.09) 1px, transparent 1px);
  background-size: 24px 24px;
  -webkit-mask-image: radial-gradient(ellipse 52% 46% at 50% 42%, rgba(0, 0, 0, 0.92) 8%, transparent 72%);
  mask-image: radial-gradient(ellipse 52% 46% at 50% 42%, rgba(0, 0, 0, 0.92) 8%, transparent 72%);
}

:global(.dark) .welcome-dot-grid {
  background-image: radial-gradient(rgba(186, 230, 253, 0.15) 1px, transparent 1px);
}

@keyframes welcome-canopy-breathe {
  0%, 100% {
    opacity: 0.84;
    transform: translate(-50%, -50%) scale(1);
  }
  50% {
    opacity: 1;
    transform: translate(-50%, -50%) scale(1.045);
  }
}

@media (prefers-reduced-motion: reduce) {
  .welcome-canopy-glow {
    animation: none;
  }
}
</style>
