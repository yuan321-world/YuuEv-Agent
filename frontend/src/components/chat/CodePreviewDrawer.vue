<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { buildSandboxedSrcdoc, type CodePreviewArtifact } from '@/utils/codePreview'

interface PreviewRuntimeError {
  id: number
  message: string
}

const props = defineProps<{
  artifact: CodePreviewArtifact
  widthPx: number
  streaming?: boolean
}>()

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'update:widthPx', nextWidth: number): void
  (e: 'update:code', nextCode: string): void
  (e: 'fixErrors', errors: string[], currentCode: string): void
}>()

const activeTab = ref<'preview' | 'source'>('preview')
const fullscreen = ref(false)
const editableCode = ref(props.artifact.code)
const renderedCode = ref(props.artifact.code)
const runRevision = ref(0)
const copiedSource = ref(false)
const resizing = ref(false)
const errorsExpanded = ref(true)
const runtimeErrors = ref<PreviewRuntimeError[]>([])
const iframeRef = ref<HTMLIFrameElement | null>(null)

let debounceTimer: number | null = null
let errorSeq = 0
let dragStartX = 0
let dragStartWidth = 0

const channelToken = ref(`pv_${Math.random().toString(36).slice(2, 12)}`)

const sandboxedSrcdoc = computed<string>(() => {
  return buildSandboxedSrcdoc(renderedCode.value, props.artifact.language, channelToken.value)
})

const triggerReload = (): void => {
  runtimeErrors.value = []
  channelToken.value = `pv_${Math.random().toString(36).slice(2, 12)}`
  runRevision.value += 1
}

const handleSourceInput = (): void => {
  emit('update:code', editableCode.value)
  if (debounceTimer !== null) {
    window.clearTimeout(debounceTimer)
  }
  debounceTimer = window.setTimeout(() => {
    renderedCode.value = editableCode.value
    triggerReload()
  }, 360)
}

const copySourceCode = async (): Promise<void> => {
  try {
    await navigator.clipboard.writeText(editableCode.value)
    copiedSource.value = true
    window.setTimeout(() => {
      copiedSource.value = false
    }, 1800)
  } catch {
    // Clipboard unavailable
  }
}

const downloadArtifact = (): void => {
  const ext = props.artifact.language === 'svg' ? 'svg' : 'html'
  const mime = props.artifact.language === 'svg' ? 'image/svg+xml;charset=utf-8' : 'text/html;charset=utf-8'
  const safeBase = props.artifact.title
    .replace(/[\\/:*?"<>|]+/g, '_')
    .replace(/\s+/g, '_')
    .slice(0, 36) || 'yuuev_preview'
  const blob = new Blob([editableCode.value], { type: mime })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `${safeBase}.${ext}`
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}

const handleAskAiFix = (): void => {
  if (runtimeErrors.value.length === 0) return
  const list = runtimeErrors.value.map((e) => e.message)
  emit('fixErrors', list, editableCode.value)
}

const handlePreviewMessage = (event: MessageEvent): void => {
  if (!iframeRef.value || event.source !== iframeRef.value.contentWindow) {
    return
  }
  const data = event.data as Record<string, unknown> | null
  if (!data || data.__yuuevPreview !== true || data.token !== channelToken.value) {
    return
  }
  const msg = typeof data.message === 'string' ? data.message.trim() : ''
  if (!msg) return
  // Deduplicate adjacent identical errors
  const last = runtimeErrors.value[runtimeErrors.value.length - 1]
  if (last && last.message === msg) return
  errorSeq += 1
  runtimeErrors.value = [...runtimeErrors.value.slice(-19), { id: errorSeq, message: msg }]
}

const onResizePointerDown = (event: PointerEvent): void => {
  if (fullscreen.value) return
  event.preventDefault()
  resizing.value = true
  dragStartX = event.clientX
  dragStartWidth = props.widthPx
  window.addEventListener('pointermove', onResizePointerMove)
  window.addEventListener('pointerup', onResizePointerUp)
}

const onResizePointerMove = (event: PointerEvent): void => {
  if (!resizing.value) return
  const delta = dragStartX - event.clientX
  const maxWidth = Math.max(420, Math.floor(window.innerWidth * 0.72))
  const next = Math.min(maxWidth, Math.max(360, Math.round(dragStartWidth + delta)))
  emit('update:widthPx', next)
}

const onResizePointerUp = (): void => {
  resizing.value = false
  window.removeEventListener('pointermove', onResizePointerMove)
  window.removeEventListener('pointerup', onResizePointerUp)
}

const handleKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape' && fullscreen.value) {
    fullscreen.value = false
  }
}

watch(
  () => props.artifact.id,
  () => {
    editableCode.value = props.artifact.code
    renderedCode.value = props.artifact.code
    activeTab.value = 'preview'
    triggerReload()
  }
)

watch(
  () => props.artifact.code,
  (nextCode) => {
    if (nextCode !== editableCode.value) {
      editableCode.value = nextCode
      renderedCode.value = nextCode
      triggerReload()
    }
  }
)

onMounted(() => {
  window.addEventListener('message', handlePreviewMessage)
  window.addEventListener('keydown', handleKeydown)
})

onUnmounted(() => {
  if (debounceTimer !== null) {
    window.clearTimeout(debounceTimer)
  }
  window.removeEventListener('message', handlePreviewMessage)
  window.removeEventListener('keydown', handleKeydown)
  window.removeEventListener('pointermove', onResizePointerMove)
  window.removeEventListener('pointerup', onResizePointerUp)
})
</script>

<template>
  <aside
    :style="fullscreen ? undefined : { '--preview-w': `${widthPx}px` }"
    :class="[
      'relative flex shrink-0 flex-col border-l border-neutral-200 bg-white dark:border-neutral-800 dark:bg-surface-dark',
      fullscreen
        ? 'fixed inset-0 z-50 w-screen border-l-0'
        : 'fixed inset-0 z-40 w-full lg:static lg:z-auto lg:h-full lg:w-[var(--preview-w)]',
    ]"
  >
    <!-- Desktop Drag-to-Resize Handle -->
    <div
      v-if="!fullscreen"
      class="absolute inset-y-0 -left-1 z-20 hidden w-2 cursor-col-resize items-center justify-center transition-colors hover:bg-neutral-400/25 lg:flex"
      title="拖拽调整预览宽度"
      @pointerdown="onResizePointerDown"
    />

    <!-- Minimalist Top Toolbar -->
    <div class="flex h-12 shrink-0 items-center justify-between gap-2 border-b border-neutral-200/80 px-3.5 dark:border-neutral-800">
      <div class="flex min-w-0 items-center gap-2">
        <span class="truncate text-xs font-semibold text-neutral-900 dark:text-neutral-100">
          {{ artifact.title }}
        </span>
        <span class="shrink-0 rounded border border-neutral-200 bg-surface-subtle px-1.5 py-0.5 font-mono text-[10px] uppercase text-neutral-500 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-400">
          {{ artifact.language }}
        </span>
        <span
          v-if="streaming"
          class="inline-flex shrink-0 items-center gap-1 text-[10px] text-neutral-400"
        >
          <span class="h-1.5 w-1.5 animate-pulse rounded-full bg-neutral-500 dark:bg-neutral-400" />
          <span>更新中</span>
        </span>
      </div>

      <div class="flex shrink-0 items-center gap-1">
        <!-- Preview / Source Segmented Toggle -->
        <div class="mr-1 inline-flex rounded-full border border-neutral-200 bg-surface-subtle/80 p-0.5 dark:border-neutral-700 dark:bg-neutral-800/80">
          <button
            type="button"
            :class="[
              'rounded-full px-2.5 py-0.5 text-[11px] font-medium transition-colors',
              activeTab === 'preview'
                ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
                : 'text-neutral-600 hover:text-neutral-900 dark:text-neutral-300 dark:hover:text-white',
            ]"
            @click="activeTab = 'preview'"
          >
            预览
          </button>
          <button
            type="button"
            :class="[
              'rounded-full px-2.5 py-0.5 text-[11px] font-medium transition-colors',
              activeTab === 'source'
                ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
                : 'text-neutral-600 hover:text-neutral-900 dark:text-neutral-300 dark:hover:text-white',
            ]"
            @click="activeTab = 'source'"
          >
            源码
          </button>
        </div>

        <!-- Reload / Restart Sandbox -->
        <button
          type="button"
          class="inline-flex h-7 w-7 items-center justify-center rounded-lg text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
          title="重新运行"
          @click="triggerReload"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <polyline points="23 4 23 10 17 10" />
            <path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10" />
          </svg>
        </button>

        <!-- Download File -->
        <button
          type="button"
          class="inline-flex h-7 w-7 items-center justify-center rounded-lg text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
          :title="`下载 .${artifact.language} 文件`"
          @click="downloadArtifact"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
            <polyline points="7 10 12 15 17 10" />
            <line x1="12" y1="15" x2="12" y2="3" />
          </svg>
        </button>

        <!-- Fullscreen Toggle -->
        <button
          type="button"
          class="inline-flex h-7 w-7 items-center justify-center rounded-lg text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
          :title="fullscreen ? '退出全屏 (Esc)' : '全屏操作'"
          @click="fullscreen = !fullscreen"
        >
          <svg v-if="!fullscreen" class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <polyline points="15 3 21 3 21 9" />
            <polyline points="9 21 3 21 3 15" />
            <line x1="21" y1="3" x2="14" y2="10" />
            <line x1="3" y1="21" x2="10" y2="14" />
          </svg>
          <svg v-else class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <polyline points="4 14 10 14 10 20" />
            <polyline points="20 10 14 10 14 4" />
            <line x1="14" y1="10" x2="21" y2="3" />
            <line x1="3" y1="21" x2="10" y2="14" />
          </svg>
        </button>

        <!-- Close Drawer -->
        <button
          type="button"
          class="inline-flex h-7 w-7 items-center justify-center rounded-lg text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
          title="关闭预览"
          @click="emit('close')"
        >
          <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <line x1="18" y1="6" x2="6" y2="18" />
            <line x1="6" y1="6" x2="18" y2="18" />
          </svg>
        </button>
      </div>
    </div>

    <!-- Main Body: Live Sandboxed Preview OR Editable Source -->
    <div class="relative min-h-0 flex-1 bg-white dark:bg-neutral-950">
      <!-- Live Sandbox Iframe (strictly without allow-same-origin for XSS isolation) -->
      <div v-show="activeTab === 'preview'" class="relative h-full w-full">
        <iframe
          ref="iframeRef"
          :key="runRevision"
          :srcdoc="sandboxedSrcdoc"
          sandbox="allow-scripts allow-forms allow-modals allow-popups"
          referrerpolicy="no-referrer"
          class="h-full w-full border-0 bg-white"
          title="YuuEv 代码实时沙盒预览"
        />
        <!-- Pointer shield during drag resize so iframe doesn't capture pointermove -->
        <div v-if="resizing" class="absolute inset-0 z-10 cursor-col-resize" />
      </div>

      <!-- Editable Source Code Panel -->
      <div v-show="activeTab === 'source'" class="flex h-full flex-col bg-neutral-50 dark:bg-neutral-900">
        <div class="flex items-center justify-between border-b border-neutral-200/80 px-3.5 py-1.5 text-[11px] text-neutral-500 dark:border-neutral-800 dark:text-neutral-400">
          <span>支持实时编辑，修改后自动刷新右侧沙盒</span>
          <button
            type="button"
            class="rounded-md px-2 py-0.5 text-[11px] font-medium text-neutral-700 hover:bg-neutral-200/70 dark:text-neutral-200 dark:hover:bg-neutral-800"
            @click="copySourceCode"
          >
            {{ copiedSource ? '已复制' : '复制源码' }}
          </button>
        </div>
        <textarea
          v-model="editableCode"
          spellcheck="false"
          class="min-h-0 flex-1 resize-none bg-transparent p-4 font-mono text-xs leading-6 text-neutral-800 focus:outline-none dark:text-neutral-200"
          @input="handleSourceInput"
        />
      </div>
    </div>

    <!-- Runtime Error Console Bar (only shown when sandbox emits errors) -->
    <div
      v-if="runtimeErrors.length > 0"
      class="shrink-0 border-t border-red-200 bg-red-50/90 px-3.5 py-2 text-xs dark:border-red-900/60 dark:bg-red-950/40"
    >
      <div class="flex items-center justify-between gap-2">
        <button
          type="button"
          class="inline-flex items-center gap-1.5 font-medium text-red-700 dark:text-red-300"
          @click="errorsExpanded = !errorsExpanded"
        >
          <span class="h-1.5 w-1.5 rounded-full bg-red-600 dark:bg-red-400" />
          <span>沙盒运行报错（{{ runtimeErrors.length }}）</span>
        </button>

        <div class="flex items-center gap-2">
          <button
            type="button"
            class="rounded-full bg-red-700 px-2.5 py-0.5 text-[11px] font-medium text-white transition-opacity hover:opacity-90 dark:bg-red-500"
            @click="handleAskAiFix"
          >
            让 AI 修复
          </button>
          <button
            type="button"
            class="text-[11px] text-red-600/80 hover:text-red-800 dark:text-red-300/80 dark:hover:text-red-200"
            @click="runtimeErrors = []"
          >
            清空
          </button>
        </div>
      </div>

      <ul
        v-if="errorsExpanded"
        class="mt-1.5 max-h-24 space-y-1 overflow-y-auto font-mono text-[11px] text-red-700/90 dark:text-red-300/90"
      >
        <li v-for="err in runtimeErrors" :key="err.id" class="break-all">
          {{ err.message }}
        </li>
      </ul>
    </div>

    <!-- Subtle Sandbox Security Footer -->
    <div class="flex shrink-0 items-center justify-between border-t border-neutral-200/80 px-3.5 py-1.5 text-[10px] text-neutral-400 dark:border-neutral-800 dark:text-neutral-500">
      <span>独立安全沙盒运行（隔离主站凭据与存储）</span>
      <span>可直接点击或键盘交互</span>
    </div>
  </aside>
</template>
