<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  fetchUserUsage,
  type UsageRangeDays,
  type UsageStatsVO,
  type UsageTrendPointVO,
} from '@/api/auth'
import { useAuthStore } from '@/stores/auth'

const authStore = useAuthStore()

const rangeOptions: Array<{ value: UsageRangeDays; label: string }> = [
  { value: 1, label: '今日' },
  { value: 7, label: '近 7 天' },
  { value: 30, label: '近 30 天' },
  { value: 0, label: '全部' },
]

const selectedDays = ref<UsageRangeDays>(7)
const loading = ref(false)
const errorMsg = ref<string | null>(null)
const stats = ref<UsageStatsVO | null>(null)
const hoveredIndex = ref<number | null>(null)

const loadUsage = async (days: UsageRangeDays = selectedDays.value): Promise<void> => {
  if (!authStore.isAuthenticated) return
  loading.value = true
  errorMsg.value = null
  hoveredIndex.value = null
  try {
    const data = await fetchUserUsage(days)
    stats.value = data
    if (authStore.user && data.lifetimeTotalTokens >= 0) {
      authStore.user.totalTokens = data.lifetimeTotalTokens
    }
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '加载用量统计失败'
  } finally {
    loading.value = false
  }
}

const selectRange = (days: UsageRangeDays): void => {
  if (selectedDays.value === days && stats.value) return
  selectedDays.value = days
  void loadUsage(days)
}

const formatCompactNumber = (value: number): string => {
  if (value >= 1_000_000) {
    return `${(value / 1_000_000).toFixed(2).replace(/\.?0+$/, '')}M`
  }
  if (value >= 10_000) {
    return `${(value / 1_000).toFixed(1).replace(/\.0$/, '')}K`
  }
  return value.toLocaleString('zh-CN')
}

const formatExactNumber = (value: number): string => value.toLocaleString('zh-CN')

const promptRatio = computed(() => {
  const ov = stats.value?.overview
  if (!ov) return 0
  const activeTotal = ov.promptTokens + ov.completionTokens
  if (activeTotal <= 0) return 0
  return Math.round((ov.promptTokens / activeTotal) * 100)
})

const completionRatio = computed(() => {
  const ov = stats.value?.overview
  if (!ov) return 0
  const activeTotal = ov.promptTokens + ov.completionTokens
  if (activeTotal <= 0) return 0
  return Math.max(0, 100 - promptRatio.value)
})

const trendPoints = computed<UsageTrendPointVO[]>(() => stats.value?.trend ?? [])

const maxTrendTokens = computed(() => {
  let maxVal = 0
  for (const point of trendPoints.value) {
    if (point.totalTokens > maxVal) {
      maxVal = point.totalTokens
    }
  }
  return maxVal
})

const activeTrendPoint = computed<UsageTrendPointVO | null>(() => {
  const list = trendPoints.value
  if (list.length === 0) return null
  if (hoveredIndex.value !== null && list[hoveredIndex.value]) {
    return list[hoveredIndex.value]
  }
  return null
})

const trendTitle = computed(() => {
  switch (selectedDays.value) {
    case 1:
      return '今日分时段 Token 消耗'
    case 7:
      return '近 7 天 Token 消耗趋势'
    case 30:
      return '近 30 天 Token 消耗趋势'
    default:
      return '近期每日 Token 消耗趋势'
  }
})

const barHeightPercent = (tokens: number): number => {
  if (tokens <= 0 || maxTrendTokens.value <= 0) return 0
  return Math.max(4, Math.round((tokens / maxTrendTokens.value) * 100))
}

const segmentRatio = (part: number, total: number): number => {
  if (total <= 0 || part <= 0) return 0
  return Math.round((part / total) * 100)
}

const shouldShowTick = (index: number, total: number): boolean => {
  if (total <= 8) return true
  if (index === 0 || index === total - 1) return true
  if (stats.value?.trendGranularity === 'HOUR') {
    return index === 6 || index === 12 || index === 18
  }
  const step = Math.max(2, Math.ceil(total / 6))
  return index % step === 0 && total - 1 - index >= Math.floor(step / 2)
}

const handleKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape' && authStore.usageModalOpen) {
    authStore.closeUsageModal()
  }
}

watch(
  () => authStore.usageModalOpen,
  (open) => {
    if (open) {
      void loadUsage(selectedDays.value)
    }
  }
)

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleKeydown)
})
</script>

<template>
  <Teleport to="body">
    <div
      v-if="authStore.usageModalOpen"
      class="fixed inset-0 z-50 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
      @click.self="authStore.closeUsageModal()"
    >
      <div class="flex max-h-[88vh] w-full max-w-2xl flex-col overflow-hidden rounded-2xl border border-neutral-200 bg-white shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark">
        <!-- Header -->
        <div class="flex items-center justify-between gap-3 border-b border-neutral-200/80 px-5 py-4 dark:border-neutral-700/80">
          <div>
            <h2 class="text-base font-medium text-neutral-900 dark:text-neutral-100">
              用量统计
            </h2>
            <p class="mt-0.5 text-xs text-neutral-500 dark:text-neutral-400">
              查看对话 Token 消耗、生图次数与地图探索活动明细
            </p>
          </div>
          <div class="flex items-center gap-1.5">
            <button
              type="button"
              :disabled="loading"
              class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 disabled:opacity-40 dark:text-neutral-400 dark:hover:bg-neutral-700 dark:hover:text-neutral-100"
              title="刷新统计"
              @click="loadUsage(selectedDays)"
            >
              <svg
                :class="['h-4 w-4', loading ? 'animate-spin' : '']"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.6"
                stroke-linecap="round"
                stroke-linejoin="round"
              >
                <polyline points="23 4 23 10 17 10" />
                <polyline points="1 20 1 14 7 14" />
                <path d="M3.51 9a9 9 0 0 1 14.85-3.36L23 10M1 14l4.64 4.36A9 9 0 0 0 20.49 15" />
              </svg>
            </button>
            <button
              type="button"
              class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-700 dark:hover:text-neutral-100"
              title="关闭"
              @click="authStore.closeUsageModal()"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                <line x1="18" y1="6" x2="6" y2="18" />
                <line x1="6" y1="6" x2="18" y2="18" />
              </svg>
            </button>
          </div>
        </div>

        <!-- Body -->
        <div class="flex-1 space-y-5 overflow-y-auto px-5 py-4">
          <!-- Range Selector + Account Lifetime Summary -->
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div class="inline-flex rounded-full border border-neutral-200 bg-surface-subtle p-0.5 dark:border-neutral-700 dark:bg-surface-dark">
              <button
                v-for="opt in rangeOptions"
                :key="opt.value"
                type="button"
                :class="[
                  'rounded-full px-3 py-1 text-xs transition-colors',
                  selectedDays === opt.value
                    ? 'bg-neutral-900 font-medium text-white dark:bg-white dark:text-neutral-900'
                    : 'text-neutral-600 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-neutral-100',
                ]"
                @click="selectRange(opt.value)"
              >
                {{ opt.label }}
              </button>
            </div>

            <p
              v-if="stats"
              class="text-[11px] tabular-nums text-neutral-400 dark:text-neutral-500"
              :title="`账号历史累计消耗 ${formatExactNumber(stats.lifetimeTotalTokens)} tokens`"
            >
              账号累计 {{ formatExactNumber(stats.lifetimeTotalTokens) }} tokens
            </p>
          </div>

          <!-- Error Banner -->
          <p
            v-if="errorMsg"
            class="rounded-xl border border-red-200 bg-red-50 px-3.5 py-2.5 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
          >
            {{ errorMsg }}
          </p>

          <!-- Initial Skeleton -->
          <div v-if="loading && !stats" class="grid grid-cols-2 gap-3 sm:grid-cols-4">
            <div
              v-for="n in 4"
              :key="n"
              class="h-24 animate-pulse rounded-xl border border-neutral-200/80 bg-neutral-100/70 dark:border-neutral-800 dark:bg-neutral-800/60"
            />
          </div>

          <template v-else-if="stats">
            <!-- 4 Overview Cards -->
            <div class="grid grid-cols-2 gap-3 sm:grid-cols-4">
              <!-- Tokens -->
              <div class="rounded-xl border border-neutral-200/80 bg-surface-subtle/60 p-3.5 dark:border-neutral-700/80 dark:bg-surface-dark/70">
                <p class="text-[11px] text-neutral-500 dark:text-neutral-400">Token 消耗</p>
                <p
                  class="mt-1.5 text-xl font-semibold tracking-tight tabular-nums text-neutral-900 dark:text-neutral-50"
                  :title="`${formatExactNumber(stats.overview.totalTokens)} tokens`"
                >
                  {{ formatCompactNumber(stats.overview.totalTokens) }}
                </p>
                <div class="mt-2 h-1 w-full overflow-hidden rounded-full bg-neutral-200 dark:bg-neutral-700">
                  <div class="flex h-full w-full">
                    <div
                      class="h-full bg-neutral-900 transition-all duration-300 dark:bg-neutral-100"
                      :style="{ width: `${promptRatio}%` }"
                    />
                    <div
                      class="h-full bg-neutral-400 transition-all duration-300 dark:bg-neutral-500"
                      :style="{ width: `${completionRatio}%` }"
                    />
                  </div>
                </div>
                <p class="mt-1.5 truncate text-[10px] tabular-nums text-neutral-400 dark:text-neutral-500">
                  输入 {{ formatCompactNumber(stats.overview.promptTokens) }} · 输出 {{ formatCompactNumber(stats.overview.completionTokens) }}
                </p>
              </div>

              <!-- Conversations -->
              <div class="rounded-xl border border-neutral-200/80 bg-surface-subtle/60 p-3.5 dark:border-neutral-700/80 dark:bg-surface-dark/70">
                <p class="text-[11px] text-neutral-500 dark:text-neutral-400">AI 回复轮次</p>
                <p class="mt-1.5 text-xl font-semibold tracking-tight tabular-nums text-neutral-900 dark:text-neutral-50">
                  {{ formatExactNumber(stats.overview.assistantReplyCount) }}
                </p>
                <p class="mt-4 truncate text-[10px] tabular-nums text-neutral-400 dark:text-neutral-500">
                  活跃会话 {{ stats.overview.sessionCount }} · 提问 {{ stats.overview.userMessageCount }}
                </p>
              </div>

              <!-- Images -->
              <div class="rounded-xl border border-neutral-200/80 bg-surface-subtle/60 p-3.5 dark:border-neutral-700/80 dark:bg-surface-dark/70">
                <p class="text-[11px] text-neutral-500 dark:text-neutral-400">AI 生图</p>
                <p class="mt-1.5 text-xl font-semibold tracking-tight tabular-nums text-neutral-900 dark:text-neutral-50">
                  {{ formatExactNumber(stats.overview.imageCount) }}
                </p>
                <p class="mt-4 truncate text-[10px] tabular-nums text-neutral-400 dark:text-neutral-500">
                  画室 {{ stats.overview.studioImageCount }} · 对话 {{ stats.overview.chatImageCount }}
                </p>
              </div>

              <!-- Map Exploration -->
              <div class="rounded-xl border border-neutral-200/80 bg-surface-subtle/60 p-3.5 dark:border-neutral-700/80 dark:bg-surface-dark/70">
                <p class="text-[11px] text-neutral-500 dark:text-neutral-400">地图沉淀</p>
                <p class="mt-1.5 text-xl font-semibold tracking-tight tabular-nums text-neutral-900 dark:text-neutral-50">
                  {{ formatExactNumber(stats.overview.savedPlaceCount + stats.overview.itineraryCount) }}
                </p>
                <p class="mt-4 truncate text-[10px] tabular-nums text-neutral-400 dark:text-neutral-500">
                  收藏 {{ stats.overview.savedPlaceCount }} · 行程 {{ stats.overview.itineraryCount }}
                </p>
              </div>
            </div>

            <!-- Archived Tokens Note (only when All-Time includes deleted sessions) -->
            <p
              v-if="stats.overview.archivedTokens > 0"
              class="text-[11px] text-neutral-400 dark:text-neutral-500"
            >
              注：当前累计总量包含已删除历史会话中的 {{ formatExactNumber(stats.overview.archivedTokens) }} tokens。
            </p>

            <!-- Trend Bar Chart -->
            <section class="rounded-xl border border-neutral-200/80 p-4 dark:border-neutral-700/80">
              <div class="flex flex-wrap items-center justify-between gap-2">
                <h3 class="text-xs font-medium text-neutral-800 dark:text-neutral-200">
                  {{ trendTitle }}
                </h3>
                <div class="flex items-center gap-3 text-[11px] text-neutral-500 dark:text-neutral-400">
                  <span v-if="activeTrendPoint" class="tabular-nums text-neutral-700 dark:text-neutral-200">
                    {{ activeTrendPoint.fullDate }} ·
                    {{ formatExactNumber(activeTrendPoint.totalTokens) }} tok
                    <span class="text-neutral-400 dark:text-neutral-500">
                      (入 {{ formatCompactNumber(activeTrendPoint.promptTokens) }} / 出 {{ formatCompactNumber(activeTrendPoint.completionTokens) }} · {{ activeTrendPoint.replyCount }} 轮<template v-if="activeTrendPoint.imageCount > 0"> · {{ activeTrendPoint.imageCount }} 图</template>)
                    </span>
                  </span>
                  <template v-else>
                    <span class="inline-flex items-center gap-1.5">
                      <span class="h-2 w-2 rounded-[2px] bg-neutral-900 dark:bg-neutral-100" />
                      输入
                    </span>
                    <span class="inline-flex items-center gap-1.5">
                      <span class="h-2 w-2 rounded-[2px] bg-neutral-400 dark:bg-neutral-500" />
                      输出
                    </span>
                  </template>
                </div>
              </div>

              <div
                v-if="maxTrendTokens === 0"
                class="flex h-36 items-center justify-center text-xs text-neutral-400 dark:text-neutral-500"
              >
                该时间范围内暂无 Token 消耗记录
              </div>

              <div v-else class="mt-4">
                <!-- Bars -->
                <div
                  class="flex h-32 items-end gap-1 border-b border-neutral-200/80 pb-1 dark:border-neutral-700/80"
                  @mouseleave="hoveredIndex = null"
                >
                  <button
                    v-for="(point, idx) in trendPoints"
                    :key="point.fullDate"
                    type="button"
                    class="group flex h-full min-w-0 flex-1 flex-col items-center justify-end focus:outline-none"
                    :title="`${point.fullDate}: ${formatExactNumber(point.totalTokens)} tokens`"
                    @mouseenter="hoveredIndex = idx"
                    @focus="hoveredIndex = idx"
                  >
                    <div
                      v-if="point.totalTokens > 0"
                      :class="[
                        'flex w-full max-w-[26px] flex-col justify-end overflow-hidden rounded-t-[3px] transition-opacity',
                        hoveredIndex !== null && hoveredIndex !== idx ? 'opacity-40' : 'opacity-100',
                      ]"
                      :style="{ height: `${barHeightPercent(point.totalTokens)}%` }"
                    >
                      <div
                        class="w-full bg-neutral-400 dark:bg-neutral-500"
                        :style="{ height: `${segmentRatio(point.completionTokens, point.totalTokens)}%` }"
                      />
                      <div
                        class="w-full bg-neutral-900 dark:bg-neutral-100"
                        :style="{ height: `${segmentRatio(point.promptTokens, point.totalTokens)}%` }"
                      />
                    </div>
                    <div
                      v-else
                      class="h-[2px] w-full max-w-[26px] rounded-full bg-neutral-200/80 dark:bg-neutral-800"
                    />
                  </button>
                </div>

                <!-- X-Axis Ticks -->
                <div class="mt-1.5 flex items-center gap-1">
                  <div
                    v-for="(point, idx) in trendPoints"
                    :key="`tick-${point.fullDate}`"
                    class="min-w-0 flex-1 text-center"
                  >
                    <span
                      v-if="shouldShowTick(idx, trendPoints.length)"
                      class="block truncate text-[10px] tabular-nums text-neutral-400 dark:text-neutral-500"
                    >
                      {{ point.label }}
                    </span>
                  </div>
                </div>
              </div>
            </section>

            <!-- Model Distribution -->
            <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <!-- Chat Models -->
              <section class="rounded-xl border border-neutral-200/80 p-4 dark:border-neutral-700/80">
                <div class="flex items-center justify-between">
                  <h3 class="text-xs font-medium text-neutral-800 dark:text-neutral-200">
                    对话模型分布
                  </h3>
                  <span class="text-[11px] text-neutral-400 dark:text-neutral-500">
                    {{ stats.chatModels.length }} 个模型
                  </span>
                </div>

                <div
                  v-if="stats.chatModels.length === 0"
                  class="py-6 text-center text-xs text-neutral-400 dark:text-neutral-500"
                >
                  暂无对话模型记录
                </div>

                <div v-else class="mt-3 space-y-3">
                  <div v-for="item in stats.chatModels" :key="item.modelId">
                    <div class="flex items-baseline justify-between gap-2 text-xs">
                      <span
                        class="min-w-0 truncate font-mono text-[11px] text-neutral-800 dark:text-neutral-200"
                        :title="item.modelId"
                      >
                        {{ item.modelId }}
                      </span>
                      <span class="shrink-0 text-[11px] tabular-nums text-neutral-500 dark:text-neutral-400">
                        {{ formatCompactNumber(item.totalTokens) }} · {{ item.sharePercent }}%
                      </span>
                    </div>
                    <div class="mt-1 h-1.5 w-full overflow-hidden rounded-full bg-neutral-100 dark:bg-neutral-800">
                      <div
                        class="h-full rounded-full bg-neutral-900 transition-all duration-300 dark:bg-neutral-100"
                        :style="{ width: `${Math.max(item.sharePercent, item.replyCount > 0 ? 2 : 0)}%` }"
                      />
                    </div>
                    <p class="mt-0.5 text-[10px] tabular-nums text-neutral-400 dark:text-neutral-500">
                      {{ item.replyCount }} 轮 · 输入 {{ formatCompactNumber(item.promptTokens) }} / 输出 {{ formatCompactNumber(item.completionTokens) }}
                    </p>
                  </div>
                </div>
              </section>

              <!-- Image Models -->
              <section class="rounded-xl border border-neutral-200/80 p-4 dark:border-neutral-700/80">
                <div class="flex items-center justify-between">
                  <h3 class="text-xs font-medium text-neutral-800 dark:text-neutral-200">
                    生图模型分布
                  </h3>
                  <span class="text-[11px] text-neutral-400 dark:text-neutral-500">
                    {{ stats.imageModels.length }} 个模型
                  </span>
                </div>

                <div
                  v-if="stats.imageModels.length === 0"
                  class="py-6 text-center text-xs text-neutral-400 dark:text-neutral-500"
                >
                  暂无生图模型记录
                </div>

                <div v-else class="mt-3 space-y-3">
                  <div v-for="item in stats.imageModels" :key="item.modelId">
                    <div class="flex items-baseline justify-between gap-2 text-xs">
                      <span
                        class="min-w-0 truncate font-mono text-[11px] text-neutral-800 dark:text-neutral-200"
                        :title="item.modelId"
                      >
                        {{ item.modelId }}
                      </span>
                      <span class="shrink-0 text-[11px] tabular-nums text-neutral-500 dark:text-neutral-400">
                        {{ item.imageCount }} 张 · {{ item.sharePercent }}%
                      </span>
                    </div>
                    <div class="mt-1 h-1.5 w-full overflow-hidden rounded-full bg-neutral-100 dark:bg-neutral-800">
                      <div
                        class="h-full rounded-full bg-neutral-900 transition-all duration-300 dark:bg-neutral-100"
                        :style="{ width: `${Math.max(item.sharePercent, item.imageCount > 0 ? 4 : 0)}%` }"
                      />
                    </div>
                  </div>
                </div>
              </section>
            </div>
          </template>
        </div>

        <!-- Footer -->
        <div class="border-t border-neutral-200/80 px-5 py-3 dark:border-neutral-700/80">
          <p class="text-[11px] text-neutral-400 dark:text-neutral-500">
            对话模型按会话关联模型统计；无痕与游客对话不入库计入
          </p>
        </div>
      </div>
    </div>
  </Teleport>
</template>
