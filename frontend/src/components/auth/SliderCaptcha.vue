<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { initCaptcha, verifyCaptcha, type CaptchaInitVO } from '@/api/auth'

const emit = defineEmits<{
  verified: [token: string]
  reset: []
}>()

const trackRef = ref<HTMLDivElement | null>(null)
const challenge = ref<CaptchaInitVO | null>(null)
const loading = ref(false)
const verifying = ref(false)
const dragging = ref(false)
const verified = ref(false)
const errorText = ref<string | null>(null)

const thumbPercent = ref(0)
let dragStartX = 0
let dragStartTime = 0
let maxTravelPx = 1

const THUMB_WIDTH = 40

const targetLeftStyle = computed(() => {
  if (!challenge.value) return { left: '60%' }
  return {
    left: `calc(${challenge.value.targetPercent}% * (100% - ${THUMB_WIDTH}px) / 100%)`,
  }
})

const thumbLeftStyle = computed(() => ({
  left: `calc(${thumbPercent.value}% * (100% - ${THUMB_WIDTH}px) / 100%)`,
}))

const fillWidthStyle = computed(() => ({
  width: `calc(${thumbPercent.value}% * (100% - ${THUMB_WIDTH}px) / 100% + ${THUMB_WIDTH}px)`,
}))

const loadChallenge = async (): Promise<void> => {
  loading.value = true
  verified.value = false
  thumbPercent.value = 0
  errorText.value = null
  emit('reset')
  try {
    challenge.value = await initCaptcha()
  } catch (err: unknown) {
    errorText.value = err instanceof Error ? err.message : '滑块初始化失败'
  } finally {
    loading.value = false
  }
}

const handlePointerDown = (event: PointerEvent): void => {
  if (loading.value || verifying.value || verified.value || !challenge.value || !trackRef.value) {
    return
  }
  const rect = trackRef.value.getBoundingClientRect()
  maxTravelPx = Math.max(1, rect.width - THUMB_WIDTH)
  dragStartX = event.clientX
  dragStartTime = performance.now()
  dragging.value = true
  errorText.value = null
  ;(event.currentTarget as HTMLElement).setPointerCapture(event.pointerId)
}

const handlePointerMove = (event: PointerEvent): void => {
  if (!dragging.value) return
  const deltaX = Math.max(0, Math.min(maxTravelPx, event.clientX - dragStartX))
  thumbPercent.value = (deltaX / maxTravelPx) * 100
}

const handlePointerUp = async (event: PointerEvent): Promise<void> => {
  if (!dragging.value || !challenge.value) return
  dragging.value = false
  try {
    ;(event.currentTarget as HTMLElement).releasePointerCapture(event.pointerId)
  } catch {
    // Ignore if pointer capture already released
  }

  const durationMs = Math.round(performance.now() - dragStartTime)
  const offsetPercent = Number(thumbPercent.value.toFixed(2))

  verifying.value = true
  try {
    const res = await verifyCaptcha({
      captchaId: challenge.value.captchaId,
      offsetPercent,
      durationMs,
    })
    verified.value = true
    errorText.value = null
    emit('verified', res.captchaToken)
  } catch (err: unknown) {
    errorText.value = err instanceof Error ? err.message : '验证未通过，请重试'
    thumbPercent.value = 0
    window.setTimeout(() => {
      void loadChallenge()
    }, 450)
  } finally {
    verifying.value = false
  }
}

defineExpose({
  reset: loadChallenge,
})

onMounted(() => {
  void loadChallenge()
})
</script>

<template>
  <div class="select-none">
    <div class="mb-1.5 flex items-center justify-between text-xs text-neutral-500 dark:text-neutral-400">
      <span>人机滑块验证</span>
      <button
        type="button"
        class="inline-flex items-center gap-1 hover:text-neutral-900 dark:hover:text-neutral-100"
        :disabled="loading || verifying"
        @click="loadChallenge"
      >
        <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
          <polyline points="23 4 23 10 17 10" />
          <path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10" />
        </svg>
        <span>刷新</span>
      </button>
    </div>

    <div
      ref="trackRef"
      :class="[
        'relative h-10 w-full overflow-hidden rounded-xl border transition-colors',
        verified
          ? 'border-emerald-500/60 bg-emerald-50/70 dark:border-emerald-500/40 dark:bg-emerald-950/30'
          : 'border-neutral-200 bg-neutral-100/80 dark:border-neutral-700 dark:bg-neutral-800/80',
      ]"
    >
      <!-- Progress Fill -->
      <div
        v-if="thumbPercent > 0"
        :style="fillWidthStyle"
        :class="[
          'pointer-events-none absolute inset-y-0 left-0 transition-colors',
          verified ? 'bg-emerald-500/15' : 'bg-neutral-900/10 dark:bg-white/10',
        ]"
      />

      <!-- Target Alignment Slot -->
      <div
        v-if="challenge && !verified"
        :style="targetLeftStyle"
        class="pointer-events-none absolute top-1 h-8 w-10 rounded-lg border border-dashed border-neutral-400 bg-white/60 dark:border-neutral-500 dark:bg-neutral-900/50"
      />

      <!-- Center Instruction Text -->
      <div class="pointer-events-none flex h-full w-full items-center justify-center text-xs text-neutral-500 dark:text-neutral-400">
        <span v-if="loading">加载滑块挑战...</span>
        <span v-else-if="verifying">校验中...</span>
        <span v-else-if="verified" class="font-medium text-emerald-700 dark:text-emerald-300">
          人机验证已通过
        </span>
        <span v-else>拖动滑块对齐虚线目标槽</span>
      </div>

      <!-- Draggable Thumb -->
      <button
        type="button"
        :style="thumbLeftStyle"
        :disabled="loading || verifying || verified"
        :class="[
          'absolute top-1 flex h-8 w-10 touch-none items-center justify-center rounded-lg border shadow-sm transition-colors',
          verified
            ? 'cursor-default border-emerald-500 bg-emerald-600 text-white'
            : 'cursor-grab border-neutral-300 bg-white text-neutral-700 active:cursor-grabbing dark:border-neutral-600 dark:bg-neutral-900 dark:text-neutral-200',
        ]"
        aria-label="拖动滑块验证"
        @pointerdown="handlePointerDown"
        @pointermove="handlePointerMove"
        @pointerup="handlePointerUp"
        @pointercancel="handlePointerUp"
      >
        <svg
          v-if="verified"
          class="h-4 w-4"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="2"
          stroke-linecap="round"
          stroke-linejoin="round"
        >
          <polyline points="20 6 9 17 4 12" />
        </svg>
        <svg
          v-else
          class="h-4 w-4"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="1.8"
          stroke-linecap="round"
          stroke-linejoin="round"
        >
          <polyline points="9 18 15 12 9 6" />
        </svg>
      </button>
    </div>

    <p v-if="errorText" class="mt-1 text-xs text-red-500 dark:text-red-400">
      {{ errorText }}
    </p>
  </div>
</template>
