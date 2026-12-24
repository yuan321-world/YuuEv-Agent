<script setup lang="ts">
import { ref } from 'vue'
import {
  exportMapItineraryMarkdown,
  type ItineraryStopVO,
  type MapItineraryVO,
} from '@/api/map'

const props = defineProps<{
  itinerary: MapItineraryVO
  historyList: MapItineraryVO[]
  deletingId: number | null
}>()

const emit = defineEmits<{
  (e: 'closeRoute'): void
  (e: 'focusStop', stop: ItineraryStopVO): void
  (e: 'selectHistory', item: MapItineraryVO): void
  (e: 'deleteItinerary', id: number): void
}>()

const exporting = ref(false)
const exportError = ref<string | null>(null)

const formatDistance = (meters: number): string => {
  if (!meters || meters <= 0) return ''
  return meters < 1000 ? `${meters}m` : `${(meters / 1000).toFixed(1)}km`
}

const handleExportMarkdown = async (): Promise<void> => {
  if (exporting.value) return
  exporting.value = true
  exportError.value = null
  try {
    const res = await exportMapItineraryMarkdown(props.itinerary.itineraryId)
    const blob = new Blob([res.markdown], { type: 'text/markdown;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = res.filename || `yuuev_itinerary_${props.itinerary.itineraryId}.md`
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch (err: unknown) {
    exportError.value = err instanceof Error ? err.message : '导出 Markdown 失败'
  } finally {
    exporting.value = false
  }
}
</script>

<template>
  <div class="flex h-full flex-col">
    <!-- Top Bar -->
    <div class="flex items-center justify-between gap-2 border-b border-neutral-200/80 px-4 py-3 dark:border-neutral-800">
      <button
        type="button"
        class="inline-flex items-center gap-1 text-xs text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white"
        @click="emit('closeRoute')"
      >
        <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <polyline points="15 18 9 12 15 6" />
        </svg>
        <span>退出路线视图</span>
      </button>

      <div class="flex items-center gap-1.5">
        <button
          type="button"
          :disabled="exporting"
          class="inline-flex items-center gap-1 rounded-full bg-neutral-900 px-3 py-1 text-[11px] font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-50 dark:bg-white dark:text-neutral-900"
          @click="handleExportMarkdown"
        >
          <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
            <polyline points="7 10 12 15 17 10" />
            <line x1="12" y1="15" x2="12" y2="3" />
          </svg>
          <span>{{ exporting ? '导出中...' : '导出 MD' }}</span>
        </button>

        <button
          type="button"
          :disabled="deletingId === itinerary.itineraryId"
          class="inline-flex h-7 w-7 items-center justify-center rounded-full border border-neutral-200 text-neutral-400 hover:border-red-300 hover:text-red-600 disabled:opacity-40 dark:border-neutral-700 dark:hover:border-red-800 dark:hover:text-red-400"
          title="删除该行程"
          @click="emit('deleteItinerary', itinerary.itineraryId)"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <polyline points="3 6 5 6 21 6" />
            <path d="M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6" />
          </svg>
        </button>
      </div>
    </div>

    <!-- Scrollable Itinerary Content -->
    <div class="flex-1 space-y-4 overflow-y-auto p-4">
      <!-- Title & Meta -->
      <div>
        <h2 class="text-base font-semibold tracking-tight text-neutral-900 dark:text-neutral-100">
          {{ itinerary.title }}
        </h2>
        <div class="mt-1 flex flex-wrap items-center gap-2 text-xs text-neutral-500 dark:text-neutral-400">
          <span>{{ itinerary.cityName || itinerary.cityCode }}</span>
          <span v-if="itinerary.travelDate">
            {{ itinerary.travelDate }}{{ itinerary.weekdayLabel ? `（${itinerary.weekdayLabel}）` : '' }}
          </span>
          <span v-if="itinerary.startTime">{{ itinerary.startTime }} 出发</span>
        </div>
        <p
          v-if="itinerary.rationale"
          class="mt-2 rounded-xl border border-neutral-200/80 bg-surface-subtle/60 px-3 py-2 text-xs leading-relaxed text-neutral-600 dark:border-neutral-800 dark:bg-surface-elevatedDark/40 dark:text-neutral-300"
        >
          {{ itinerary.rationale }}
        </p>
      </div>

      <p
        v-if="exportError"
        class="rounded-xl border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
      >
        {{ exportError }}
      </p>

      <!-- Java Deterministic Hard-Constraint Verification Card -->
      <section
        v-if="itinerary.constraintReport"
        :class="[
          'rounded-2xl border p-3.5',
          itinerary.constraintReport.passed
            ? 'border-teal-200/90 bg-teal-50/50 dark:border-teal-900/60 dark:bg-teal-950/25'
            : 'border-amber-200/90 bg-amber-50/60 dark:border-amber-900/60 dark:bg-amber-950/25',
        ]"
      >
        <div class="flex items-center justify-between gap-2">
          <h3
            :class="[
              'text-xs font-semibold',
              itinerary.constraintReport.passed
                ? 'text-teal-900 dark:text-teal-200'
                : 'text-amber-900 dark:text-amber-200',
            ]"
          >
            {{ itinerary.constraintReport.passed ? 'Java 硬约束校验通过' : '存在约束提醒项' }}
          </h3>
          <span class="rounded-full border border-neutral-200/80 bg-white/80 px-2 py-0.5 text-[10px] text-neutral-600 dark:border-neutral-700 dark:bg-neutral-900/60 dark:text-neutral-300">
            反思重排 {{ itinerary.constraintReport.replanRetries }} 轮
          </span>
        </div>

        <div class="mt-2.5 grid grid-cols-3 gap-2 text-center">
          <div class="rounded-xl bg-white/80 px-2 py-1.5 dark:bg-neutral-900/50">
            <p class="text-[10px] text-neutral-400">闭馆冲突</p>
            <p class="mt-0.5 text-xs font-semibold text-neutral-900 dark:text-neutral-100">
              {{ itinerary.constraintReport.closedDayConflicts }} 处
            </p>
          </div>
          <div class="rounded-xl bg-white/80 px-2 py-1.5 dark:bg-neutral-900/50">
            <p class="text-[10px] text-neutral-400">真实总通勤</p>
            <p class="mt-0.5 text-xs font-semibold text-neutral-900 dark:text-neutral-100">
              {{ itinerary.constraintReport.totalTransitMinutes }} 分钟
            </p>
          </div>
          <div class="rounded-xl bg-white/80 px-2 py-1.5 dark:bg-neutral-900/50">
            <p class="text-[10px] text-neutral-400">预估消费</p>
            <p class="mt-0.5 text-xs font-semibold text-neutral-900 dark:text-neutral-100">
              ¥{{ itinerary.constraintReport.estimatedTotalCostRmb }}
            </p>
          </div>
        </div>

        <p
          v-if="itinerary.constraintReport.excludedPoiNames && itinerary.constraintReport.excludedPoiNames.length > 0"
          class="mt-2.5 text-[11px] leading-relaxed text-amber-800 dark:text-amber-300"
        >
          已自动避开当日闭馆/冲突地点：{{ itinerary.constraintReport.excludedPoiNames.join('、') }}
        </p>

        <ul
          v-if="itinerary.constraintReport.violations && itinerary.constraintReport.violations.length > 0"
          class="mt-2 space-y-1 text-[11px] text-amber-900 dark:text-amber-200"
        >
          <li v-for="(v, idx) in itinerary.constraintReport.violations" :key="idx">
            · {{ v }}
          </li>
        </ul>

        <ul
          v-if="itinerary.constraintReport.warnings && itinerary.constraintReport.warnings.length > 0"
          class="mt-2 space-y-1 text-[11px] text-neutral-600 dark:text-neutral-300"
        >
          <li v-for="(w, idx) in itinerary.constraintReport.warnings" :key="idx">
            · {{ w }}
          </li>
        </ul>
      </section>

      <!-- Timeline Schedule -->
      <section class="space-y-1.5">
        <h3 class="text-xs font-semibold text-neutral-900 dark:text-neutral-100">
          顺路时间表（点击站点定位地图）
        </h3>

        <div v-for="stop in itinerary.schedule" :key="`${stop.order}_${stop.poiId}`">
          <!-- Transit Leg Connector -->
          <div
            v-if="stop.order > 1"
            class="my-1.5 flex items-center gap-2 pl-3 text-[11px] text-neutral-400 dark:text-neutral-500"
          >
            <span class="h-4 w-px bg-neutral-300 dark:bg-neutral-700" />
            <span class="rounded-full border border-neutral-200/80 bg-surface-subtle px-2 py-0.5 text-[10px] text-neutral-600 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-300">
              {{ stop.transitMode === 'walking' ? '步行' : '驾车/打车' }} {{ stop.transitMinutes }} 分钟
              <template v-if="stop.transitDistanceMeters > 0">
                · {{ formatDistance(stop.transitDistanceMeters) }}
              </template>
            </span>
          </div>

          <!-- Stop Card -->
          <button
            type="button"
            class="flex w-full items-start gap-3 rounded-2xl border border-neutral-200/80 bg-white p-3 text-left transition-colors hover:border-neutral-400 hover:bg-surface-subtle/50 dark:border-neutral-800 dark:bg-surface-elevatedDark/30 dark:hover:border-neutral-600"
            @click="emit('focusStop', stop)"
          >
            <span class="mt-0.5 inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-neutral-900 text-xs font-semibold text-white dark:bg-white dark:text-neutral-900">
              {{ stop.order }}
            </span>

            <div class="min-w-0 flex-1">
              <div class="flex items-center justify-between gap-2">
                <span class="truncate text-sm font-medium text-neutral-900 dark:text-neutral-100">
                  {{ stop.name }}
                </span>
                <span class="shrink-0 font-mono text-[11px] font-medium text-neutral-700 dark:text-neutral-300">
                  {{ stop.timeRange }}
                </span>
              </div>

              <div class="mt-1 flex flex-wrap items-center gap-1.5 text-[11px] text-neutral-500 dark:text-neutral-400">
                <span
                  :class="[
                    'rounded-full px-1.5 py-0.5 text-[10px]',
                    stop.placeType === 'FOOD'
                      ? 'bg-amber-100/80 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300'
                      : 'bg-teal-100/80 text-teal-800 dark:bg-teal-950/60 dark:text-teal-300',
                  ]"
                >
                  {{ stop.placeType === 'FOOD' ? '餐厅' : '景点' }}
                </span>
                <span>停留约 {{ stop.stayMinutes }} 分钟</span>
                <span v-if="stop.estimatedCostRmb > 0">· 预估 ¥{{ stop.estimatedCostRmb }}</span>
              </div>

              <p v-if="stop.note" class="mt-1.5 text-xs leading-relaxed text-neutral-600 dark:text-neutral-300">
                {{ stop.note }}
              </p>

              <p v-if="stop.address || stop.openHours" class="mt-1 truncate text-[10px] text-neutral-400 dark:text-neutral-500">
                {{ stop.address }}<template v-if="stop.openHours"> · 营业 {{ stop.openHours }}</template>
              </p>
            </div>
          </button>
        </div>
      </section>

      <!-- Other Saved Itineraries Switcher -->
      <section v-if="historyList.length > 1" class="border-t border-neutral-200/80 pt-3 dark:border-neutral-800">
        <p class="text-[11px] font-medium text-neutral-500 dark:text-neutral-400">
          历史已保存行程（{{ historyList.length }}）
        </p>
        <div class="mt-2 space-y-1.5">
          <button
            v-for="item in historyList"
            :key="item.itineraryId"
            type="button"
            :class="[
              'flex w-full items-center justify-between gap-2 rounded-xl border px-3 py-2 text-left text-xs transition-colors',
              item.itineraryId === itinerary.itineraryId
                ? 'border-neutral-900 bg-neutral-900 text-white dark:border-white dark:bg-white dark:text-neutral-900'
                : 'border-neutral-200/80 text-neutral-700 hover:bg-neutral-50 dark:border-neutral-800 dark:text-neutral-300 dark:hover:bg-neutral-800/60',
            ]"
            @click="emit('selectHistory', item)"
          >
            <span class="truncate font-medium">{{ item.title }}</span>
            <span class="shrink-0 text-[10px] opacity-75">{{ item.travelDate || item.cityName }}</span>
          </button>
        </div>
      </section>
    </div>
  </div>
</template>
