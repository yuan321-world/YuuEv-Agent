<script setup lang="ts">
import { nextTick, onUnmounted, ref, watch } from 'vue'
import type { MapNearbyPair, MapPlaceCard, MapPlaceVO } from '@/api/map'
import { startSseStream, type SseStreamHandle } from '@/api/sse'
import { useAuthStore } from '@/stores/auth'
import { useProviderStore } from '@/stores/provider'
import type { SseSourceItem } from '@/types/api'
import { renderSafeMarkdown } from '@/utils/markdown'

interface QaItem {
  key: string
  role: 'user' | 'assistant'
  content: string
  streaming?: boolean
  error?: string
}

const props = defineProps<{
  place: MapPlaceVO
  cityCode: string
  saved: boolean
  savingBusy: boolean
  initialCard?: MapPlaceCard | null
}>()

const emit = defineEmits<{
  (e: 'back'): void
  (e: 'toggleSave', card: MapPlaceCard | null): void
  (e: 'jumpNearby', pair: MapNearbyPair): void
  (e: 'cardReady', poiId: string, card: MapPlaceCard): void
}>()

const authStore = useAuthStore()
const providerStore = useProviderStore()

const scrollBodyRef = ref<HTMLElement | null>(null)
const exploring = ref(false)
const exploreStage = ref<string | null>(null)
const exploreStreamText = ref('')
const exploreError = ref<string | null>(null)
const activeModelId = ref<string | null>(null)
const sources = ref<SseSourceItem[]>([])
const placeCard = ref<MapPlaceCard | null>(null)

const qaItems = ref<QaItem[]>([])
const askInput = ref('')
const asking = ref(false)

let exploreHandle: SseStreamHandle | null = null
let askHandle: SseStreamHandle | null = null

const quickQuestions = [
  '需要提前预约或排队吗？',
  '什么时候去体验最好？',
  '附近还有什么顺路好吃的？',
]

const stopActiveStreams = (): void => {
  if (exploreHandle) {
    void exploreHandle.stop()
    exploreHandle = null
  }
  if (askHandle) {
    void askHandle.stop()
    askHandle = null
  }
  exploring.value = false
  asking.value = false
}

const runExplore = async (forceRefresh = false): Promise<void> => {
  stopActiveStreams()
  exploreError.value = null

  if (!forceRefresh && props.initialCard) {
    placeCard.value = props.initialCard
    activeModelId.value = props.initialCard.modelId ?? null
    sources.value = props.initialCard.sources ?? []
    exploreStreamText.value = props.initialCard.rawMarkdown ?? ''
    exploreStage.value = null
    return
  }

  placeCard.value = null
  activeModelId.value = null
  sources.value = []
  exploreStreamText.value = ''
  exploring.value = true
  exploreStage.value = `正在核对「${props.place.name}」高德真实 POI 与多源口碑...`

  const payload: Record<string, unknown> = {
    cityCode: props.cityCode,
    place: props.place,
    forceRefresh,
  }
  if (authStore.isAuthenticated) {
    if (providerStore.selectedModelId) {
      payload.modelId = providerStore.selectedModelId
    }
    if (providerStore.selectedFreeProviderCode) {
      payload.freeProviderCode = providerStore.selectedFreeProviderCode
    }
  }

  const currentPoiId = props.place.poiId
  const handle = startSseStream(
    `/api/map/places/${encodeURIComponent(currentPoiId)}/explore`,
    payload,
    {
      onStatus: (st) => {
        if (props.place.poiId !== currentPoiId) return
        exploreStage.value = st.text || null
        if (st.model) {
          activeModelId.value = st.model
        }
      },
      onSources: (items) => {
        if (props.place.poiId !== currentPoiId) return
        sources.value = items
      },
      onToken: (delta) => {
        if (props.place.poiId !== currentPoiId) return
        exploreStage.value = null
        exploreStreamText.value += delta.delta
      },
      onPlaceCard: (rawCard) => {
        if (props.place.poiId !== currentPoiId) return
        const typed = rawCard as unknown as MapPlaceCard
        placeCard.value = typed
        if (typed.modelId) {
          activeModelId.value = typed.modelId
        }
        if (typed.sources && typed.sources.length > 0) {
          sources.value = typed.sources
        }
        emit('cardReady', currentPoiId, typed)
      },
      onError: (err) => {
        if (props.place.poiId !== currentPoiId) return
        exploreError.value = err.message
      },
    }
  )
  exploreHandle = handle
  await handle.finished
  if (exploreHandle === handle) {
    exploring.value = false
    exploreStage.value = null
    exploreHandle = null
  }
}

const scrollToBottom = async (): Promise<void> => {
  await nextTick()
  const el = scrollBodyRef.value
  if (el) {
    el.scrollTop = el.scrollHeight
  }
}

const sendAsk = async (rawQuestion?: string): Promise<void> => {
  const q = (rawQuestion ?? askInput.value).trim()
  if (!q || asking.value) return
  if (!rawQuestion) {
    askInput.value = ''
  }

  const history = qaItems.value
    .filter((item) => !item.error && item.content.trim().length > 0)
    .slice(-10)
    .map((item) => ({ role: item.role, content: item.content }))

  const userItem: QaItem = {
    key: `u_${Date.now()}`,
    role: 'user',
    content: q,
  }
  const assistantItem: QaItem = {
    key: `a_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
    role: 'assistant',
    content: '',
    streaming: true,
  }
  qaItems.value.push(userItem, assistantItem)
  await scrollToBottom()

  const target = qaItems.value[qaItems.value.length - 1]
  if (!target) return

  asking.value = true
  const payload: Record<string, unknown> = {
    cityCode: props.cityCode,
    place: props.place,
    question: q,
    history,
    aiSummary: placeCard.value ?? undefined,
  }
  if (authStore.isAuthenticated) {
    if (providerStore.selectedModelId) {
      payload.modelId = providerStore.selectedModelId
    }
    if (providerStore.selectedFreeProviderCode) {
      payload.freeProviderCode = providerStore.selectedFreeProviderCode
    }
  }

  const handle = startSseStream(
    `/api/map/places/${encodeURIComponent(props.place.poiId)}/ask`,
    payload,
    {
      onToken: (delta) => {
        target.content += delta.delta
        void scrollToBottom()
      },
      onError: (err) => {
        target.error = err.message
      },
    }
  )
  askHandle = handle
  await handle.finished
  target.streaming = false
  if (askHandle === handle) {
    asking.value = false
    askHandle = null
  }
}

watch(
  () => props.place.poiId,
  () => {
    qaItems.value = []
    askInput.value = ''
    void runExplore(false)
  },
  { immediate: true }
)

onUnmounted(() => {
  stopActiveStreams()
})
</script>

<template>
  <div class="flex h-full flex-col">
    <!-- Top Header -->
    <div class="flex items-center justify-between gap-2 border-b border-neutral-200/80 px-4 py-3 dark:border-neutral-800">
      <button
        type="button"
        class="inline-flex items-center gap-1 text-xs text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white"
        @click="emit('back')"
      >
        <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <polyline points="15 18 9 12 15 6" />
        </svg>
        <span>返回列表</span>
      </button>

      <div class="flex items-center gap-1.5">
        <button
          type="button"
          :disabled="exploring"
          class="inline-flex items-center gap-1 rounded-full border border-neutral-200 px-2.5 py-1 text-[11px] text-neutral-600 transition-colors hover:bg-neutral-100 disabled:opacity-40 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800"
          title="重新并行收集高德与多源口碑"
          @click="runExplore(true)"
        >
          <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <polyline points="23 4 23 10 17 10" />
            <path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10" />
          </svg>
          <span>重新分析</span>
        </button>

        <button
          type="button"
          :disabled="savingBusy"
          :class="[
            'inline-flex items-center gap-1 rounded-full px-3 py-1 text-[11px] font-medium transition-colors disabled:opacity-50',
            saved
              ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
              : 'border border-neutral-300 text-neutral-800 hover:bg-neutral-100 dark:border-neutral-600 dark:text-neutral-100 dark:hover:bg-neutral-800',
          ]"
          @click="emit('toggleSave', placeCard)"
        >
          <svg class="h-3 w-3" viewBox="0 0 24 24" :fill="saved ? 'currentColor' : 'none'" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M19 21l-7-5-7 5V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2z" />
          </svg>
          <span>{{ saved ? '已加入行程' : '+ 加入行程' }}</span>
        </button>
      </div>
    </div>

    <!-- Scrollable Detail + Agent Cards + Follow-up Q&A -->
    <div ref="scrollBodyRef" class="flex-1 space-y-4 overflow-y-auto p-4">
      <!-- Photo Strip -->
      <div
        v-if="place.photos && place.photos.length > 0"
        class="flex gap-2 overflow-x-auto pb-1"
      >
        <img
          v-for="(url, idx) in place.photos"
          :key="idx"
          :src="url"
          :alt="place.name"
          class="h-28 w-44 shrink-0 rounded-xl border border-neutral-200/80 object-cover dark:border-neutral-700"
          loading="lazy"
        />
      </div>

      <!-- Place Title & Real Amap Facts -->
      <div>
        <div class="flex items-start justify-between gap-2">
          <h2 class="text-base font-semibold tracking-tight text-neutral-900 dark:text-neutral-100">
            {{ place.name }}
          </h2>
          <span
            :class="[
              'shrink-0 rounded-full px-2 py-0.5 text-[10px] font-medium',
              place.placeType === 'FOOD'
                ? 'bg-amber-100/80 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300'
                : 'bg-teal-100/80 text-teal-800 dark:bg-teal-950/60 dark:text-teal-300',
            ]"
          >
            {{ place.placeType === 'FOOD' ? '餐厅美食' : '热门景点' }}
          </span>
        </div>

        <div class="mt-1 flex flex-wrap items-center gap-2 text-xs text-neutral-500 dark:text-neutral-400">
          <span>{{ place.category }}</span>
          <span v-if="place.rating !== null" class="font-medium text-neutral-800 dark:text-neutral-200">
            评分 {{ place.rating.toFixed(1) }}
          </span>
          <span v-if="place.avgCost">{{ place.avgCost }}</span>
        </div>

        <div class="mt-2.5 space-y-1 rounded-xl border border-neutral-200/80 bg-surface-subtle/60 px-3 py-2.5 text-[11px] dark:border-neutral-800 dark:bg-surface-elevatedDark/40">
          <p class="text-neutral-600 dark:text-neutral-300">
            <span class="mr-1.5 text-neutral-400">地址</span>
            {{ place.district ? `${place.district} · ` : '' }}{{ place.address || '暂无详细地址' }}
          </p>
          <p v-if="place.openHours" class="text-neutral-600 dark:text-neutral-300">
            <span class="mr-1.5 text-neutral-400">营业</span>
            {{ place.openHours }}
          </p>
          <p v-if="place.tel" class="text-neutral-600 dark:text-neutral-300">
            <span class="mr-1.5 text-neutral-400">电话</span>
            {{ place.tel }}
          </p>
        </div>
      </div>

      <!-- Map Agent Model & Cache Meta -->
      <div
        v-if="activeModelId || placeCard?.cacheHit"
        class="flex flex-wrap items-center gap-1.5 text-[10px] text-neutral-400 dark:text-neutral-500"
      >
        <span
          v-if="activeModelId"
          class="rounded-full border border-neutral-200/80 bg-surface-subtle px-2 py-0.5 font-mono text-neutral-500 dark:border-neutral-800 dark:bg-neutral-800/70 dark:text-neutral-400"
        >
          {{ activeModelId }}
        </span>
        <span
          v-if="placeCard?.cacheHit"
          class="rounded-full border border-teal-200/80 bg-teal-50/70 px-2 py-0.5 text-teal-700 dark:border-teal-900/60 dark:bg-teal-950/40 dark:text-teal-300"
        >
          缓存秒开
        </span>
      </div>

      <!-- Map Agent Live Status / Error -->
      <div
        v-if="exploreStage"
        class="flex items-center gap-2 rounded-xl border border-neutral-200/80 bg-surface-subtle/70 px-3 py-2 text-xs text-neutral-600 dark:border-neutral-700 dark:bg-surface-elevatedDark/50 dark:text-neutral-300"
      >
        <span class="inline-block h-2 w-2 animate-pulse rounded-full bg-neutral-700 dark:bg-neutral-300" />
        <span>{{ exploreStage }}</span>
      </div>

      <p
        v-if="exploreError"
        class="rounded-xl border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
      >
        {{ exploreError }}
      </p>

      <!-- Streaming Markdown Preview (while generating before structured card lands) -->
      <div
        v-if="exploring && exploreStreamText && !placeCard"
        class="markdown-body rounded-2xl border border-neutral-200/80 bg-white p-3.5 text-xs text-neutral-800 dark:border-neutral-800 dark:bg-surface-elevatedDark/30 dark:text-neutral-200"
        v-html="renderSafeMarkdown(exploreStreamText)"
      />

      <!-- Structured AI Exploration Cards -->
      <div v-if="placeCard" class="space-y-3">
        <!-- Recommend Reasons -->
        <section
          v-if="placeCard.recommendReasons.length > 0"
          class="rounded-2xl border border-neutral-200/80 bg-white p-3.5 dark:border-neutral-800 dark:bg-surface-elevatedDark/30"
        >
          <h3 class="text-xs font-semibold text-neutral-900 dark:text-neutral-100">
            AI 推荐理由
          </h3>
          <ul class="mt-2 space-y-1.5 text-xs leading-relaxed text-neutral-600 dark:text-neutral-300">
            <li v-for="(item, i) in placeCard.recommendReasons" :key="i" class="flex gap-2">
              <span class="mt-1.5 h-1 w-1 shrink-0 rounded-full bg-neutral-400" />
              <span>{{ item }}</span>
            </li>
          </ul>
        </section>

        <!-- Must-See / Must-Order -->
        <section
          v-if="placeCard.mustItems.length > 0"
          class="rounded-2xl border border-neutral-200/80 bg-white p-3.5 dark:border-neutral-800 dark:bg-surface-elevatedDark/30"
        >
          <h3 class="text-xs font-semibold text-neutral-900 dark:text-neutral-100">
            {{ place.placeType === 'FOOD' ? '必点菜品与特色' : '必看亮点与玩法' }}
          </h3>
          <ul class="mt-2 space-y-1.5 text-xs leading-relaxed text-neutral-600 dark:text-neutral-300">
            <li v-for="(item, i) in placeCard.mustItems" :key="i" class="flex gap-2">
              <span class="mt-1.5 h-1 w-1 shrink-0 rounded-full bg-teal-600 dark:bg-teal-400" />
              <span>{{ item }}</span>
            </li>
          </ul>
        </section>

        <!-- Real Pitfalls Warning -->
        <section
          v-if="placeCard.pitfalls.length > 0"
          class="rounded-2xl border border-amber-200/90 bg-amber-50/60 p-3.5 dark:border-amber-900/60 dark:bg-amber-950/25"
        >
          <h3 class="text-xs font-semibold text-amber-900 dark:text-amber-200">
            真实避坑提醒
          </h3>
          <ul class="mt-2 space-y-1.5 text-xs leading-relaxed text-amber-900/85 dark:text-amber-200/85">
            <li v-for="(item, i) in placeCard.pitfalls" :key="i" class="flex gap-2">
              <span class="mt-1.5 h-1 w-1 shrink-0 rounded-full bg-amber-600" />
              <span>{{ item }}</span>
            </li>
          </ul>
        </section>

        <!-- Best Time & Tips -->
        <section
          v-if="placeCard.tips.length > 0"
          class="rounded-2xl border border-neutral-200/80 bg-surface-subtle/50 p-3.5 dark:border-neutral-800 dark:bg-surface-elevatedDark/30"
        >
          <h3 class="text-xs font-semibold text-neutral-900 dark:text-neutral-100">
            最佳时段与顺路贴士
          </h3>
          <ul class="mt-2 space-y-1.5 text-xs leading-relaxed text-neutral-600 dark:text-neutral-300">
            <li v-for="(item, i) in placeCard.tips" :key="i" class="flex gap-2">
              <span class="mt-1.5 h-1 w-1 shrink-0 rounded-full bg-neutral-400" />
              <span>{{ item }}</span>
            </li>
          </ul>
        </section>

        <!-- Clickable Nearby Pairs (Jump on Map!) -->
        <section
          v-if="placeCard.nearbyPairs && placeCard.nearbyPairs.length > 0"
          class="space-y-2"
        >
          <h3 class="text-xs font-semibold text-neutral-900 dark:text-neutral-100">
            周边顺路推荐（点击地图联动跳转）
          </h3>
          <div class="flex flex-wrap gap-1.5">
            <button
              v-for="pair in placeCard.nearbyPairs"
              :key="pair.poiId"
              type="button"
              class="inline-flex items-center gap-1.5 rounded-full border border-neutral-200 bg-white px-2.5 py-1 text-[11px] text-neutral-700 transition-colors hover:border-neutral-900 hover:bg-neutral-50 dark:border-neutral-700 dark:bg-surface-elevatedDark/60 dark:text-neutral-200 dark:hover:border-neutral-300"
              @click="emit('jumpNearby', pair)"
            >
              <span
                :class="[
                  'h-1.5 w-1.5 rounded-full',
                  pair.placeType === 'FOOD' ? 'bg-amber-600' : 'bg-teal-700',
                ]"
              />
              <span class="max-w-[140px] truncate font-medium">{{ pair.name }}</span>
              <span v-if="pair.distanceMeters" class="text-[10px] text-neutral-400">
                {{ pair.distanceMeters < 1000 ? `${pair.distanceMeters}m` : `${(pair.distanceMeters / 1000).toFixed(1)}km` }}
              </span>
            </button>
          </div>
        </section>
      </div>

      <!-- Data Sources Attribution -->
      <div v-if="sources.length > 0" class="flex flex-wrap items-center gap-1.5 pt-1">
        <span class="text-[10px] text-neutral-400">信息来源：</span>
        <template v-for="(src, idx) in sources" :key="idx">
          <a
            v-if="src.url"
            :href="src.url"
            target="_blank"
            rel="noopener noreferrer"
            class="rounded-full border border-neutral-200 px-2 py-0.5 text-[10px] text-neutral-500 hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:text-neutral-400 dark:hover:text-neutral-100"
          >
            {{ src.label }}
          </a>
          <span
            v-else
            class="rounded-full border border-neutral-200/80 bg-surface-subtle px-2 py-0.5 text-[10px] text-neutral-500 dark:border-neutral-800 dark:bg-neutral-800/70 dark:text-neutral-400"
          >
            {{ src.label }}
          </span>
        </template>
      </div>

      <!-- In-Panel Multi-turn Grounded Q&A -->
      <div class="border-t border-neutral-200/80 pt-3 dark:border-neutral-800">
        <p class="text-xs font-medium text-neutral-700 dark:text-neutral-200">
          针对「{{ place.name }}」继续追问
        </p>

        <div v-if="qaItems.length === 0" class="mt-2 flex flex-wrap gap-1.5">
          <button
            v-for="q in quickQuestions"
            :key="q"
            type="button"
            class="rounded-full border border-neutral-200 px-2.5 py-1 text-[11px] text-neutral-600 hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:text-neutral-400 dark:hover:text-neutral-100"
            @click="sendAsk(q)"
          >
            {{ q }}
          </button>
        </div>

        <div v-else class="mt-2.5 space-y-3">
          <div
            v-for="item in qaItems"
            :key="item.key"
            :class="item.role === 'user' ? 'flex justify-end' : 'flex justify-start'"
          >
            <div
              v-if="item.role === 'user'"
              class="max-w-[85%] rounded-2xl bg-neutral-100 px-3 py-1.5 text-xs text-neutral-900 dark:bg-neutral-800 dark:text-neutral-100"
            >
              {{ item.content }}
            </div>
            <div v-else class="w-full text-xs text-neutral-800 dark:text-neutral-200">
              <div
                v-if="item.content"
                class="markdown-body text-xs"
                v-html="renderSafeMarkdown(item.content)"
              />
              <span v-else-if="item.streaming" class="text-[11px] text-neutral-400">
                正在思考回答...
              </span>
              <p v-if="item.error" class="mt-1 text-[11px] text-red-600 dark:text-red-400">
                {{ item.error }}
              </p>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- Bottom Follow-up Input Bar -->
    <form
      class="flex items-center gap-2 border-t border-neutral-200/80 px-3 py-2.5 dark:border-neutral-800"
      @submit.prevent="sendAsk()"
    >
      <input
        v-model="askInput"
        type="text"
        :placeholder="`追问关于${place.name}的细节...`"
        class="min-w-0 flex-1 rounded-full border border-neutral-200 bg-surface-subtle/60 px-3.5 py-1.5 text-xs text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:bg-white focus:outline-none dark:border-neutral-700 dark:bg-surface-elevatedDark dark:text-neutral-100"
      />
      <button
        type="submit"
        :disabled="asking || !askInput.trim()"
        class="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-neutral-900 text-white transition-opacity hover:opacity-90 disabled:opacity-35 dark:bg-white dark:text-neutral-900"
        title="发送追问"
      >
        <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <line x1="12" y1="19" x2="12" y2="5" />
          <polyline points="5 12 12 5 19 12" />
        </svg>
      </button>
    </form>
  </div>
</template>
