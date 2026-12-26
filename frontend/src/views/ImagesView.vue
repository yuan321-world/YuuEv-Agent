<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  deleteGalleryImage,
  fetchGalleryImages,
  fetchImageModels,
  generateStudioImage,
  type GeneratedImageVO,
  type ImageAspectRatio,
  type ImageModelOptionVO,
} from '@/api/images'
import { useAuthStore } from '@/stores/auth'
import { useExtensionStore } from '@/stores/extensions'
import { useProviderStore } from '@/stores/provider'

const router = useRouter()
const authStore = useAuthStore()
const extensionStore = useExtensionStore()
const providerStore = useProviderStore()

const imagePluginEnabled = computed(() => extensionStore.isPluginEnabled('image_gen'))

const promptText = ref('')
const aspectRatio = ref<ImageAspectRatio>('1:1')
const models = ref<ImageModelOptionVO[]>([])
const selectedModelKey = ref<string>('')
const images = ref<GeneratedImageVO[]>([])
const loadingGallery = ref(false)
const generating = ref(false)
const deletingId = ref<number | null>(null)
const errorText = ref<string | null>(null)
const lightboxImage = ref<GeneratedImageVO | null>(null)
const copiedPromptId = ref<number | null>(null)

const ratioOptions: { value: ImageAspectRatio; label: string; desc: string }[] = [
  { value: '1:1', label: '1:1', desc: '方图' },
  { value: '16:9', label: '16:9', desc: '横幅' },
  { value: '3:4', label: '3:4', desc: '竖版' },
]

const promptPresets = [
  '极简新中式水墨插画，江南雨后青石小桥与乌篷船，高留白，细腻线条',
  '现代建筑摄影，阳光穿透玻璃幕墙洒在极简水泥美术馆中庭，光影克制',
  '赛博朋克重庆洪崖洞夜景，雨后反光石板路，霓虹与薄雾层次分明',
  '手绘风南京明城墙秋日梧桐大道，温暖午后光感，绘本插画质感',
]

const modelOptionKey = (m: ImageModelOptionVO): string => {
  if (m.providerId != null) {
    return `provider:${m.providerId}:${m.id}`
  }
  return `${m.freeProviderCode ?? 'free'}:${m.id}`
}

const customModels = computed(() => models.value.filter((m) => !m.isFree))
const freeModels = computed(() => models.value.filter((m) => m.isFree))

const selectedModelOption = computed<ImageModelOptionVO | null>(() => {
  if (!selectedModelKey.value) return models.value[0] ?? null
  return models.value.find((m) => modelOptionKey(m) === selectedModelKey.value) ?? models.value[0] ?? null
})

const loadStudioData = async (): Promise<void> => {
  if (!authStore.isAuthenticated) {
    models.value = []
    images.value = []
    return
  }
  loadingGallery.value = true
  errorText.value = null
  try {
    const [modelList, galleryList] = await Promise.all([
      fetchImageModels(),
      fetchGalleryImages(60),
    ])
    models.value = modelList
    images.value = galleryList
    if (modelList.length > 0) {
      const stillValid = modelList.some((m) => modelOptionKey(m) === selectedModelKey.value)
      if (!selectedModelKey.value || !stillValid) {
        const first = modelList[0]
        if (first) {
          selectedModelKey.value = modelOptionKey(first)
        }
      }
    }
  } catch (err: unknown) {
    errorText.value = err instanceof Error ? err.message : '加载图片画室失败'
  } finally {
    loadingGallery.value = false
  }
}

const handleGenerate = async (): Promise<void> => {
  if (!authStore.isAuthenticated) {
    authStore.openModal('login')
    return
  }
  if (!imagePluginEnabled.value) {
    errorText.value = '你已在「插件与 Skill」中心停用「AI 文生图」插件，请先重新启用'
    return
  }
  const prompt = promptText.value.trim()
  if (!prompt || generating.value) return

  generating.value = true
  errorText.value = null
  try {
    const chosen = selectedModelOption.value
    const created = await generateStudioImage({
      prompt,
      providerId: chosen?.providerId ?? undefined,
      modelId: chosen?.id,
      freeProviderCode: chosen?.freeProviderCode ?? undefined,
      aspectRatio: aspectRatio.value,
    })
    images.value = [created, ...images.value]
  } catch (err: unknown) {
    errorText.value = err instanceof Error ? err.message : '生成图片失败，请稍后重试'
  } finally {
    generating.value = false
  }
}

const handleDelete = async (img: GeneratedImageVO): Promise<void> => {
  if (deletingId.value === img.id) return
  deletingId.value = img.id
  try {
    await deleteGalleryImage(img.id)
    images.value = images.value.filter((item) => item.id !== img.id)
    if (lightboxImage.value?.id === img.id) {
      lightboxImage.value = null
    }
  } catch (err: unknown) {
    errorText.value = err instanceof Error ? err.message : '删除图片失败'
  } finally {
    deletingId.value = null
  }
}

const copyPrompt = async (img: GeneratedImageVO): Promise<void> => {
  try {
    await navigator.clipboard.writeText(img.prompt)
    copiedPromptId.value = img.id
    window.setTimeout(() => {
      if (copiedPromptId.value === img.id) {
        copiedPromptId.value = null
      }
    }, 1800)
  } catch {
    // ignore
  }
}

const handleTextareaKeydown = (event: KeyboardEvent): void => {
  if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') {
    event.preventDefault()
    void handleGenerate()
  }
}

const handleEscape = (event: KeyboardEvent): void => {
  if (event.key === 'Escape' && lightboxImage.value) {
    lightboxImage.value = null
  }
}

const aspectClass = (ratio: string): string => {
  if (ratio === '16:9') return 'aspect-video'
  if (ratio === '3:4') return 'aspect-[3/4]'
  return 'aspect-square'
}

watch(
  () => authStore.isAuthenticated,
  (loggedIn) => {
    if (loggedIn) {
      void loadStudioData()
    } else {
      models.value = []
      images.value = []
      lightboxImage.value = null
    }
  }
)

watch(
  () => providerStore.settingsModalOpen,
  (isOpen, wasOpen) => {
    if (wasOpen && !isOpen && authStore.isAuthenticated) {
      void loadStudioData()
    }
  }
)

onMounted(() => {
  window.addEventListener('keydown', handleEscape)
  void extensionStore.ensureLoaded()
  void loadStudioData()
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleEscape)
})
</script>

<template>
  <div class="mx-auto flex h-full w-full max-w-5xl flex-col px-4 py-6 sm:px-8">
    <!-- Guest Login Gate -->
    <div
      v-if="!authStore.isAuthenticated"
      class="flex flex-1 flex-col items-center justify-center text-center"
    >
      <div class="inline-flex h-12 w-12 items-center justify-center rounded-2xl border border-neutral-200 text-neutral-600 dark:border-neutral-700 dark:text-neutral-300">
        <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
          <rect x="3" y="3" width="18" height="18" rx="2" />
          <circle cx="8.5" cy="8.5" r="1.5" />
          <polyline points="21 15 16 10 5 21" />
        </svg>
      </div>
      <h2 class="mt-4 text-lg font-medium text-neutral-900 dark:text-neutral-100">
        图片画室
      </h2>
      <p class="mt-2 max-w-md text-sm text-neutral-500 dark:text-neutral-400">
        登录后即可免费使用智谱 CogView-3-Flash 或个人接入的生图模型创作，并与对话中生成的图片自动双向同步到个人画廊。
      </p>
      <button
        type="button"
        class="mt-5 rounded-full bg-neutral-900 px-5 py-2 text-xs font-medium text-white transition-opacity hover:opacity-90 dark:bg-white dark:text-neutral-900"
        @click="authStore.openModal('login')"
      >
        登录开启图片画室
      </button>
    </div>

    <!-- Authenticated Image Studio -->
    <template v-else>
      <!-- Disabled Plugin Notice -->
      <div
        v-if="!imagePluginEnabled"
        class="mb-4 flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-amber-200 bg-amber-50/90 px-4 py-2.5 text-xs text-amber-900 dark:border-amber-900/60 dark:bg-amber-950/40 dark:text-amber-200"
      >
        <span>「AI 文生图」插件当前已停用，重新启用后即可继续生成图片（历史画廊仍可正常浏览与下载）。</span>
        <button
          type="button"
          class="shrink-0 rounded-full bg-neutral-900 px-3 py-1 text-[11px] font-medium text-white hover:opacity-90 dark:bg-white dark:text-neutral-900"
          @click="router.push('/extensions')"
        >
          前往开启插件
        </button>
      </div>

      <!-- Studio Composer Card -->
      <section
        data-snow-ledge="composer"
        class="rounded-3xl border border-neutral-200 bg-white p-4 shadow-sm dark:border-neutral-800 dark:bg-surface-elevatedDark"
      >
        <textarea
          v-model="promptText"
          rows="3"
          placeholder="描述你想生成的画面细节、构图与光线（Ctrl + Enter 快速生成）..."
          class="w-full resize-none bg-transparent text-sm leading-relaxed text-neutral-900 placeholder-neutral-400 focus:outline-none dark:text-neutral-100 dark:placeholder-neutral-500"
          @keydown="handleTextareaKeydown"
        />

        <!-- Quick Inspiration Chips when Empty -->
        <div
          v-if="!promptText.trim()"
          class="mt-2 flex flex-wrap gap-1.5"
        >
          <button
            v-for="(preset, idx) in promptPresets"
            :key="idx"
            type="button"
            class="max-w-full truncate rounded-full border border-neutral-200/90 px-2.5 py-1 text-[11px] text-neutral-500 transition-colors hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:text-neutral-400 dark:hover:border-neutral-500 dark:hover:text-neutral-100"
            @click="promptText = preset"
          >
            {{ preset.slice(0, 26) }}…
          </button>
        </div>

        <!-- Bottom Controls Bar -->
        <div class="mt-3 flex flex-wrap items-center justify-between gap-2 border-t border-neutral-100 pt-3 dark:border-neutral-800">
          <div class="flex flex-wrap items-center gap-2">
            <!-- Model Selector + Custom API Key Entry -->
            <div class="inline-flex flex-wrap items-center gap-1.5">
              <select
                v-if="models.length > 0"
                v-model="selectedModelKey"
                class="max-w-[260px] rounded-full border border-neutral-200 bg-surface-subtle/80 px-3 py-1.5 text-xs text-neutral-800 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
              >
                <optgroup v-if="customModels.length > 0" label="我的自定义 API">
                  <option
                    v-for="m in customModels"
                    :key="modelOptionKey(m)"
                    :value="modelOptionKey(m)"
                  >
                    {{ m.id }} · {{ m.providerName }}
                  </option>
                </optgroup>
                <optgroup v-if="freeModels.length > 0" label="内置免费">
                  <option
                    v-for="m in freeModels"
                    :key="modelOptionKey(m)"
                    :value="modelOptionKey(m)"
                  >
                    {{ m.id }}（免费）
                  </option>
                </optgroup>
              </select>

              <button
                type="button"
                class="inline-flex items-center gap-1 rounded-full border border-neutral-200 px-3 py-1.5 text-xs text-neutral-600 transition-colors hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:text-neutral-300 dark:hover:border-neutral-500 dark:hover:text-white"
                title="配置个人生图 API Key 与模型"
                @click="providerStore.openSettingsModal('image')"
              >
                <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M21 2l-2 2m-7.61 7.61a5.5 5.5 0 1 1-7.778 7.778 5.5 5.5 0 0 1 7.777-7.777zm0 0L15.5 7.5m0 0l3 3L22 7l-3-3m-3.5 3.5L19 4" />
                </svg>
                <span>配置生图 API</span>
              </button>
            </div>

            <!-- Aspect Ratio Segmented Control -->
            <div class="inline-flex items-center rounded-full border border-neutral-200 p-0.5 text-xs dark:border-neutral-700">
              <button
                v-for="opt in ratioOptions"
                :key="opt.value"
                type="button"
                :class="[
                  'rounded-full px-2.5 py-1 transition-colors',
                  aspectRatio === opt.value
                    ? 'bg-neutral-900 font-medium text-white dark:bg-white dark:text-neutral-900'
                    : 'text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white',
                ]"
                @click="aspectRatio = opt.value"
              >
                {{ opt.label }}
              </button>
            </div>
          </div>

          <button
            type="button"
            :disabled="!imagePluginEnabled || !promptText.trim() || generating || models.length === 0"
            class="inline-flex items-center gap-1.5 rounded-full bg-neutral-900 px-4 py-1.5 text-xs font-medium text-white transition-opacity hover:opacity-90 disabled:cursor-not-allowed disabled:opacity-40 dark:bg-white dark:text-neutral-900"
            @click="handleGenerate"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 3l1.8 5.4L19 10l-5.2 1.6L12 17l-1.8-5.4L5 10l5.2-1.6L12 3z" />
            </svg>
            <span>{{ generating ? '正在绘制中...' : '生成图片' }}</span>
          </button>
        </div>
      </section>

      <p
        v-if="errorText"
        class="mt-3 rounded-2xl border border-red-200 bg-red-50 px-3.5 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
      >
        {{ errorText }}
      </p>

      <!-- Gallery Header -->
      <div class="mt-6 flex items-center justify-between">
        <div class="flex items-center gap-2">
          <h3 class="text-sm font-medium text-neutral-900 dark:text-neutral-100">
            历史画廊
          </h3>
          <span class="text-xs text-neutral-400">
            {{ images.length }} 张（含对话内生成）
          </span>
        </div>

        <button
          type="button"
          class="text-xs text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white"
          @click="loadStudioData"
        >
          刷新
        </button>
      </div>

      <!-- Gallery Grid -->
      <div class="mt-3 flex-1 pb-10">
        <div
          v-if="loadingGallery && images.length === 0 && !generating"
          class="py-16 text-center text-xs text-neutral-400"
        >
          正在加载历史画廊...
        </div>

        <div
          v-else-if="images.length === 0 && !generating"
          class="rounded-3xl border border-dashed border-neutral-200 py-16 text-center text-xs text-neutral-400 dark:border-neutral-800"
        >
          暂无生成的图片，在上方输入画面描述即可开始创作。
        </div>

        <div v-else class="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
          <!-- Generating Skeleton Card -->
          <div
            v-if="generating"
            class="overflow-hidden rounded-2xl border border-neutral-200 bg-surface-subtle/60 dark:border-neutral-800 dark:bg-surface-elevatedDark/40"
          >
            <div :class="['flex w-full animate-pulse flex-col items-center justify-center bg-neutral-100 dark:bg-neutral-800/80', aspectClass(aspectRatio)]">
              <span class="h-2.5 w-2.5 animate-ping rounded-full bg-neutral-400" />
              <span class="mt-3 text-xs text-neutral-500 dark:text-neutral-400">
                正在绘制（{{ selectedModelOption?.id || '生图模型' }} · {{ aspectRatio }}）...
              </span>
            </div>
            <div class="p-3">
              <p class="line-clamp-2 text-xs text-neutral-500 dark:text-neutral-400">
                {{ promptText }}
              </p>
            </div>
          </div>

          <!-- Persisted Generated Images -->
          <article
            v-for="img in images"
            :key="img.id"
            class="group overflow-hidden rounded-2xl border border-neutral-200/90 bg-white transition-colors hover:border-neutral-400 dark:border-neutral-800 dark:bg-surface-elevatedDark/40 dark:hover:border-neutral-600"
          >
            <div class="relative cursor-zoom-in overflow-hidden bg-neutral-100 dark:bg-neutral-900" @click="lightboxImage = img">
              <img
                :src="img.url"
                :alt="img.prompt"
                loading="lazy"
                :class="['w-full object-cover transition-transform duration-300 group-hover:scale-[1.02]', aspectClass(img.aspectRatio)]"
              />
              <span
                v-if="img.sessionId"
                class="absolute left-2.5 top-2.5 rounded-full bg-black/65 px-2 py-0.5 text-[10px] text-white backdrop-blur-sm"
              >
                来自对话
              </span>
            </div>

            <div class="p-3">
              <p
                class="line-clamp-2 text-xs leading-relaxed text-neutral-700 dark:text-neutral-200"
                :title="img.prompt"
              >
                {{ img.prompt }}
              </p>

              <div class="mt-2.5 flex items-center justify-between gap-2 text-[11px] text-neutral-400">
                <span class="truncate font-mono text-[10px]">
                  {{ img.modelId }} · {{ img.aspectRatio }}
                </span>

                <div class="flex shrink-0 items-center gap-1.5">
                  <a
                    :href="img.url"
                    :download="`yuuev_${img.id}.png`"
                    class="rounded-md px-1.5 py-0.5 text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
                    title="下载原图"
                  >
                    下载
                  </a>
                  <button
                    type="button"
                    :disabled="deletingId === img.id"
                    class="rounded-md px-1.5 py-0.5 text-neutral-400 hover:bg-red-50 hover:text-red-600 disabled:opacity-40 dark:hover:bg-red-950/40 dark:hover:text-red-400"
                    title="删除图片"
                    @click="handleDelete(img)"
                  >
                    删除
                  </button>
                </div>
              </div>
            </div>
          </article>
        </div>
      </div>
    </template>

    <!-- Fullscreen Lightbox -->
    <Teleport to="body">
      <div
        v-if="lightboxImage"
        class="fixed inset-0 z-50 flex flex-col items-center justify-center bg-black/85 p-6 backdrop-blur-sm"
        @click.self="lightboxImage = null"
      >
        <button
          type="button"
          class="fixed right-5 top-5 inline-flex h-9 w-9 items-center justify-center rounded-full bg-white/15 text-white hover:bg-white/25"
          title="关闭预览 (Esc)"
          @click="lightboxImage = null"
        >
          <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <line x1="18" y1="6" x2="6" y2="18" />
            <line x1="6" y1="6" x2="18" y2="18" />
          </svg>
        </button>

        <img
          :src="lightboxImage.url"
          :alt="lightboxImage.prompt"
          class="max-h-[78vh] max-w-[90vw] rounded-2xl object-contain shadow-2xl"
        />

        <div class="mt-4 flex max-w-2xl flex-col items-center gap-2 text-center">
          <p class="text-xs leading-relaxed text-white/85">
            {{ lightboxImage.prompt }}
          </p>
          <div class="flex items-center gap-2 text-[11px]">
            <span class="rounded-full bg-white/15 px-2.5 py-0.5 font-mono text-white/80">
              {{ lightboxImage.modelId }} · {{ lightboxImage.aspectRatio }}
            </span>
            <button
              type="button"
              class="rounded-full bg-white/15 px-3 py-0.5 text-white hover:bg-white/25"
              @click="copyPrompt(lightboxImage)"
            >
              {{ copiedPromptId === lightboxImage.id ? '已复制提示词' : '复制提示词' }}
            </button>
            <a
              :href="lightboxImage.url"
              :download="`yuuev_${lightboxImage.id}.png`"
              class="rounded-full bg-white px-3 py-0.5 font-medium text-neutral-900 hover:opacity-90"
            >
              下载原图
            </a>
          </div>
        </div>
      </div>
    </Teleport>
  </div>
</template>
