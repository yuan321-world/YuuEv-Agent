<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, type CSSProperties } from 'vue'
import type { ReasoningEffort } from '@/types/api'

interface EffortOption {
  value: ReasoningEffort
  label: string
  shortLabel: string
  bars: number
  desc: string
}

const props = defineProps<{
  modelValue: ReasoningEffort
  disabled: boolean
  modelName?: string
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: ReasoningEffort): void
}>()

const options: EffortOption[] = [
  {
    value: 'none',
    label: 'Off',
    shortLabel: '关闭',
    bars: 0,
    desc: '跳过思考过程，直接输出回复',
  },
  {
    value: 'low',
    label: 'Low',
    shortLabel: '轻度',
    bars: 1,
    desc: '轻量快速推理，兼顾响应速度与准确度',
  },
  {
    value: 'high',
    label: 'High',
    shortLabel: '深度',
    bars: 2,
    desc: '充分分步推演，适合复杂问答与代码分析',
  },
  {
    value: 'xhigh',
    label: 'Max',
    shortLabel: '极限',
    bars: 3,
    desc: '最大思考预算，攻克高难度逻辑与规划',
  },
]

const open = ref(false)
const dragging = ref(false)
const dragPercent = ref<number | null>(null)
const trackRef = ref<HTMLElement | null>(null)
const rootRef = ref<HTMLElement | null>(null)
const popoverRef = ref<HTMLElement | null>(null)
const popoverStyle = ref<CSSProperties>({})

const syncPopoverPosition = (): void => {
  const el = rootRef.value
  if (!el) return
  const rect = el.getBoundingClientRect()
  const popW = 272
  const vw = window.innerWidth
  const vh = window.innerHeight
  const left = Math.max(12, Math.min(vw - popW - 12, rect.right - popW))
  const bottom = Math.max(12, vh - rect.top + 10)
  popoverStyle.value = {
    left: `${Math.round(left)}px`,
    bottom: `${Math.round(bottom)}px`,
  }
}

const activeIndex = computed<number>(() => {
  if (props.disabled) return 0
  const idx = options.findIndex((o) => o.value === props.modelValue)
  return idx >= 0 ? idx : 2
})

const previewIndex = computed<number>(() => {
  if (props.disabled) return 0
  if (dragging.value && dragPercent.value !== null) {
    return Math.round((dragPercent.value / 100) * (options.length - 1))
  }
  return activeIndex.value
})

const activeOption = computed<EffortOption>(() => {
  return options[previewIndex.value] ?? options[2]!
})

const thumbPercent = computed<number>(() => {
  if (props.disabled) return 0
  if (dragging.value && dragPercent.value !== null) {
    return dragPercent.value
  }
  return (activeIndex.value / (options.length - 1)) * 100
})

const tooltipText = computed<string>(() => {
  if (props.disabled) {
    return props.modelName
      ? `当前模型 ${props.modelName} 不支持思考强度调节；切换至带「推理」标签的模型即可使用`
      : '请先选择支持深度推理的模型'
  }
  return `思考强度：${activeOption.value.label}（点击展开滑块调节）`
})

const toggleOpen = (): void => {
  if (props.disabled) return
  if (!open.value) {
    syncPopoverPosition()
  }
  open.value = !open.value
}

const selectByIndex = (idx: number): void => {
  if (props.disabled) return
  const clamped = Math.max(0, Math.min(options.length - 1, idx))
  const chosen = options[clamped]
  if (chosen) {
    emit('update:modelValue', chosen.value)
  }
}

const calcPercentFromClientX = (clientX: number): number => {
  const el = trackRef.value
  if (!el) return 0
  const rect = el.getBoundingClientRect()
  if (rect.width <= 0) return 0
  const ratio = (clientX - rect.left) / rect.width
  return Math.max(0, Math.min(100, ratio * 100))
}

const onPointerDown = (event: PointerEvent): void => {
  if (props.disabled) return
  const el = trackRef.value
  if (!el) return
  el.setPointerCapture(event.pointerId)
  dragging.value = true
  dragPercent.value = calcPercentFromClientX(event.clientX)
}

const onPointerMove = (event: PointerEvent): void => {
  if (!dragging.value) return
  dragPercent.value = calcPercentFromClientX(event.clientX)
}

const finishDrag = (event: PointerEvent): void => {
  if (!dragging.value) return
  const finalPct = calcPercentFromClientX(event.clientX)
  const snappedIdx = Math.round((finalPct / 100) * (options.length - 1))
  dragging.value = false
  dragPercent.value = null
  selectByIndex(snappedIdx)
}

const onKeydown = (event: KeyboardEvent): void => {
  if (props.disabled) return
  if (event.key === 'ArrowLeft' || event.key === 'ArrowDown') {
    event.preventDefault()
    selectByIndex(activeIndex.value - 1)
  } else if (event.key === 'ArrowRight' || event.key === 'ArrowUp') {
    event.preventDefault()
    selectByIndex(activeIndex.value + 1)
  } else if (event.key === 'Escape') {
    open.value = false
  }
}

const onOutsideClick = (event: MouseEvent): void => {
  const target = event.target as Node | null
  if (!target) return
  const inRoot = Boolean(rootRef.value?.contains(target))
  const inPopover = Boolean(popoverRef.value?.contains(target))
  if (!inRoot && !inPopover) {
    open.value = false
  }
}

const onViewportChange = (): void => {
  if (open.value) {
    syncPopoverPosition()
  }
}

onMounted(() => {
  window.addEventListener('click', onOutsideClick)
  window.addEventListener('resize', onViewportChange)
  window.addEventListener('scroll', onViewportChange, true)
})

onUnmounted(() => {
  window.removeEventListener('click', onOutsideClick)
  window.removeEventListener('resize', onViewportChange)
  window.removeEventListener('scroll', onViewportChange, true)
})
</script>

<template>
  <div ref="rootRef" class="relative">
    <!-- Compact Trigger Pill (Matches Model Picker) -->
    <button
      type="button"
      :disabled="disabled"
      :title="tooltipText"
      :class="[
        'inline-flex h-8 items-center gap-1.5 rounded-full border px-2.5 text-xs transition-all duration-150',
        disabled
          ? 'cursor-not-allowed border-neutral-200/80 text-neutral-400 opacity-55 dark:border-neutral-700/80 dark:text-neutral-500'
          : open
            ? 'border-neutral-900 bg-neutral-100 text-neutral-950 dark:border-neutral-300 dark:bg-neutral-700 dark:text-white'
            : 'border-neutral-200 text-neutral-700 hover:bg-neutral-100 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-neutral-700',
      ]"
      @click="toggleOpen"
    >
      <!-- Minimalist 3-Bar Effort Meter Icon -->
      <span class="inline-flex h-3.5 items-end gap-[2px]" aria-hidden="true">
        <span
          :class="[
            'w-[2.5px] rounded-full transition-all duration-150',
            !disabled && activeOption.bars >= 1
              ? 'h-1.5 bg-neutral-900 dark:bg-neutral-100'
              : 'h-1.5 bg-neutral-300 dark:bg-neutral-600',
          ]"
        />
        <span
          :class="[
            'w-[2.5px] rounded-full transition-all duration-150',
            !disabled && activeOption.bars >= 2
              ? 'h-2.5 bg-neutral-900 dark:bg-neutral-100'
              : 'h-2.5 bg-neutral-300 dark:bg-neutral-600',
          ]"
        />
        <span
          :class="[
            'w-[2.5px] rounded-full transition-all duration-150',
            !disabled && activeOption.bars >= 3
              ? 'h-3.5 bg-neutral-900 dark:bg-neutral-100'
              : 'h-3.5 bg-neutral-300 dark:bg-neutral-600',
          ]"
        />
      </span>

      <span class="font-medium tabular-nums">
        {{ disabled ? 'Off' : activeOption.label }}
      </span>

      <svg
        v-if="!disabled"
        :class="[
          'h-3 w-3 text-neutral-400 transition-transform duration-150',
          open ? 'rotate-180' : '',
        ]"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="1.8"
        stroke-linecap="round"
        stroke-linejoin="round"
      >
        <polyline points="6 9 12 15 18 9" />
      </svg>
    </button>

    <!-- Teleported above GlobalSnowfall (z-[45]) & Pet (z-40) so snow never occludes the slider -->
    <Teleport to="body">
      <Transition
        enter-active-class="transition duration-150 ease-out"
        enter-from-class="translate-y-1 opacity-0 scale-[0.98]"
        enter-to-class="translate-y-0 opacity-100 scale-100"
        leave-active-class="transition duration-100 ease-in"
        leave-from-class="translate-y-0 opacity-100 scale-100"
        leave-to-class="translate-y-1 opacity-0 scale-[0.98]"
      >
        <div
          v-if="open && !disabled"
          ref="popoverRef"
          data-reasoning-popover
          :style="popoverStyle"
          class="fixed z-[60] w-[272px] rounded-2xl border border-neutral-200/90 bg-white p-4 shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark"
          role="dialog"
          aria-label="思考强度设置"
        >
        <!-- Header -->
        <div class="flex items-center justify-between">
          <span class="text-xs font-medium text-neutral-900 dark:text-neutral-100">
            思考强度
          </span>
          <span
            :class="[
              'rounded-full px-2 py-0.5 text-[11px] font-medium transition-colors',
              activeOption.value === 'xhigh'
                ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
                : activeOption.value === 'none'
                  ? 'bg-neutral-100 text-neutral-500 dark:bg-neutral-800 dark:text-neutral-400'
                  : 'bg-neutral-100 text-neutral-800 dark:bg-neutral-800 dark:text-neutral-200',
            ]"
          >
            {{ activeOption.shortLabel }} · {{ activeOption.label }}
          </span>
        </div>

        <!-- Smooth Draggable Track (Zero Beads) -->
        <div
          ref="trackRef"
          tabindex="0"
          role="slider"
          :aria-valuemin="0"
          :aria-valuemax="options.length - 1"
          :aria-valuenow="previewIndex"
          :aria-valuetext="activeOption.label"
          class="group relative mt-4 flex h-7 cursor-pointer touch-none select-none items-center focus:outline-none"
          @pointerdown="onPointerDown"
          @pointermove="onPointerMove"
          @pointerup="finishDrag"
          @pointercancel="finishDrag"
          @keydown="onKeydown"
        >
          <!-- Recessed Rail -->
          <div class="h-1.5 w-full overflow-hidden rounded-full bg-neutral-200/90 dark:bg-neutral-700/90">
            <!-- Smooth Filled Bar -->
            <div
              :class="[
                'h-full rounded-full bg-neutral-900 dark:bg-neutral-100',
                dragging ? '' : 'transition-all duration-200 ease-out',
              ]"
              :style="{ width: `${thumbPercent}%` }"
            />
          </div>

          <!-- Refined Tactile Thumb -->
          <div
            :class="[
              'pointer-events-none absolute top-1/2 -translate-x-1/2 -translate-y-1/2 rounded-full border bg-white shadow-md dark:bg-neutral-100',
              dragging
                ? 'h-5 w-5 border-neutral-900 ring-4 ring-neutral-900/10 dark:border-white dark:ring-white/15'
                : 'h-4 w-4 border-neutral-300 transition-all duration-200 ease-out group-hover:scale-110 group-hover:border-neutral-500 dark:border-neutral-400',
            ]"
            :style="{ left: `${thumbPercent}%` }"
          >
            <span
              v-if="activeOption.value === 'xhigh'"
              class="absolute inset-[3px] rounded-full bg-neutral-900 dark:bg-neutral-900"
            />
          </div>
        </div>

        <!-- Hairline Ticks + Pixel-Aligned Stop Labels (0 / 33.3 / 66.7 / 100%) -->
        <div class="relative mt-0.5 h-8">
          <button
            v-for="(opt, idx) in options"
            :key="opt.value"
            type="button"
            :style="{ left: `${(idx / (options.length - 1)) * 100}%` }"
            :class="[
              'absolute top-0 flex flex-col py-0.5 text-[11px] transition-colors',
              idx === 0
                ? 'items-start'
                : idx === options.length - 1
                  ? '-translate-x-full items-end'
                  : '-translate-x-1/2 items-center',
              previewIndex === idx
                ? 'font-semibold text-neutral-950 dark:text-white'
                : 'text-neutral-400 hover:text-neutral-700 dark:text-neutral-500 dark:hover:text-neutral-200',
            ]"
            @click="selectByIndex(idx)"
          >
            <span
              :class="[
                'mb-1 h-1.5 w-px transition-colors',
                previewIndex === idx
                  ? 'bg-neutral-900 dark:bg-white'
                  : 'bg-neutral-300 dark:bg-neutral-600',
              ]"
            />
            <span class="whitespace-nowrap">{{ opt.label }}</span>
          </button>
        </div>

        <!-- Subtle Dynamic Description -->
        <p class="mt-2.5 border-t border-neutral-100 pt-2.5 text-[11px] leading-relaxed text-neutral-500 dark:border-neutral-700/80 dark:text-neutral-400">
          {{ activeOption.desc }}
        </p>
        </div>
      </Transition>
    </Teleport>
  </div>
</template>
