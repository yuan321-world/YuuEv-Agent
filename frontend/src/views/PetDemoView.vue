<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import YuuCompanionPet from '@/components/pet/YuuCompanionPet.vue'
import { usePetStore } from '@/stores/pet'
import {
  getOutfitById,
  isOutfitPoseAvailable,
  resolvePoseUrl,
  YUU_ACTION_ORDER,
  YUU_POSES,
  YUU_TRANSITION_ORDER,
  type YuuAiState,
  type YuuBubbleMode,
  type YuuSpriteKey,
} from '@/utils/yuuPetCatalog'

const router = useRouter()
const petStore = usePetStore()
const activeOutfit = computed(() => getOutfitById(petStore.outfitId))

const petRef = ref<InstanceType<typeof YuuCompanionPet> | null>(null)
const simulatedState = ref<YuuAiState>('idle')
const activePose = ref<YuuSpriteKey>('idle')
const bubbleMode = ref<YuuBubbleMode>('card')
const lastLog = ref('右下角「Yuu 酱」已升级多段拟人过渡编排：试试点击下方连招、摸鱼趴睡再点醒她，或按住快甩扔出去！')

const aiStates: Array<{ value: YuuAiState; label: string }> = [
  { value: 'idle', label: '待机' },
  { value: 'thinking', label: '深度思考' },
  { value: 'searching', label: '联网搜索' },
  { value: 'streaming', label: '流式回复' },
  { value: 'error', label: '请求报错' },
]

const handleTriggerPose = (pose: YuuSpriteKey): void => {
  activePose.value = pose
  petRef.value?.triggerAction(pose, { sticky: pose === 'sleep' || pose === 'idle' })
}

const handleBubbleMode = (mode: YuuBubbleMode): void => {
  bubbleMode.value = mode
  petRef.value?.setBubbleMode(mode)
}

const handleActionTriggered = (pose: YuuSpriteKey, label: string): void => {
  activePose.value = pose
  lastLog.value = `已触发编排：${label}（${YUU_POSES[pose].cardTag}）`
}
</script>

<template>
  <div class="mx-auto flex h-full w-full max-w-4xl flex-col overflow-y-auto px-4 py-6 pb-20 sm:px-8">
    <!-- Header -->
    <div class="flex flex-wrap items-start justify-between gap-3">
      <div>
        <div class="flex items-center gap-2">
          <h1 class="text-lg font-medium text-neutral-900 dark:text-neutral-100">
            YuuEv 原创女仆宠「Yuu 酱」· 完整编排预览
          </h1>
          <span class="rounded-full border border-neutral-200 px-2 py-0.5 text-[10px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400">
            12 姿态 · 已接入全局 · 独立调试台
          </span>
        </div>
        <p class="mt-1 text-xs leading-relaxed text-neutral-500 dark:text-neutral-400">
          原创银白星夜女仆（自然眨眼 + 呆毛/长发/裙摆微风飘动 + <strong>入睡前揉眼打哈欠 / 起床伸大懒腰 / 灵光一闪 / 提裙行礼</strong> 多段连贯动作 + 按住快甩满屏撞墙物理）。
        </p>
      </div>

      <button
        type="button"
        class="rounded-full border border-neutral-200 px-3.5 py-1.5 text-xs text-neutral-700 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-200 dark:hover:bg-neutral-800"
        @click="router.push('/chat')"
      >
        返回对话
      </button>
    </div>

    <!-- Live Status & Quick Controls -->
    <div class="mt-4 flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-neutral-200/80 bg-surface-subtle/60 px-4 py-2.5 text-xs text-neutral-600 dark:border-neutral-800 dark:bg-surface-elevatedDark/50 dark:text-neutral-300">
      <span>{{ lastLog }}</span>
      <div class="flex flex-wrap items-center gap-1.5">
        <button
          v-for="m in ([
            { k: 'card', l: '图文卡片气泡' },
            { k: 'text', l: '精简文字气泡' },
            { k: 'off', l: '关气泡' },
          ] as const)"
          :key="m.k"
          type="button"
          :class="[
            'rounded-full px-2.5 py-0.5 text-[11px] transition-colors',
            bubbleMode === m.k
              ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
              : 'border border-neutral-200 hover:bg-neutral-100 dark:border-neutral-700 dark:hover:bg-neutral-800',
          ]"
          @click="handleBubbleMode(m.k)"
        >
          {{ m.l }}
        </button>
        <button
          type="button"
          class="rounded-full bg-neutral-900 px-2.5 py-0.5 text-[11px] font-medium text-white hover:opacity-90 dark:bg-white dark:text-neutral-900"
          @click="petRef?.openPetChat()"
        >
          和 Yuu 酱聊天 (T)
        </button>
        <button
          type="button"
          class="rounded-full border border-neutral-300 px-2.5 py-0.5 text-[11px] font-medium hover:bg-neutral-100 dark:border-neutral-600 dark:hover:bg-neutral-800"
          @click="petRef?.openWardrobe()"
        >
          换装衣橱 (W)
        </button>
        <button
          type="button"
          class="rounded-full border border-neutral-200 px-2.5 py-0.5 text-[11px] hover:bg-neutral-100 dark:border-neutral-700 dark:hover:bg-neutral-800"
          @click="petRef?.launchRandomFling()"
        >
          弹射扔出去
        </button>
        <button
          type="button"
          class="rounded-full border border-neutral-200 px-2.5 py-0.5 text-[11px] hover:bg-neutral-100 dark:border-neutral-700 dark:hover:bg-neutral-800"
          @click="petRef?.triggerTimeGreeting()"
        >
          时段问候
        </button>
        <button
          type="button"
          class="rounded-full border border-neutral-200 px-2.5 py-0.5 text-[11px] hover:bg-neutral-100 dark:border-neutral-700 dark:hover:bg-neutral-800"
          @click="petRef?.resetToBottomRight()"
        >
          复位右下角
        </button>
      </div>
    </div>

    <!-- One-Click Multi-Stage Choreography Combos -->
    <section class="mt-5">
      <h2 class="text-xs font-medium text-neutral-600 dark:text-neutral-300">
        1. 一键观赏拟人长连招（完整前摇 → 过渡 → 主动作 → 收尾）
      </h2>
      <div class="mt-2.5 flex flex-wrap gap-2">
        <button
          type="button"
          class="rounded-full border border-neutral-300 bg-white px-3.5 py-1.5 text-xs font-medium text-neutral-800 transition-colors hover:border-neutral-900 hover:bg-neutral-900 hover:text-white dark:border-neutral-700 dark:bg-surface-elevatedDark/70 dark:text-neutral-100 dark:hover:border-white dark:hover:bg-white dark:hover:text-neutral-900"
          @click="petRef?.playComboRoutine('bedtime')"
        >
          入睡全套：揉眼打哈欠 → 慢慢趴睡
        </button>
        <button
          type="button"
          class="rounded-full border border-neutral-300 bg-white px-3.5 py-1.5 text-xs font-medium text-neutral-800 transition-colors hover:border-neutral-900 hover:bg-neutral-900 hover:text-white dark:border-neutral-700 dark:bg-surface-elevatedDark/70 dark:text-neutral-100 dark:hover:border-white dark:hover:bg-white dark:hover:text-neutral-900"
          @click="petRef?.playComboRoutine('wakeup')"
        >
          起床全套：揉眼醒来 → 伸大懒腰 → 提裙行礼 → 待机
        </button>
        <button
          type="button"
          class="rounded-full border border-neutral-300 bg-white px-3.5 py-1.5 text-xs font-medium text-neutral-800 transition-colors hover:border-neutral-900 hover:bg-neutral-900 hover:text-white dark:border-neutral-700 dark:bg-surface-elevatedDark/70 dark:text-neutral-100 dark:hover:border-white dark:hover:bg-white dark:hover:text-neutral-900"
          @click="petRef?.playComboRoutine('brainstorm')"
        >
          工作流全套：思考 → 灵光一闪 → 敲键盘 → 欢呼 → 行礼
        </button>
      </div>
    </section>

    <!-- Simulated AI State Linkage -->
    <section class="mt-5">
      <h2 class="text-xs font-medium text-neutral-600 dark:text-neutral-300">
        2. 模拟 YuuEv 对话状态自动联动（自动插入对应过渡帧）
      </h2>
      <div class="mt-2.5 flex flex-wrap gap-2">
        <button
          v-for="st in aiStates"
          :key="st.value"
          type="button"
          :class="[
            'rounded-full border px-3.5 py-1.5 text-xs transition-colors',
            simulatedState === st.value
              ? 'border-neutral-900 bg-neutral-900 font-medium text-white dark:border-white dark:bg-white dark:text-neutral-900'
              : 'border-neutral-200 text-neutral-600 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800',
          ]"
          @click="simulatedState = st.value"
        >
          {{ st.label }}
        </button>
      </div>
    </section>

    <!-- 4 New Transition Choreography Frames -->
    <section class="mt-5">
      <div class="flex items-center justify-between">
        <h2 class="text-xs font-medium text-neutral-600 dark:text-neutral-300">
          3. 新增 4 组拟人过渡动作原画（揉眼打哈欠 / 伸大懒腰 / 灵光一闪 / 提裙行礼）
        </h2>
        <span class="text-[11px] text-neutral-400">自动穿插在各主姿态切换之间</span>
      </div>

      <div class="mt-2.5 grid grid-cols-2 gap-3 sm:grid-cols-4">
        <button
          v-for="tKey in YUU_TRANSITION_ORDER"
          :key="tKey"
          type="button"
          :class="[
            'group flex flex-col items-center rounded-2xl border p-3 text-center transition-all',
            activePose === tKey
              ? 'border-neutral-900 bg-neutral-900/5 ring-1 ring-neutral-900/15 dark:border-white dark:bg-white/10 dark:ring-white/20'
              : 'border-neutral-200/80 bg-white hover:border-neutral-400 dark:border-neutral-800 dark:bg-surface-elevatedDark/40 dark:hover:border-neutral-600',
          ]"
          @click="handleTriggerPose(tKey)"
        >
          <img
            :src="resolvePoseUrl(tKey, activeOutfit)"
            :alt="YUU_POSES[tKey].label"
            class="h-24 w-24 object-contain transition-transform duration-200 group-hover:scale-105"
          />
          <span class="mt-2 text-xs font-medium text-neutral-900 dark:text-neutral-100">
            {{ YUU_POSES[tKey].label }}
          </span>
          <span class="mt-0.5 font-mono text-[10px] text-neutral-400 dark:text-neutral-500">
            {{ YUU_POSES[tKey].cardTag }}
          </span>
        </button>
      </div>
    </section>

    <!-- All 8 Primary Poses Gallery -->
    <section class="mt-5">
      <div class="flex items-center justify-between">
        <h2 class="text-xs font-medium text-neutral-600 dark:text-neutral-300">
          4. 全套 8 组主动作图集（点击任意卡片或右键右下角 Yuu 酱释放）
        </h2>
        <span class="text-[11px] text-neutral-400">当前着装：{{ activeOutfit.name }}</span>
      </div>

      <div class="mt-2.5 grid grid-cols-2 gap-3 sm:grid-cols-4">
        <button
          v-for="poseKey in YUU_ACTION_ORDER"
          :key="poseKey"
          type="button"
          :class="[
            'group flex flex-col items-center rounded-2xl border p-3 text-center transition-all',
            activePose === poseKey
              ? 'border-neutral-900 bg-neutral-900/5 ring-1 ring-neutral-900/15 dark:border-white dark:bg-white/10 dark:ring-white/20'
              : 'border-neutral-200/80 bg-white hover:border-neutral-400 dark:border-neutral-800 dark:bg-surface-elevatedDark/40 dark:hover:border-neutral-600',
          ]"
          @click="handleTriggerPose(poseKey)"
        >
          <img
            :src="resolvePoseUrl(poseKey, activeOutfit)"
            :alt="YUU_POSES[poseKey].label"
            class="h-24 w-24 object-contain transition-transform duration-200 group-hover:scale-105"
          />
          <span class="mt-2 text-xs font-medium text-neutral-900 dark:text-neutral-100">
            {{ YUU_POSES[poseKey].label }}
          </span>
          <span class="mt-0.5 font-mono text-[10px] text-neutral-400 dark:text-neutral-500">
            {{ isOutfitPoseAvailable(poseKey, activeOutfit) ? YUU_POSES[poseKey].cardTag : '待补绘' }}
          </span>
        </button>
      </div>
    </section>

    <!-- Floating Yuu-chan Preview Instance (Scoped to /pet-demo Only!) -->
    <YuuCompanionPet
      ref="petRef"
      :ai-state="simulatedState"
      @action-triggered="handleActionTriggered"
    />
  </div>
</template>
