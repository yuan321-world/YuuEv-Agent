<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import type { SseBrowserFramePayload } from '@/types/api'

const props = defineProps<{
  frames: SseBrowserFramePayload[]
  widthPx: number
  streaming?: boolean
}>()

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'stop'): void
  (e: 'update:widthPx', nextWidth: number): void
}>()

const fullscreen = ref(false)
const resizing = ref(false)
const followLive = ref(true)
const selectedIdx = ref(0)
const historyExpanded = ref(false)

let dragStartX = 0
let dragStartWidth = 0

const activeFrame = computed<SseBrowserFramePayload | null>(() => {
  if (props.frames.length === 0) return null
  const idx = Math.min(Math.max(0, selectedIdx.value), props.frames.length - 1)
  return props.frames[idx] ?? null
})

const latestFrame = computed<SseBrowserFramePayload | null>(() => {
  if (props.frames.length === 0) return null
  return props.frames[props.frames.length - 1] ?? null
})

const isLiveRunning = computed(() => {
  return Boolean(props.streaming && latestFrame.value?.status === 'running')
})

const statusLabel = computed(() => {
  const st = latestFrame.value?.status
  if (isLiveRunning.value) return '浏览器实时运行中'
  if (st === 'blocked') return '安全护栏已暂停'
  if (st === 'stopped') return '已手动停止'
  if (st === 'error') return '执行异常'
  return '本次浏览已完成'
})

const hasValidHttpUrl = computed(() => {
  const u = activeFrame.value?.url ?? ''
  return u.startsWith('http://') || u.startsWith('https://')
})

const selectStep = (idx: number): void => {
  selectedIdx.value = idx
  followLive.value = idx === props.frames.length - 1
}

const jumpToLive = (): void => {
  followLive.value = true
  selectedIdx.value = Math.max(0, props.frames.length - 1)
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
  const maxWidth = Math.max(460, Math.floor(window.innerWidth * 0.72))
  const next = Math.min(maxWidth, Math.max(380, Math.round(dragStartWidth + delta)))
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
  () => props.frames.length,
  (len) => {
    if (len === 0) {
      selectedIdx.value = 0
      followLive.value = true
      return
    }
    if (followLive.value) {
      selectedIdx.value = len - 1
    }
  },
  { immediate: true }
)

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleKeydown)
  window.removeEventListener('pointermove', onResizePointerMove)
  window.removeEventListener('pointerup', onResizePointerUp)
})
</script>

<template>
  <aside
    :class="[
      'flex shrink-0 flex-col border-l border-neutral-200/90 bg-white dark:border-neutral-800 dark:bg-surface-dark',
      fullscreen ? 'fixed inset-0 z-50 border-l-0' : 'relative h-full',
    ]"
    :style="fullscreen ? undefined : { width: `${widthPx}px` }"
  >
    <!-- Left Drag Resize Handle -->
    <div
      v-if="!fullscreen"
      class="group absolute inset-y-0 -left-1 z-20 w-2 cursor-col-resize"
      title="左右拖拽调整浏览器视窗宽度"
      @pointerdown="onResizePointerDown"
    >
      <div
        :class="[
          'mx-auto h-full w-0.5 transition-colors',
          resizing
            ? 'bg-neutral-900 dark:bg-white'
            : 'bg-transparent group-hover:bg-neutral-300 dark:group-hover:bg-neutral-600',
        ]"
      />
    </div>

    <!-- Top Chrome Header -->
    <div class="flex shrink-0 items-center justify-between gap-2 border-b border-neutral-200/80 px-3.5 py-2.5 dark:border-neutral-800">
      <div class="flex min-w-0 items-center gap-2">
        <span
          :class="[
            'inline-block h-2 w-2 shrink-0 rounded-full',
            isLiveRunning
              ? 'animate-pulse bg-emerald-500'
              : latestFrame?.status === 'blocked'
                ? 'bg-amber-500'
                : latestFrame?.status === 'error'
                  ? 'bg-red-500'
                  : 'bg-neutral-400 dark:bg-neutral-500',
          ]"
        />
        <span class="truncate text-xs font-medium text-neutral-900 dark:text-neutral-100">
          {{ statusLabel }}
        </span>
        <span
          v-if="activeFrame"
          class="shrink-0 rounded-full border border-neutral-200 bg-surface-subtle px-2 py-0.5 font-mono text-[10px] text-neutral-600 dark:border-neutral-700 dark:bg-surface-elevatedDark dark:text-neutral-300"
        >
          {{ activeFrame.step }} / {{ activeFrame.maxSteps || 12 }}
        </span>
      </div>

      <div class="flex shrink-0 items-center gap-1">
        <button
          v-if="isLiveRunning"
          type="button"
          class="inline-flex items-center gap-1 rounded-full border border-red-200 bg-red-50 px-2.5 py-1 text-[11px] font-medium text-red-600 transition-colors hover:bg-red-100 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300 dark:hover:bg-red-950/70"
          title="立即中止浏览器操作"
          @click="emit('stop')"
        >
          <svg class="h-3 w-3" viewBox="0 0 24 24" fill="currentColor">
            <rect x="6" y="6" width="12" height="12" rx="2" />
          </svg>
          <span>停止</span>
        </button>

        <a
          v-if="hasValidHttpUrl"
          :href="activeFrame?.url"
          target="_blank"
          rel="noopener noreferrer"
          class="inline-flex h-7 w-7 items-center justify-center rounded-lg text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
          title="在新标签页打开当前网址"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
            <path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6" />
            <polyline points="15 3 21 3 21 9" />
            <line x1="10" y1="14" x2="21" y2="3" />
          </svg>
        </a>

        <button
          type="button"
          class="inline-flex h-7 w-7 items-center justify-center rounded-lg text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
          :title="fullscreen ? '退出全屏 (Esc)' : '全屏查看'"
          @click="fullscreen = !fullscreen"
        >
          <svg
            v-if="!fullscreen"
            class="h-3.5 w-3.5"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.7"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <polyline points="15 3 21 3 21 9" />
            <polyline points="9 21 3 21 3 15" />
            <line x1="21" y1="3" x2="14" y2="10" />
            <line x1="3" y1="21" x2="10" y2="14" />
          </svg>
          <svg
            v-else
            class="h-3.5 w-3.5"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.7"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <polyline points="4 14 10 14 10 20" />
            <polyline points="20 10 14 10 14 4" />
            <line x1="14" y1="10" x2="21" y2="3" />
            <line x1="3" y1="21" x2="10" y2="14" />
          </svg>
        </button>

        <button
          type="button"
          class="inline-flex h-7 w-7 items-center justify-center rounded-lg text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
          title="收起浏览器直播面板"
          @click="emit('close')"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <line x1="18" y1="6" x2="6" y2="18" />
            <line x1="6" y1="6" x2="18" y2="18" />
          </svg>
        </button>
      </div>
    </div>

    <!-- Read-Only Browser Address Bar -->
    <div class="flex shrink-0 items-center gap-2 border-b border-neutral-200/70 bg-surface-subtle/60 px-3.5 py-2 dark:border-neutral-800 dark:bg-surface-sidebarDark/60">
      <div class="flex min-w-0 flex-1 items-center gap-1.5 rounded-full border border-neutral-200/90 bg-white px-3 py-1 text-[11px] text-neutral-600 dark:border-neutral-700/80 dark:bg-surface-dark dark:text-neutral-300">
        <svg class="h-3 w-3 shrink-0 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="12" cy="12" r="10" />
          <line x1="2" y1="12" x2="22" y2="12" />
          <path d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z" />
        </svg>
        <span class="truncate font-mono" :title="activeFrame?.url || ''">
          {{ activeFrame?.url || 'about:blank' }}
        </span>
      </div>
      <span
        v-if="activeFrame?.title"
        class="hidden max-w-[140px] truncate text-[11px] text-neutral-400 sm:inline"
        :title="activeFrame.title"
      >
        {{ activeFrame.title }}
      </span>
    </div>

    <!-- Live Screenshot Viewport -->
    <div class="relative flex min-h-0 flex-1 items-center justify-center overflow-hidden bg-neutral-100/80 p-3 dark:bg-neutral-950/70">
      <div
        v-if="activeFrame?.screenshot"
        class="relative flex max-h-full max-w-full items-center justify-center overflow-hidden rounded-xl border border-neutral-200/90 bg-white shadow-sm dark:border-neutral-700/80 dark:bg-neutral-900"
      >
        <img
          :src="activeFrame.screenshot"
          :alt="activeFrame.title || '无头浏览器实时画面'"
          class="block max-h-[calc(100vh-260px)] max-w-full select-none object-contain"
        />

        <!-- Click / Type Highlight Target Indicator -->
        <div
          v-if="activeFrame.highlight"
          class="pointer-events-none absolute -translate-x-1/2 -translate-y-1/2"
          :style="{
            left: `${activeFrame.highlight.xPct}%`,
            top: `${activeFrame.highlight.yPct}%`,
          }"
        >
          <span class="absolute -inset-2.5 animate-ping rounded-full bg-neutral-900/35 dark:bg-white/40" />
          <span class="relative flex h-5 w-5 items-center justify-center rounded-full border-2 border-white bg-neutral-900/90 shadow-md dark:border-neutral-900 dark:bg-white/95">
            <span class="h-1.5 w-1.5 rounded-full bg-white dark:bg-neutral-900" />
          </span>
        </div>
      </div>

      <!-- Empty / Launching State -->
      <div
        v-else
        class="flex flex-col items-center justify-center gap-2 text-center text-xs text-neutral-400"
      >
        <span class="inline-block h-6 w-6 animate-spin rounded-full border-2 border-neutral-300 border-t-neutral-800 dark:border-neutral-700 dark:border-t-neutral-200" />
        <p>{{ activeFrame?.actionText || '正在启动无头浏览器并加载画面...' }}</p>
      </div>

      <!-- Guardrail / Blocked Overlay Banner -->
      <div
        v-if="activeFrame?.status === 'blocked' || activeFrame?.status === 'error'"
        class="absolute inset-x-4 bottom-4 rounded-xl border border-amber-200 bg-amber-50/95 px-3.5 py-2.5 text-xs text-amber-900 shadow-md backdrop-blur-sm dark:border-amber-900/60 dark:bg-amber-950/90 dark:text-amber-200"
      >
        {{ activeFrame.actionText }}
      </div>
    </div>

    <!-- Step Scrubber & Action Log Footer -->
    <div class="shrink-0 border-t border-neutral-200/80 bg-white px-3.5 py-3 dark:border-neutral-800 dark:bg-surface-dark">
      <!-- Current Step Action & Thought -->
      <div v-if="activeFrame" class="mb-2.5">
        <div class="flex items-start justify-between gap-2">
          <p class="text-xs font-medium text-neutral-900 dark:text-neutral-100">
            <span class="mr-1.5 font-mono text-[11px] text-neutral-400">#{{ activeFrame.step }}</span>
            {{ activeFrame.actionText }}
          </p>
          <button
            v-if="!followLive && frames.length > 1"
            type="button"
            class="shrink-0 rounded-full border border-neutral-300 px-2 py-0.5 text-[10px] text-neutral-600 hover:border-neutral-500 hover:text-neutral-900 dark:border-neutral-600 dark:text-neutral-300 dark:hover:text-white"
            @click="jumpToLive"
          >
            回到最新
          </button>
        </div>
        <p
          v-if="activeFrame.thought"
          class="mt-1 line-clamp-2 text-[11px] leading-relaxed text-neutral-500 dark:text-neutral-400"
        >
          {{ activeFrame.thought }}
        </p>
      </div>

      <!-- Step Pills Scrubber -->
      <div class="flex items-center justify-between gap-2">
        <div class="flex min-w-0 flex-1 items-center gap-1 overflow-x-auto pb-0.5">
          <button
            v-for="(f, idx) in frames"
            :key="`bf_${idx}_${f.step}`"
            type="button"
            :class="[
              'shrink-0 rounded-full border px-2 py-0.5 font-mono text-[10px] transition-colors',
              idx === selectedIdx
                ? 'border-neutral-900 bg-neutral-900 text-white dark:border-white dark:bg-white dark:text-neutral-900'
                : 'border-neutral-200 text-neutral-500 hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:text-neutral-400 dark:hover:border-neutral-500 dark:hover:text-white',
            ]"
            :title="`步骤 ${f.step}：${f.actionText}`"
            @click="selectStep(idx)"
          >
            #{{ f.step }}
          </button>
        </div>

        <button
          v-if="frames.length > 1"
          type="button"
          class="shrink-0 text-[11px] text-neutral-400 hover:text-neutral-800 dark:hover:text-neutral-200"
          @click="historyExpanded = !historyExpanded"
        >
          {{ historyExpanded ? '收起轨迹' : `全部轨迹 (${frames.length})` }}
        </button>
      </div>

      <!-- Optional Expandable Step History Log -->
      <div
        v-if="historyExpanded && frames.length > 0"
        class="mt-2.5 max-h-36 space-y-1 overflow-y-auto border-t border-neutral-100 pt-2 dark:border-neutral-800"
      >
        <button
          v-for="(f, idx) in frames"
          :key="`log_${idx}_${f.step}`"
          type="button"
          :class="[
            'flex w-full items-center gap-2 rounded-lg px-2 py-1 text-left text-[11px] transition-colors',
            idx === selectedIdx
              ? 'bg-neutral-100 font-medium text-neutral-900 dark:bg-neutral-800 dark:text-white'
              : 'text-neutral-500 hover:bg-neutral-100/60 hover:text-neutral-800 dark:text-neutral-400 dark:hover:bg-neutral-800/60 dark:hover:text-neutral-200',
          ]"
          @click="selectStep(idx)"
        >
          <span class="shrink-0 font-mono text-[10px] text-neutral-400">#{{ f.step }}</span>
          <span class="min-w-0 flex-1 truncate">{{ f.actionText }}</span>
        </button>
      </div>
    </div>
  </aside>
</template>
