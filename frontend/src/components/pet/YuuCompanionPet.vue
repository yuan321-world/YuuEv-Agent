<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch, type CSSProperties } from 'vue'
import { sendPetChat, type PetChatMessage, type PetPersona } from '@/api/pet'
import YuuSparklence from '@/components/pet/YuuSparklence.vue'
import { usePetStore } from '@/stores/pet'
import { useSnowStore } from '@/stores/snow'
import { drawHeadwearBack, drawHeadwearFront } from '@/utils/yuuHeadwearRenderer'
import {
  buildChoreography,
  getOutfitById,
  getPersonaById,
  getTimeGreeting,
  isOutfitPoseAvailable,
  pickPoseQuote,
  pickRandomFrom,
  resolveEffectiveSprite,
  resolveIdleBlinkUrl,
  resolveOutfitPreloadSprites,
  resolvePoseUrl,
  YUU_ACTION_ORDER,
  YUU_HEADWEARS,
  YUU_OUTFITS,
  YUU_PERSONA_LIST,
  YUU_POSES,
  YUU_TRANSITION_ORDER,
  type YuuAiState,
  type YuuBubbleMode,
  type YuuChoreoBeat,
  type YuuHeadwearId,
  type YuuOutfitId,
  type YuuOutfitPreset,
  type YuuPoseKey,
  type YuuSpriteKey,
} from '@/utils/yuuPetCatalog'

const props = withDefaults(
  defineProps<{
    aiState?: YuuAiState
    initialSizePx?: number
    initialBubbleMode?: YuuBubbleMode
    allowHide?: boolean
  }>(),
  {
    aiState: 'idle',
    initialSizePx: 168,
    initialBubbleMode: 'card',
    allowHide: false,
  }
)

const emit = defineEmits<{
  (e: 'actionTriggered', pose: YuuSpriteKey, label: string): void
  (e: 'hide'): void
}>()

const STORAGE_KEY = 'yuuev-yuu-pet-layout-v1'
const PET_CHAT_STORAGE_KEY = 'yuuev-yuu-pet-chat-v1'
const MAX_CHAT_HISTORY = 20
const MIN_SIZE = 124
const MAX_SIZE = 270
const CANVAS_SLICE_COUNT = 68

// Current rendered sprite + rAF-driven 3-phase kinetic morph
const currentPose = ref<YuuSpriteKey>('idle')
const outgoingPose = ref<YuuSpriteKey | null>(null)
const motionBlurPx = ref(0)

type TransitionStage = 'none' | 'anticipate' | 'morph'
interface TransitionProfile {
  anticipateSec: number
  morphSec: number
  preSquash: number
  preJump: number
  preTilt: number
  preRotY: number
  peakJumpVel: number
  peakSquashVel: number
  peakTiltVel: number
}

const TRANSITION_PROFILES: Record<YuuSpriteKey, TransitionProfile> = {
  idle: {
    anticipateSec: 0.16,
    morphSec: 0.30,
    preSquash: 0.94,
    preJump: 2,
    preTilt: 0,
    preRotY: 0,
    peakJumpVel: -46,
    peakSquashVel: 1.7,
    peakTiltVel: 0,
  },
  sleep: {
    anticipateSec: 0.28,
    morphSec: 0.46,
    preSquash: 0.87,
    preJump: 10,
    preTilt: -6,
    preRotY: -6,
    peakJumpVel: 38,
    peakSquashVel: -1.9,
    peakTiltVel: -10,
  },
  thinking: {
    anticipateSec: 0.19,
    morphSec: 0.33,
    preSquash: 0.94,
    preJump: 2,
    preTilt: 6.5,
    preRotY: 8,
    peakJumpVel: -24,
    peakSquashVel: 1.5,
    peakTiltVel: 12,
  },
  searching: {
    anticipateSec: 0.18,
    morphSec: 0.31,
    preSquash: 0.92,
    preJump: 3,
    preTilt: -4.5,
    preRotY: -11,
    peakJumpVel: -58,
    peakSquashVel: 2.1,
    peakTiltVel: 15,
  },
  working: {
    anticipateSec: 0.20,
    morphSec: 0.34,
    preSquash: 0.88,
    preJump: 7,
    preTilt: -4,
    preRotY: 7,
    peakJumpVel: 25,
    peakSquashVel: -2.0,
    peakTiltVel: 10,
  },
  happy: {
    anticipateSec: 0.16,
    morphSec: 0.28,
    preSquash: 0.86,
    preJump: 5,
    preTilt: -3,
    preRotY: 0,
    peakJumpVel: -185,
    peakSquashVel: 3.6,
    peakTiltVel: 18,
  },
  shy: {
    anticipateSec: 0.18,
    morphSec: 0.30,
    preSquash: 0.90,
    preJump: 3,
    preTilt: 5.5,
    preRotY: 9,
    peakJumpVel: -30,
    peakSquashVel: 1.6,
    peakTiltVel: -32,
  },
  error: {
    anticipateSec: 0.20,
    morphSec: 0.34,
    preSquash: 0.89,
    preJump: 5,
    preTilt: -5.5,
    preRotY: -5,
    peakJumpVel: 15,
    peakSquashVel: -1.8,
    peakTiltVel: 22,
  },
  yawn: {
    anticipateSec: 0.22,
    morphSec: 0.38,
    preSquash: 0.92,
    preJump: 4,
    preTilt: -5,
    preRotY: -4,
    peakJumpVel: -18,
    peakSquashVel: -1.2,
    peakTiltVel: -8,
  },
  stretch: {
    anticipateSec: 0.18,
    morphSec: 0.34,
    preSquash: 0.88,
    preJump: 6,
    preTilt: 2,
    preRotY: 0,
    peakJumpVel: -92,
    peakSquashVel: 3.4,
    peakTiltVel: 6,
  },
  eureka: {
    anticipateSec: 0.14,
    morphSec: 0.27,
    preSquash: 0.89,
    preJump: 4,
    preTilt: -4,
    preRotY: -6,
    peakJumpVel: -120,
    peakSquashVel: 2.8,
    peakTiltVel: 14,
  },
  curtsy: {
    anticipateSec: 0.16,
    morphSec: 0.31,
    preSquash: 0.91,
    preJump: 5,
    preTilt: 3.5,
    preRotY: 5,
    peakJumpVel: 16,
    peakSquashVel: -1.5,
    peakTiltVel: 6,
  },
}

const petStore = usePetStore()
const snowStore = useSnowStore()

const activeOutfit = computed<YuuOutfitPreset>(() => getOutfitById(petStore.outfitId))
const activeHeadwear = computed<YuuHeadwearId>(() => petStore.headwearId)
const activePersona = computed(() => getPersonaById(petStore.personaId))

const PERSONA_QUICK_PROMPTS: Record<PetPersona, string[]> = {
  maid: ['夸夸我今天好努力', '给我讲个轻松冷笑话'],
  tsundere: ['快夸我两句嘛', '督促我赶紧把任务收尾'],
  cute: ['给我充一口元气电', '讲个软乎乎的小故事'],
  roast: ['吐槽一下我今天的状态', '给我来一剂清醒毒鸡汤'],
}
const petQuickPrompts = computed(() => PERSONA_QUICK_PROMPTS[petStore.personaId] ?? PERSONA_QUICK_PROMPTS.maid)

// Wardrobe popover state
type WardrobeTab = 'outfit' | 'headwear' | 'persona'
const wardrobeOpen = ref(false)
const wardrobeTab = ref<WardrobeTab>('outfit')
const wardrobeReaction = ref('')

// Speech bubble / reaction card state
const bubbleMode = ref<YuuBubbleMode>(props.initialBubbleMode)
const bubbleQuote = ref('')
const bubbleTag = ref('yuuev')
const bubblePose = ref<YuuSpriteKey>('idle')
const bubbleVisible = ref(false)
let bubbleTimer: number | null = null

// Floating position, zoom & interaction flags
const WAND_W = 84
const WAND_H = 112
const sizePx = ref(props.initialSizePx)
const posX = ref(0)
const posY = ref(0)
const sparkX = ref(0)
const sparkY = ref(0)
const viewportW = ref(typeof window !== 'undefined' ? window.innerWidth : 1280)
const viewportH = ref(typeof window !== 'undefined' ? window.innerHeight : 720)
const isDragging = ref(false)
const isFlying = ref(false)
const hovered = ref(false)
const minimized = ref(false)
const sparklencePhase = ref<'closed' | 'summoning' | 'sealing'>('closed')
const petSealingOut = ref(false)
const petEmergeHalo = ref(false)
let transformTimerA: number | null = null
let transformTimerB: number | null = null

// Collapsed dsh-pet-style right-click menu & flyout submenu
const contextMenu = ref<{ x: number; y: number } | null>(null)
const activeSubmenu = ref<'actions' | 'settings' | null>(null)

// Direct overhead pet chat state (persisted in localStorage, never pollutes MySQL)
function loadPetChatMessages(): PetChatMessage[] {
  try {
    const raw = localStorage.getItem(PET_CHAT_STORAGE_KEY)
    if (!raw) return []
    const parsed = JSON.parse(raw)
    if (!Array.isArray(parsed)) return []
    return parsed
      .filter(
        (m): m is PetChatMessage =>
          m &&
          typeof m.id === 'string' &&
          (m.role === 'user' || m.role === 'assistant') &&
          typeof m.content === 'string' &&
          m.content.trim().length > 0
      )
      .slice(-MAX_CHAT_HISTORY)
  } catch {
    return []
  }
}

const petChatOpen = ref(false)
const petChatMessages = ref<PetChatMessage[]>(loadPetChatMessages())
const petChatDraft = ref('')
const petChatSending = ref(false)
const petChatError = ref<string | null>(null)
const petChatScrollRef = ref<HTMLDivElement | null>(null)
const petChatInputRef = ref<HTMLInputElement | null>(null)

// Canvas reference & multi-outfit preloaded image registry (`${outfitId}:${spriteKey}`)
const canvasRef = ref<HTMLCanvasElement | null>(null)
const imageCache = new Map<string, HTMLImageElement>()

const preloadOutfitSprites = (outfit: YuuOutfitPreset): void => {
  for (const key of resolveOutfitPreloadSprites(outfit)) {
    const cacheKey = `${outfit.id}:${key}`
    if (!imageCache.has(cacheKey)) {
      const img = new Image()
      img.src = resolvePoseUrl(key, outfit)
      imageCache.set(cacheKey, img)
    }
  }
  if (outfit.hasBlinkSprite) {
    const blinkCacheKey = `${outfit.id}:idle-blink`
    if (!imageCache.has(blinkCacheKey)) {
      const blinkImg = new Image()
      blinkImg.src = resolveIdleBlinkUrl(outfit)
      imageCache.set(blinkCacheKey, blinkImg)
    }
  }
}

const getOutfitSpriteImage = (pose: YuuSpriteKey, outfit: YuuOutfitPreset): HTMLImageElement | null => {
  const effective = resolveEffectiveSprite(pose, outfit)
  return (
    imageCache.get(`${outfit.id}:${effective}`) ??
    imageCache.get(`${outfit.id}:idle`) ??
    null
  )
}

// Sparkle / wall-impact burst particles
interface MiniSpark {
  id: number
  x: number
  y: number
  dx: number
  dy: number
  kind: 'star' | 'heart' | 'impact'
}
const sparks = ref<MiniSpark[]>([])
let sparkSeq = 1

// 60fps spring physics & ballistic throw state
const motionTransform = ref('')

interface SpringState {
  v: number
  vel: number
}

const tiltZ: SpringState = { v: 0, vel: 0 }
const squashY: SpringState = { v: 1, vel: 0 }
const jumpY: SpringState = { v: 0, vel: 0 }
const rotX: SpringState = { v: 0, vel: 0 }
const rotY: SpringState = { v: 0, vel: 0 }

// Ballistic fling / 4-wall bounce variables
let flyVx = 0
let flyVy = 0
let flyAngularVel = 0
let bounceCount = 0
let windEnergy = 0

interface VelocitySample {
  x: number
  y: number
  t: number
}
const dragSamples: VelocitySample[] = []

// Transition & multi-beat human choreography sequencer variables
let transitionStage: TransitionStage = 'none'
let transitionElapsed = 0
let pendingPose: YuuSpriteKey | null = null
let pendingBubbleData: { pose: YuuSpriteKey; quote: string; durationMs: number } | null = null
let pendingSpark: 'star' | 'heart' | 'none' = 'none'
let activeProfile: TransitionProfile = TRANSITION_PROFILES.idle
let outgoingAlpha = 0
let incomingAlpha = 1
let outgoingScaleVal = 1
let incomingScaleVal = 1

let choreoQueue: YuuChoreoBeat[] = []
let choreoHoldRemaining = 0
let choreoFinalDurationMs = 6000
let choreoOnComplete: (() => void) | null = null
let choreoSkipBubbles = false

// Natural eyelid blink cycle (for idle)
let blinkCountdown = 2.6
let blinkTimer = 0
let blinkDoubleQueued = false
let blinkAlpha = 0

// Spontaneous gentle breeze gusts in idle
let breezeCountdown = 4.2
let breezePhase = 0

let rafId: number | null = null
let lastTs = 0
let simTime = 0
let reducedMotion = false
let pointerClientX = 0
let pointerClientY = 0
let pointerTracked = false

let dragStartClientX = 0
let dragStartClientY = 0
let dragStartPosX = 0
let dragStartPosY = 0
let lastDragClientX = 0
let dragMoved = false
let poseReturnTimer: number | null = null

const currentMeta = computed(() => YUU_POSES[currentPose.value])
const bubbleCardImageUrl = computed(() => resolvePoseUrl(bubblePose.value, activeOutfit.value))

const clamp = (v: number, lo: number, hi: number): number => Math.min(hi, Math.max(lo, v))

const submenuOpensLeft = computed(() => {
  if (!contextMenu.value) return false
  return contextMenu.value.x + 190 + 226 > viewportW.value - 12
})

const submenuAlignBottom = computed(() => {
  if (!contextMenu.value) return false
  return contextMenu.value.y > viewportH.value * 0.54
})

const petChatStyle = computed<CSSProperties>(() => {
  const cardW = 304
  const left = clamp(posX.value + sizePx.value * 0.5 - cardW * 0.5, 12, Math.max(12, viewportW.value - cardW - 12))
  if (posY.value >= 336) {
    const bottom = clamp(viewportH.value - posY.value + 10, 16, viewportH.value - 220)
    return {
      left: `${Math.round(left)}px`,
      bottom: `${Math.round(bottom)}px`,
      width: `${cardW}px`,
    }
  }
  const top = clamp(posY.value + sizePx.value + 10, 12, Math.max(12, viewportH.value - 336))
  return {
    left: `${Math.round(left)}px`,
    top: `${Math.round(top)}px`,
    width: `${cardW}px`,
  }
})

const stepSpring = (s: SpringState, target: number, stiffness: number, damping: number, dt: number): void => {
  const force = (target - s.v) * stiffness
  s.vel += force * dt
  s.vel *= Math.exp(-damping * dt)
  s.v += s.vel * dt
}

const normalizeAngleDeg = (deg: number): number => {
  let a = deg % 360
  if (a > 180) a -= 360
  if (a < -180) a += 360
  return a
}

const clampViewportPos = (x: number, y: number, sz = sizePx.value): { x: number; y: number } => {
  const maxX = Math.max(8, window.innerWidth - sz - 8)
  const maxY = Math.max(8, window.innerHeight - sz - 8)
  return {
    x: clamp(x, 8, maxX),
    y: clamp(y, 8, maxY),
  }
}

const clampSparkPos = (x: number, y: number): { x: number; y: number } => {
  const maxX = Math.max(8, window.innerWidth - WAND_W - 8)
  const maxY = Math.max(8, window.innerHeight - WAND_H - 8)
  return {
    x: clamp(x, 8, maxX),
    y: clamp(y, 8, maxY),
  }
}

const syncSparkFromPet = (): void => {
  const clamped = clampSparkPos(
    posX.value + (sizePx.value - WAND_W) * 0.5,
    posY.value + sizePx.value - WAND_H
  )
  sparkX.value = clamped.x
  sparkY.value = clamped.y
}

const handleSparklenceMove = (nextX: number, nextY: number): void => {
  const clampedSpark = clampSparkPos(nextX, nextY)
  sparkX.value = clampedSpark.x
  sparkY.value = clampedSpark.y
  const syncedPet = clampViewportPos(
    clampedSpark.x + (WAND_W - sizePx.value) * 0.5,
    clampedSpark.y + WAND_H - sizePx.value
  )
  posX.value = syncedPet.x
  posY.value = syncedPet.y
}

const syncCanvasResolution = (): void => {
  const canvas = canvasRef.value
  if (!canvas) return
  const dpr = Math.min(window.devicePixelRatio || 1, 2.5)
  const target = Math.round(sizePx.value * dpr)
  if (canvas.width !== target || canvas.height !== target) {
    canvas.width = target
    canvas.height = target
  }
}

const saveLayout = (): void => {
  try {
    localStorage.setItem(
      STORAGE_KEY,
      JSON.stringify({
        x: Math.round(posX.value),
        y: Math.round(posY.value),
        sparkX: Math.round(sparkX.value),
        sparkY: Math.round(sparkY.value),
        sizePx: Math.round(sizePx.value),
        bubbleMode: bubbleMode.value,
        minimized: minimized.value,
      })
    )
  } catch {
    // Ignore storage quota errors
  }
}

const savePetChatMessages = (): void => {
  try {
    localStorage.setItem(
      PET_CHAT_STORAGE_KEY,
      JSON.stringify(petChatMessages.value.slice(-MAX_CHAT_HISTORY))
    )
  } catch {
    // Ignore storage quota errors
  }
}

const scrollPetChatToBottom = (): void => {
  void nextTick(() => {
    const el = petChatScrollRef.value
    if (el) {
      el.scrollTop = el.scrollHeight
    }
  })
}

const closeContextMenu = (): void => {
  contextMenu.value = null
  activeSubmenu.value = null
}

const cancelChoreography = (): void => {
  choreoQueue = []
  choreoHoldRemaining = 0
  choreoOnComplete = null
  choreoSkipBubbles = false
  if (poseReturnTimer !== null) {
    window.clearTimeout(poseReturnTimer)
    poseReturnTimer = null
  }
}

const resetToBottomRight = (): void => {
  cancelChoreography()
  isFlying.value = false
  flyVx = 0
  flyVy = 0
  flyAngularVel = 0
  tiltZ.v = normalizeAngleDeg(tiltZ.v)
  const sz = sizePx.value
  const clamped = clampViewportPos(window.innerWidth - sz - 28, window.innerHeight - sz - 24, sz)
  posX.value = clamped.x
  posY.value = clamped.y
  syncSparkFromPet()
  saveLayout()
}

const spawnSparks = (
  kind: 'star' | 'heart' | 'impact',
  count = 5,
  originXPercent = 50,
  originYPercent = 28
): void => {
  const created: MiniSpark[] = []
  for (let i = 0; i < count; i++) {
    const angle =
      kind === 'impact'
        ? Math.random() * Math.PI * 2
        : -Math.PI / 2 + (Math.random() - 0.5) * 1.6
    const dist = kind === 'impact' ? 24 + Math.random() * 34 : 30 + Math.random() * 28
    created.push({
      id: sparkSeq++,
      x: originXPercent + (Math.random() - 0.5) * (kind === 'impact' ? 14 : 34),
      y: originYPercent + (Math.random() - 0.5) * (kind === 'impact' ? 14 : 16),
      dx: Math.cos(angle) * dist,
      dy: Math.sin(angle) * dist - (kind === 'impact' ? 0 : 14),
      kind,
    })
  }
  sparks.value = [...sparks.value, ...created]
  window.setTimeout(() => {
    const ids = new Set(created.map((c) => c.id))
    sparks.value = sparks.value.filter((s) => !ids.has(s.id))
  }, 820)
}

const showSpeech = (pose: YuuSpriteKey, quote: string, durationMs = 5600): void => {
  if (bubbleMode.value === 'off' || petChatOpen.value || wardrobeOpen.value || !quote) return
  bubblePose.value = pose
  bubbleTag.value = YUU_POSES[pose].cardTag
  bubbleQuote.value = quote
  bubbleVisible.value = true
  if (bubbleTimer !== null) {
    window.clearTimeout(bubbleTimer)
  }
  if (durationMs > 0) {
    bubbleTimer = window.setTimeout(() => {
      bubbleVisible.value = false
    }, durationMs)
  }
}

const switchPoseSmooth = (
  nextPose: YuuSpriteKey,
  options?: {
    bubble?: { pose: YuuSpriteKey; quote: string; durationMs: number }
    fast?: boolean
    profileOverride?: Partial<TransitionProfile>
    spark?: 'star' | 'heart' | 'none'
    skipBubble?: boolean
  }
): void => {
  const baseProfile = TRANSITION_PROFILES[nextPose]
  const merged: TransitionProfile = {
    ...baseProfile,
    ...(options?.profileOverride ?? {}),
  }
  const profile: TransitionProfile = options?.fast
    ? { ...merged, anticipateSec: 0.05, morphSec: 0.18 }
    : merged

  const sparkChoice =
    options?.spark ??
    (nextPose === 'happy' || nextPose === 'eureka' || nextPose === 'stretch'
      ? 'star'
      : nextPose === 'shy'
        ? 'heart'
        : 'none')

  const allowBubble = !options?.skipBubble && !petChatOpen.value && !wardrobeOpen.value

  if (nextPose === currentPose.value && transitionStage === 'none') {
    squashY.vel += profile.peakSquashVel * 0.85
    jumpY.vel += profile.peakJumpVel * 0.7
    tiltZ.vel += profile.peakTiltVel * 0.7
    if (sparkChoice === 'star') spawnSparks('star', 5)
    if (sparkChoice === 'heart') spawnSparks('heart', 4)
    if (allowBubble && options?.bubble) {
      showSpeech(options.bubble.pose, options.bubble.quote, options.bubble.durationMs)
    }
    return
  }

  if (transitionStage === 'morph' && outgoingPose.value) {
    outgoingPose.value = null
    outgoingAlpha = 0
    incomingAlpha = 1
    outgoingScaleVal = 1
    incomingScaleVal = 1
  }

  activeProfile = profile
  pendingPose = nextPose
  pendingBubbleData = allowBubble ? (options?.bubble ?? null) : null
  pendingSpark = sparkChoice
  transitionStage = 'anticipate'
  transitionElapsed = 0
}

const startChoreoBeat = (beat: YuuChoreoBeat, isFinal: boolean): void => {
  const profileOverride: Partial<TransitionProfile> = {}
  if (beat.anticipateSec !== undefined) profileOverride.anticipateSec = beat.anticipateSec
  if (beat.morphSec !== undefined) profileOverride.morphSec = beat.morphSec
  if (beat.jumpVel !== undefined) profileOverride.peakJumpVel = beat.jumpVel
  if (beat.squashVel !== undefined) profileOverride.peakSquashVel = beat.squashVel
  if (beat.tiltVel !== undefined) profileOverride.peakTiltVel = beat.tiltVel

  const bubbleDuration = isFinal
    ? choreoFinalDurationMs
    : Math.max(1800, Math.round((beat.holdSec + 0.6) * 1000))

  switchPoseSmooth(beat.sprite, {
    bubble:
      !choreoSkipBubbles && beat.quote
        ? { pose: beat.sprite, quote: beat.quote, durationMs: bubbleDuration }
        : undefined,
    profileOverride,
    spark: beat.spark,
    skipBubble: choreoSkipBubbles,
  })
  choreoHoldRemaining = Math.max(0, beat.holdSec)
}

const playChoreography = (
  beats: YuuChoreoBeat[],
  options?: { finalDurationMs?: number; onComplete?: () => void; skipBubbles?: boolean }
): void => {
  cancelChoreography()
  if (beats.length === 0) return
  choreoFinalDurationMs = options?.finalDurationMs ?? 6000
  choreoOnComplete = options?.onComplete ?? null
  choreoSkipBubbles = Boolean(options?.skipBubbles)

  const first = beats[0]!
  choreoQueue = beats.slice(1)
  startChoreoBeat(first, choreoQueue.length === 0)
}

const triggerAction = (
  pose: YuuSpriteKey,
  options?: {
    quote?: string
    sticky?: boolean
    durationMs?: number
    fast?: boolean
    skipChoreo?: boolean
    skipBubble?: boolean
    keepWardrobe?: boolean
  }
): void => {
  closeContextMenu()
  minimized.value = false
  if (!options?.keepWardrobe) {
    wardrobeOpen.value = false
  }
  cancelChoreography()

  const quote = options?.quote ?? pickPoseQuote(pose, petStore.personaId)
  const durationMs = options?.durationMs ?? (pose === 'sleep' ? 0 : 6200)
  const skipBubble = Boolean(options?.skipBubble || petChatOpen.value || wardrobeOpen.value)
  emit('actionTriggered', pose, YUU_POSES[pose].label)

  const shouldAutoReturnToIdle =
    !options?.sticky &&
    (pose === 'happy' ||
      pose === 'shy' ||
      pose === 'yawn' ||
      pose === 'stretch' ||
      pose === 'eureka' ||
      pose === 'curtsy')

  const scheduleReturn = (): void => {
    if (!shouldAutoReturnToIdle) return
    const waitMs = YUU_POSES[pose].isTransition ? 1600 : 4800
    poseReturnTimer = window.setTimeout(() => {
      if (currentPose.value === pose && props.aiState === 'idle' && !isFlying.value && !isDragging.value) {
        const returnBeats = buildChoreography(
          pose,
          'idle',
          pickPoseQuote('idle', petStore.personaId),
          activeOutfit.value,
          petStore.personaId
        )
        playChoreography(returnBeats, {
          finalDurationMs: 3600,
          skipBubbles: petChatOpen.value || wardrobeOpen.value || skipBubble,
        })
      }
    }, waitMs)
  }

  if (options?.fast || options?.skipChoreo) {
    switchPoseSmooth(pose, {
      bubble: skipBubble ? undefined : { pose, quote, durationMs },
      fast: Boolean(options?.fast),
      skipBubble,
    })
    scheduleReturn()
    return
  }

  const beats = buildChoreography(
    currentPose.value,
    pose,
    quote,
    activeOutfit.value,
    petStore.personaId
  )
  playChoreography(beats, {
    finalDurationMs: durationMs,
    onComplete: scheduleReturn,
    skipBubbles: skipBubble,
  })
}

const toggleSleep = (): void => {
  closeContextMenu()
  if (currentPose.value === 'sleep') {
    triggerAction('idle', {
      quote: pickPoseQuote('idle', petStore.personaId),
      sticky: true,
      durationMs: 5200,
    })
  } else {
    petChatOpen.value = false
    wardrobeOpen.value = false
    triggerAction('sleep', { sticky: true, durationMs: 0 })
  }
}

const triggerSpontaneousMumble = (): void => {
  closeContextMenu()
  if (currentPose.value === 'sleep') {
    showSpeech('sleep', pickPoseQuote('sleep', petStore.personaId), 4400)
    return
  }
  if (Math.random() < 0.35) {
    const g = getTimeGreeting(petStore.personaId)
    if (g.pose !== 'sleep') {
      triggerAction(g.pose, { quote: g.quote, durationMs: 5400 })
      return
    }
  }
  const mumbles = activePersona.value.mumbles
  const pick = mumbles[Math.floor(Math.random() * mumbles.length)]!
  triggerAction(pick.pose, { quote: pick.quote, durationMs: 5600 })
}

const openPetChat = (): void => {
  closeContextMenu()
  minimized.value = false
  wardrobeOpen.value = false
  bubbleVisible.value = false
  petChatError.value = null
  petChatOpen.value = true
  if (currentPose.value === 'sleep') {
    triggerAction('idle', { sticky: true, skipBubble: true })
  }
  scrollPetChatToBottom()
  void nextTick(() => {
    petChatInputRef.value?.focus()
  })
}

const closePetChat = (): void => {
  petChatOpen.value = false
  petChatError.value = null
}

const togglePetChat = (): void => {
  if (petChatOpen.value) {
    closePetChat()
  } else {
    openPetChat()
  }
}

const openWardrobe = (tab?: WardrobeTab): void => {
  closeContextMenu()
  minimized.value = false
  petChatOpen.value = false
  bubbleVisible.value = false
  if (tab) wardrobeTab.value = tab
  wardrobeOpen.value = true
  wardrobeReaction.value = pickPoseQuote('idle', petStore.personaId)
  if (currentPose.value === 'sleep') {
    triggerAction('idle', { sticky: true, fast: true, skipBubble: true, keepWardrobe: true })
  }
}

const closeWardrobe = (): void => {
  wardrobeOpen.value = false
}

const toggleWardrobe = (): void => {
  if (wardrobeOpen.value) {
    closeWardrobe()
  } else {
    openWardrobe()
  }
}

const celebrateWardrobeSwitch = (reactionQuote: string): void => {
  wardrobeReaction.value = reactionQuote
  if (currentPose.value === 'sleep') {
    currentPose.value = 'idle'
  }
  spawnSparks('star', 6, 50, 36)
  jumpY.vel -= 78
  squashY.vel += 2.35
  tiltZ.vel += (Math.random() < 0.5 ? -1 : 1) * 14
  if (!wardrobeOpen.value) {
    showSpeech(currentPose.value, reactionQuote, 4600)
  }
}

const handleSelectOutfit = (id: YuuOutfitId): void => {
  if (petStore.outfitId === id) return
  petStore.setOutfit(id)
  preloadOutfitSprites(getOutfitById(id))
  celebrateWardrobeSwitch(pickRandomFrom(activePersona.value.outfitChangedQuotes))
}

const handleSelectHeadwear = (id: YuuHeadwearId): void => {
  if (petStore.headwearId === id) return
  petStore.setHeadwear(id)
  celebrateWardrobeSwitch(pickRandomFrom(activePersona.value.headwearChangedQuotes))
}

const handleSelectPersona = (id: PetPersona): void => {
  if (petStore.personaId === id) return
  petStore.setPersona(id)
  const nextPersona = getPersonaById(id)
  celebrateWardrobeSwitch(pickRandomFrom(nextPersona.personaChangedQuotes))
}

const clearPetChatHistory = (): void => {
  petChatMessages.value = []
  petChatError.value = null
  savePetChatMessages()
}

const handleSendPetMessage = async (presetText?: string): Promise<void> => {
  const text = (presetText ?? petChatDraft.value).trim()
  if (!text || petChatSending.value) return

  petChatDraft.value = ''
  petChatError.value = null

  const historySnapshot = petChatMessages.value.slice(-12).map((m) => ({
    role: m.role,
    content: m.content,
  }))

  const userMsg: PetChatMessage = {
    id: `u_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
    role: 'user',
    content: text,
    createdAt: Date.now(),
  }
  petChatMessages.value = [...petChatMessages.value, userMsg].slice(-MAX_CHAT_HISTORY)
  savePetChatMessages()
  scrollPetChatToBottom()

  petChatSending.value = true
  triggerAction('thinking', { sticky: true, fast: true, skipBubble: true })

  try {
    const res = await sendPetChat({
      message: text,
      history: historySnapshot,
      persona: petStore.personaId,
    })
    const botMsg: PetChatMessage = {
      id: `a_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
      role: 'assistant',
      content: res.reply,
      mood: res.mood,
      createdAt: Date.now(),
    }
    petChatMessages.value = [...petChatMessages.value, botMsg].slice(-MAX_CHAT_HISTORY)
    savePetChatMessages()
    scrollPetChatToBottom()

    triggerAction(res.mood || 'happy', {
      skipBubble: true,
      sticky: res.mood === 'idle',
    })
  } catch (err: unknown) {
    petChatError.value = err instanceof Error ? err.message : '信号打了个盹，请稍后再试'
    triggerAction('error', { fast: true, skipBubble: true })
  } finally {
    petChatSending.value = false
    void nextTick(() => {
      petChatInputRef.value?.focus()
    })
  }
}

// Guided combo demonstrations for preview / delight
const playComboRoutine = (kind: 'bedtime' | 'wakeup' | 'brainstorm'): void => {
  closeContextMenu()
  minimized.value = false
  petChatOpen.value = false
  if (kind === 'bedtime') {
    playChoreography(
      [
        {
          sprite: 'yawn',
          holdSec: 1.4,
          anticipateSec: 0.22,
          morphSec: 0.36,
          quote: '唔哈……好困呀，先揉揉眼睛打个哈欠……',
          squashVel: -1.2,
          tiltVel: -8,
        },
        {
          sprite: 'sleep',
          holdSec: 0,
          anticipateSec: 0.32,
          morphSec: 0.50,
          quote: '呼……慢慢趴好，梦见满屏 200 OK，别叫醒我哦……',
          jumpVel: 42,
          squashVel: -2.2,
          tiltVel: -10,
        },
      ],
      { finalDurationMs: 0 }
    )
    emit('actionTriggered', 'sleep', '完整入睡连招')
  } else if (kind === 'wakeup') {
    currentPose.value = 'sleep'
    playChoreography(
      [
        {
          sprite: 'yawn',
          holdSec: 0.95,
          anticipateSec: 0.24,
          morphSec: 0.42,
          quote: '唔嗯……天亮啦？先揉揉惺忪睡眼……',
          jumpVel: -52,
          squashVel: 1.6,
          tiltVel: 6,
        },
        {
          sprite: 'stretch',
          holdSec: 1.25,
          anticipateSec: 0.16,
          morphSec: 0.34,
          quote: '哈啊——举起双手伸个大懒腰！',
          jumpVel: -94,
          squashVel: 3.5,
          spark: 'star',
        },
        {
          sprite: 'curtsy',
          holdSec: 1.0,
          anticipateSec: 0.16,
          morphSec: 0.30,
          quote: '提裙行礼～Yuu 酱元气满满报道！',
          squashVel: -1.4,
          tiltVel: 5,
          spark: 'heart',
        },
        {
          sprite: 'idle',
          holdSec: 0,
          anticipateSec: 0.15,
          morphSec: 0.30,
          quote: '今天想一起探索哪座城市，还是写点代码呢？',
        },
      ],
      { finalDurationMs: 5200 }
    )
    emit('actionTriggered', 'idle', '完整起床连招')
  } else {
    playChoreography(
      [
        {
          sprite: 'thinking',
          holdSec: 1.25,
          anticipateSec: 0.18,
          morphSec: 0.32,
          quote: '嗯……让我仔细推演一下最优方案……',
        },
        {
          sprite: 'eureka',
          holdSec: 1.05,
          anticipateSec: 0.14,
          morphSec: 0.28,
          quote: '叮！灵光一闪，想到绝妙的解法啦！',
          jumpVel: -120,
          squashVel: 2.8,
          spark: 'star',
        },
        {
          sprite: 'working',
          holdSec: 1.5,
          anticipateSec: 0.18,
          morphSec: 0.32,
          quote: '哒哒哒……飞速敲代码实现中！',
        },
        {
          sprite: 'happy',
          holdSec: 1.35,
          anticipateSec: 0.16,
          morphSec: 0.28,
          quote: '耶——一次编译全绿通过！',
          jumpVel: -185,
          squashVel: 3.6,
          spark: 'star',
        },
        {
          sprite: 'curtsy',
          holdSec: 0.95,
          anticipateSec: 0.16,
          morphSec: 0.30,
          quote: '任务圆满收官，随时听候下次吩咐～',
          squashVel: -1.4,
        },
        {
          sprite: 'idle',
          holdSec: 0,
          anticipateSec: 0.16,
          morphSec: 0.30,
          quote: '已回到待机状态，随时叫我哦。',
        },
      ],
      { finalDurationMs: 4800 }
    )
    emit('actionTriggered', 'working', '思考→灵感→干活→欢呼连招')
  }
}

// Launch pet into ballistic wall-bounce flight!
const launchThrow = (vx: number, vy: number): void => {
  closeContextMenu()
  minimized.value = false
  petChatOpen.value = false
  wardrobeOpen.value = false
  cancelChoreography()

  const maxSpeed = 1900
  const speed = Math.hypot(vx, vy)
  const scale = speed > maxSpeed ? maxSpeed / speed : 1
  flyVx = vx * scale
  flyVy = vy * scale
  flyAngularVel = clamp(flyVx * 0.24, -380, 380)
  bounceCount = 0
  isFlying.value = true
  windEnergy = 1.4

  const midAirPose: YuuPoseKey = speed > 1150 ? 'error' : 'shy'
  switchPoseSmooth(midAirPose, {
    bubble: { pose: midAirPose, quote: '呀啊啊啊——飞起来啦！', durationMs: 2600 },
    fast: true,
  })
  emit('actionTriggered', midAirPose, '弹射飞行')
}

const launchRandomFling = (): void => {
  const dirX = Math.random() < 0.5 ? -1 : 1
  const vx = dirX * (780 + Math.random() * 680)
  const vy = -(720 + Math.random() * 520)
  launchThrow(vx, vy)
}

const setBubbleMode = (mode: YuuBubbleMode): void => {
  bubbleMode.value = mode
  saveLayout()
  if (mode === 'off') {
    bubbleVisible.value = false
  } else {
    showSpeech(currentPose.value, bubbleQuote.value || pickPoseQuote(currentPose.value, petStore.personaId), 5200)
  }
}

const setSizePx = (next: number): void => {
  const clampedSize = clamp(Math.round(next), MIN_SIZE, MAX_SIZE)
  const delta = clampedSize - sizePx.value
  sizePx.value = clampedSize
  const nextPos = clampViewportPos(posX.value - delta * 0.5, posY.value - delta, clampedSize)
  posX.value = nextPos.x
  posY.value = nextPos.y
  syncCanvasResolution()
  saveLayout()
}

const clearTransformTimers = (): void => {
  if (transformTimerA !== null) {
    window.clearTimeout(transformTimerA)
    transformTimerA = null
  }
  if (transformTimerB !== null) {
    window.clearTimeout(transformTimerB)
    transformTimerB = null
  }
}

const handleMinimize = (): void => {
  if (minimized.value || petSealingOut.value) return
  closeContextMenu()
  petChatOpen.value = false
  wardrobeOpen.value = false
  bubbleVisible.value = false
  cancelChoreography()
  clearTransformTimers()

  if (reducedMotion) {
    syncSparkFromPet()
    minimized.value = true
    sparklencePhase.value = 'closed'
    saveLayout()
    return
  }

  syncSparkFromPet()
  petSealingOut.value = true
  spawnSparks('star', 6, 50, 48)
  transformTimerA = window.setTimeout(() => {
    petSealingOut.value = false
    minimized.value = true
    sparklencePhase.value = 'sealing'
    saveLayout()
    transformTimerB = window.setTimeout(() => {
      sparklencePhase.value = 'closed'
    }, 520)
  }, 240)
}

const handleSummonFromSparklence = (): void => {
  if (!minimized.value || sparklencePhase.value !== 'closed') return
  clearTransformTimers()

  const emergeAndGreet = (): void => {
    minimized.value = false
    sparklencePhase.value = 'closed'
    petEmergeHalo.value = !reducedMotion
    saveLayout()
    void nextTick(() => {
      syncCanvasResolution()
      const sq = activePersona.value.summonQuotes
      if (activeOutfit.value.hasTransitionSprites) {
        playChoreography(
          [
            {
              sprite: 'curtsy',
              holdSec: 0.95,
              anticipateSec: 0.12,
              morphSec: 0.24,
              quote: sq.arrive,
              jumpVel: -105,
              squashVel: 2.8,
              spark: 'star',
            },
            {
              sprite: 'happy',
              holdSec: 1.4,
              anticipateSec: 0.14,
              morphSec: 0.26,
              quote: sq.ready,
              jumpVel: -135,
              squashVel: 3.1,
              spark: 'star',
            },
            {
              sprite: 'idle',
              holdSec: 0,
              anticipateSec: 0.15,
              morphSec: 0.28,
              quote: sq.idle,
            },
          ],
          { finalDurationMs: 4200 }
        )
      } else {
        const greetPose = resolveEffectiveSprite('happy', activeOutfit.value)
        playChoreography(
          [
            {
              sprite: greetPose,
              holdSec: 1.35,
              anticipateSec: 0.14,
              morphSec: 0.26,
              quote: sq.ready,
              jumpVel: -135,
              squashVel: 3.1,
              spark: 'star',
            },
            {
              sprite: 'idle',
              holdSec: 0,
              anticipateSec: 0.15,
              morphSec: 0.28,
              quote: sq.idle,
            },
          ],
          { finalDurationMs: 4200 }
        )
      }
      emit('actionTriggered', 'happy', 'Y 字变身器召唤')
    })
    if (!reducedMotion) {
      transformTimerB = window.setTimeout(() => {
        petEmergeHalo.value = false
      }, 680)
    }
  }

  if (reducedMotion) {
    emergeAndGreet()
    return
  }

  sparklencePhase.value = 'summoning'
  transformTimerA = window.setTimeout(() => {
    emergeAndGreet()
  }, 560)
}

const handleHidePet = (): void => {
  closeContextMenu()
  petChatOpen.value = false
  wardrobeOpen.value = false
  emit('hide')
}

// Pointer drag + velocity tracking + catch mid-air + fling release
const handlePointerDown = (event: PointerEvent): void => {
  if (event.button !== 0) return
  closeContextMenu()

  const caughtInFlight = isFlying.value
  if (caughtInFlight) {
    isFlying.value = false
    flyVx = 0
    flyVy = 0
    flyAngularVel = 0
    tiltZ.v = normalizeAngleDeg(tiltZ.v)
    showSpeech('shy', '呼……被稳稳接住啦！', 2200)
  }

  isDragging.value = true
  dragMoved = false
  dragStartClientX = event.clientX
  dragStartClientY = event.clientY
  lastDragClientX = event.clientX
  dragStartPosX = posX.value
  dragStartPosY = posY.value
  dragSamples.length = 0
  dragSamples.push({ x: event.clientX, y: event.clientY, t: performance.now() })
  ;(event.currentTarget as HTMLElement | null)?.setPointerCapture(event.pointerId)
}

const handlePointerMoveLocal = (event: PointerEvent): void => {
  if (!isDragging.value) return
  const now = performance.now()
  const dx = event.clientX - dragStartClientX
  const dy = event.clientY - dragStartClientY
  const stepDx = event.clientX - lastDragClientX
  lastDragClientX = event.clientX
  if (Math.hypot(dx, dy) > 5) {
    if (!dragMoved) {
      cancelChoreography()
    }
    dragMoved = true
  }
  const next = clampViewportPos(dragStartPosX + dx, dragStartPosY + dy)
  posX.value = next.x
  posY.value = next.y
  tiltZ.vel += clamp(-stepDx * 2.2, -110, 110)
  windEnergy = Math.min(1.6, windEnergy + Math.abs(stepDx) * 0.02)

  dragSamples.push({ x: event.clientX, y: event.clientY, t: now })
  while (dragSamples.length > 6 || (dragSamples.length > 1 && now - dragSamples[0]!.t > 95)) {
    dragSamples.shift()
  }
}

const handlePointerUp = (): void => {
  if (!isDragging.value) return
  isDragging.value = false

  if (dragMoved) {
    const now = performance.now()
    let vx = 0
    let vy = 0
    if (dragSamples.length >= 2) {
      const oldest = dragSamples[0]!
      const newest = dragSamples[dragSamples.length - 1]!
      const dtSec = (newest.t - oldest.t) / 1000
      if (dtSec > 0.008 && now - newest.t < 70) {
        vx = (newest.x - oldest.x) / dtSec
        vy = (newest.y - oldest.y) / dtSec
      }
    }

    const launchSpeed = Math.hypot(vx, vy)
    if (launchSpeed >= 400 && !reducedMotion) {
      launchThrow(vx, vy)
    } else {
      squashY.vel -= 2.2
      saveLayout()
    }
  } else {
    // Left-click pat / wake up interaction
    if (currentPose.value === 'sleep') {
      triggerAction('idle', {
        quote: pickPoseQuote('idle', petStore.personaId),
        sticky: true,
        durationMs: 5200,
      })
    } else {
      const next: YuuPoseKey = Math.random() < 0.58 ? 'happy' : 'shy'
      triggerAction(next, { durationMs: 4800 })
    }
  }
}

const handleWheel = (event: WheelEvent): void => {
  if (!hovered.value) return
  event.preventDefault()
  const step = event.deltaY < 0 ? 12 : -12
  setSizePx(sizePx.value + step)
}

const handleContextMenu = (event: MouseEvent): void => {
  event.preventDefault()
  const menuW = 190
  const menuH = 286
  const x = clamp(event.clientX, 12, window.innerWidth - menuW - 12)
  const y = clamp(event.clientY, 12, window.innerHeight - menuH - 12)
  activeSubmenu.value = null
  contextMenu.value = { x, y }
}

const handleWindowPointerMove = (event: PointerEvent): void => {
  pointerClientX = event.clientX
  pointerClientY = event.clientY
  pointerTracked = true
}

const handleWindowClick = (event: MouseEvent): void => {
  const target = event.target as HTMLElement | null
  if (!target?.closest('[data-yuu-menu]')) {
    closeContextMenu()
  }
}

const isEditableElement = (el: Element | null): boolean => {
  if (!el) return false
  const tag = el.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return true
  return (el as HTMLElement).isContentEditable === true
}

const handleWindowKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape') {
    if (contextMenu.value) {
      closeContextMenu()
      return
    }
    if (wardrobeOpen.value) {
      closeWardrobe()
      return
    }
    if (petChatOpen.value) {
      closePetChat()
      return
    }
  }

  if (!hovered.value || minimized.value || isDragging.value || isFlying.value) return
  if (event.ctrlKey || event.metaKey || event.altKey) return
  if (isEditableElement(document.activeElement)) return

  const key = event.key.toLowerCase()
  if (key === 't') {
    event.preventDefault()
    togglePetChat()
  } else if (key === 'w') {
    event.preventDefault()
    toggleWardrobe()
  } else if (key === 'z') {
    event.preventDefault()
    toggleSleep()
  }
}

const handleWindowResize = (): void => {
  viewportW.value = window.innerWidth
  viewportH.value = window.innerHeight
  const clamped = clampViewportPos(posX.value, posY.value)
  posX.value = clamped.x
  posY.value = clamped.y
  const clampedSpark = clampSparkPos(sparkX.value, sparkY.value)
  sparkX.value = clampedSpark.x
  sparkY.value = clampedSpark.y
}

// Render a single sprite onto Canvas with delicate ahoge & skirt hem flutter ONLY
const drawFlutteredPose = (
  ctx: CanvasRenderingContext2D,
  img: HTMLImageElement,
  pose: YuuSpriteKey,
  canvasSize: number,
  alpha: number,
  localScale: number,
  time: number,
  wind: number,
  overlayBlinkImg?: HTMLImageElement | null,
  overlayBlinkAlpha = 0
): void => {
  if (!img.complete || img.naturalWidth === 0 || alpha <= 0.004) return

  const srcW = img.naturalWidth
  const srcH = img.naturalHeight
  const padScale = localScale
  const dstW = canvasSize * padScale
  const dstH = canvasSize * padScale
  const originX = (canvasSize - dstW) * 0.5
  const originY = canvasSize * 0.92 - dstH * 0.92

  const isSleep = pose === 'sleep'
  const isStretch = pose === 'stretch'
  // Skip 68-slice cloth wave during fast drag/flight for 100% silky frame times
  const effectiveWind =
    reducedMotion || isSleep || isFlying.value || isDragging.value
      ? 0
      : 1 + Math.min(wind, 1.2) * 0.32

  ctx.save()
  ctx.globalAlpha = alpha

  if (effectiveWind <= 0.01) {
    ctx.drawImage(img, originX, originY, dstW, dstH)
    if (overlayBlinkImg && overlayBlinkImg.complete && overlayBlinkAlpha > 0.01) {
      ctx.globalAlpha = alpha * overlayBlinkAlpha
      ctx.drawImage(overlayBlinkImg, originX, originY, dstW, dstH)
    }
    ctx.restore()
    return
  }

  const slices = CANVAS_SLICE_COUNT
  const srcStep = srcH / slices
  const dstStep = dstH / slices
  const overlap = 0.75

  for (let i = 0; i < slices; i++) {
    const sy = i * srcStep
    const dy = originY + i * dstStep
    const normY = (i + 0.5) / slices

    let waveDx = 0
    if (!isStretch && normY < 0.112) {
      const tipWeight = Math.pow(1 - normY / 0.112, 1.6)
      waveDx = Math.sin(time * 2.3 - normY * 5.0) * 1.15 * tipWeight * effectiveWind
    } else if (normY > 0.675 && normY < 0.805) {
      const u = (normY - 0.675) / 0.13
      const envelope = Math.sin(u * Math.PI)
      waveDx = Math.sin(time * 2.05 - u * 0.75) * 0.95 * envelope * effectiveWind
    }

    const scaledDx = (waveDx / 512) * dstW
    ctx.drawImage(
      img,
      0,
      sy,
      srcW,
      srcStep + 0.5,
      originX + scaledDx,
      dy,
      dstW,
      dstStep + overlap
    )

    if (
      overlayBlinkImg &&
      overlayBlinkImg.complete &&
      overlayBlinkAlpha > 0.01 &&
      normY >= 0.30 &&
      normY <= 0.48
    ) {
      ctx.save()
      ctx.globalAlpha = alpha * overlayBlinkAlpha
      ctx.drawImage(
        overlayBlinkImg,
        0,
        sy,
        srcW,
        srcStep + 0.5,
        originX + scaledDx,
        dy,
        dstW,
        dstStep + overlap
      )
      ctx.restore()
    }
  }

  ctx.restore()
}

const renderCanvas = (): void => {
  const canvas = canvasRef.value
  if (!canvas) return
  const ctx = canvas.getContext('2d')
  if (!ctx) return

  syncCanvasResolution()
  const w = canvas.width
  ctx.clearRect(0, 0, w, w)

  const outfit = activeOutfit.value
  const headwear = activeHeadwear.value
  const blinkImg = outfit.hasBlinkSprite ? (imageCache.get(`${outfit.id}:idle-blink`) ?? null) : null

  const drawCompositePose = (pose: YuuSpriteKey, alpha: number, localScale: number): void => {
    const img = getOutfitSpriteImage(pose, outfit)
    if (!img) return
    const effPose = resolveEffectiveSprite(pose, outfit)
    drawHeadwearBack(ctx, headwear, effPose, w, alpha, localScale, simTime, windEnergy, outfit.id)
    drawFlutteredPose(
      ctx,
      img,
      effPose,
      w,
      alpha,
      localScale,
      simTime,
      windEnergy,
      effPose === 'idle' ? blinkImg : null,
      effPose === 'idle' ? blinkAlpha : 0
    )
    drawHeadwearFront(ctx, headwear, effPose, w, alpha, localScale, simTime, windEnergy)
  }

  if (outgoingPose.value && outgoingAlpha > 0.005) {
    drawCompositePose(outgoingPose.value, outgoingAlpha, outgoingScaleVal)
  }

  drawCompositePose(currentPose.value, incomingAlpha, incomingScaleVal)
}

const stepBallisticPhysics = (dt: number): void => {
  const sz = sizePx.value
  const minX = 6
  const maxX = Math.max(minX, window.innerWidth - sz - 6)
  const minY = 6
  const maxY = Math.max(minY, window.innerHeight - sz - 6)

  flyVy += 1480 * dt
  flyVx *= Math.exp(-0.18 * dt)
  flyVy *= Math.exp(-0.10 * dt)
  flyAngularVel *= Math.exp(-0.45 * dt)

  let nextX = posX.value + flyVx * dt
  let nextY = posY.value + flyVy * dt

  tiltZ.v += flyAngularVel * dt
  tiltZ.vel = 0
  windEnergy = clamp(Math.hypot(flyVx, flyVy) / 650, 0.3, 2.2)

  let hitWall = false
  let sparkX = 50
  let sparkY = 50
  let impactStrength = 0

  if (nextX < minX) {
    nextX = minX
    impactStrength = Math.abs(flyVx)
    flyVx = Math.abs(flyVx) * 0.76
    flyAngularVel = clamp(flyVy * 0.28, -360, 360)
    squashY.vel += clamp(impactStrength * 0.006, 1.6, 4.6)
    hitWall = impactStrength > 150
    sparkX = 12
    sparkY = 50
  } else if (nextX > maxX) {
    nextX = maxX
    impactStrength = Math.abs(flyVx)
    flyVx = -Math.abs(flyVx) * 0.76
    flyAngularVel = clamp(-flyVy * 0.28, -360, 360)
    squashY.vel += clamp(impactStrength * 0.006, 1.6, 4.6)
    hitWall = impactStrength > 150
    sparkX = 88
    sparkY = 50
  }

  if (nextY < minY) {
    nextY = minY
    impactStrength = Math.max(impactStrength, Math.abs(flyVy))
    flyVy = Math.abs(flyVy) * 0.72
    flyVx *= 0.94
    squashY.vel -= clamp(Math.abs(flyVy) * 0.006, 1.6, 4.2)
    hitWall = hitWall || impactStrength > 150
    sparkX = 50
    sparkY = 12
  } else if (nextY > maxY) {
    nextY = maxY
    const floorHitSpeed = Math.abs(flyVy)
    impactStrength = Math.max(impactStrength, floorHitSpeed)
    if (floorHitSpeed > 95) {
      flyVy = -floorHitSpeed * 0.65
      flyVx *= 0.87
      flyAngularVel = clamp(flyVx * 0.26, -320, 320)
      squashY.vel -= clamp(floorHitSpeed * 0.0075, 1.8, 5.2)
      hitWall = floorHitSpeed > 150
      sparkX = 50
      sparkY = 88
    } else {
      flyVy = 0
      flyVx *= Math.exp(-5.8 * dt)
      flyAngularVel *= Math.exp(-11.0 * dt)
      tiltZ.v = normalizeAngleDeg(tiltZ.v) * Math.exp(-9.0 * dt)
      tiltZ.vel = 0
    }
  }

  posX.value = nextX
  posY.value = nextY

  if (hitWall) {
    bounceCount += 1
    spawnSparks('impact', 6, sparkX, sparkY)
    const bounceList = activePersona.value.bounceQuotes
    const quote = bounceList[Math.min(bounceCount - 1, bounceList.length - 1)]!
    showSpeech(bounceCount >= 3 ? 'error' : 'shy', quote, 2200)
    if (bounceCount === 3 && currentPose.value !== 'error') {
      switchPoseSmooth('error', { fast: true })
    }
  }

  if (nextY >= maxY - 1.5 && Math.abs(flyVy) < 12 && Math.abs(flyVx) < 28 && Math.abs(normalizeAngleDeg(tiltZ.v)) < 12) {
    isFlying.value = false
    flyVx = 0
    flyVy = 0
    flyAngularVel = 0
    tiltZ.v = normalizeAngleDeg(tiltZ.v)
    saveLayout()

    if (bounceCount >= 2) {
      triggerAction('error', {
        quote:
          petStore.personaId === 'roast'
            ? `连撞 ${bounceCount} 次墙，你这是在给屏幕做抗冲击测试吗？`
            : `呜呜撞了 ${bounceCount} 下，头好晕，别再扔人家啦…`,
        durationMs: 3600,
        fast: true,
        skipChoreo: true,
      })
      poseReturnTimer = window.setTimeout(() => {
        if (!isFlying.value && !isDragging.value && props.aiState === 'idle') {
          const recoveryBeats = buildChoreography(
            'error',
            'idle',
            pickPoseQuote('idle', petStore.personaId),
            activeOutfit.value,
            petStore.personaId
          )
          playChoreography(recoveryBeats, { finalDurationMs: 3600 })
        }
      }, 3200)
    } else {
      triggerAction('shy', {
        quote: pickPoseQuote('shy', petStore.personaId),
        durationMs: 3000,
        skipChoreo: true,
      })
    }
  }
}

// 60fps master loop: blink, breeze, multi-beat choreography sequencer, 3-phase morph, physics & Canvas render
const animateFrame = (ts: number): void => {
  const dt = lastTs > 0 ? Math.min(0.04, (ts - lastTs) / 1000) : 0.016
  lastTs = ts
  simTime += dt

  const meta = currentMeta.value
  const motionScale = reducedMotion ? 0.15 : 1

  // 1. Natural eyelid blink state machine (idle only)
  if (currentPose.value === 'idle' && !isFlying.value && transitionStage === 'none') {
    if (blinkTimer > 0) {
      blinkTimer += dt
      if (blinkTimer < 0.065) {
        blinkAlpha = blinkTimer / 0.065
      } else if (blinkTimer < 0.095) {
        blinkAlpha = 1
      } else if (blinkTimer < 0.19) {
        blinkAlpha = 1 - (blinkTimer - 0.095) / 0.095
      } else {
        blinkAlpha = 0
        blinkTimer = 0
        if (blinkDoubleQueued) {
          blinkDoubleQueued = false
          blinkCountdown = 0.14
        } else {
          blinkCountdown = 2.4 + Math.random() * 2.8
        }
      }
    } else {
      blinkAlpha = 0
      blinkCountdown -= dt
      if (blinkCountdown <= 0) {
        blinkTimer = 0.001
        blinkDoubleQueued = Math.random() < 0.24
      }
    }
  } else {
    blinkAlpha = 0
    blinkTimer = 0
  }

  // 2. Spontaneous gentle indoor breeze gust
  if (!isFlying.value && !isDragging.value) {
    if (breezePhase > 0) {
      breezePhase += dt
      const gustDur = 2.2
      if (breezePhase >= gustDur) {
        breezePhase = 0
        breezeCountdown = 3.5 + Math.random() * 4.5
      } else {
        const gustWave = Math.sin((breezePhase / gustDur) * Math.PI)
        windEnergy = Math.max(windEnergy * Math.exp(-3 * dt), gustWave * 0.72)
      }
    } else {
      windEnergy *= Math.exp(-2.8 * dt)
      breezeCountdown -= dt
      if (breezeCountdown <= 0) {
        breezePhase = 0.001
      }
    }
  }

  // 3. Advance 3-phase kinetic morph
  let antWeight = 0
  if (transitionStage === 'anticipate') {
    transitionElapsed += dt
    const dur = reducedMotion ? 0.05 : activeProfile.anticipateSec
    const t = clamp(transitionElapsed / dur, 0, 1)
    antWeight = t * t * (3 - 2 * t)
    motionBlurPx.value = reducedMotion ? 0 : antWeight * 0.75

    if (t >= 1 && pendingPose) {
      outgoingPose.value = currentPose.value
      currentPose.value = pendingPose
      pendingPose = null
      outgoingAlpha = 1
      incomingAlpha = 0
      outgoingScaleVal = 1
      incomingScaleVal = 0.965
      transitionStage = 'morph'
      transitionElapsed = 0

      if (!isFlying.value) {
        jumpY.vel += activeProfile.peakJumpVel * motionScale
        squashY.vel += activeProfile.peakSquashVel * motionScale
        tiltZ.vel += activeProfile.peakTiltVel * motionScale
      }

      if (pendingSpark === 'star') {
        spawnSparks('star', 6)
      } else if (pendingSpark === 'heart' && !isFlying.value) {
        spawnSparks('heart', 4)
      }
      pendingSpark = 'none'

      if (pendingBubbleData) {
        const b = pendingBubbleData
        pendingBubbleData = null
        showSpeech(b.pose, b.quote, b.durationMs)
      }
    }
  } else if (transitionStage === 'morph') {
    transitionElapsed += dt
    const dur = reducedMotion ? 0.10 : activeProfile.morphSec
    const t = clamp(transitionElapsed / dur, 0, 1)
    const eased = t * t * (3 - 2 * t)
    outgoingAlpha = 1 - eased
    incomingAlpha = eased
    outgoingScaleVal = 1 - eased * 0.035
    incomingScaleVal = 0.965 + eased * 0.035
    motionBlurPx.value = reducedMotion ? 0 : Math.sin(t * Math.PI) * 0.9

    if (t >= 1) {
      outgoingPose.value = null
      outgoingAlpha = 0
      incomingAlpha = 1
      outgoingScaleVal = 1
      incomingScaleVal = 1
      motionBlurPx.value = 0
      transitionStage = 'none'
    }
  } else if (!isFlying.value && !isDragging.value) {
    if (choreoHoldRemaining > 0) {
      choreoHoldRemaining -= dt
    }
    if (choreoHoldRemaining <= 0) {
      if (choreoQueue.length > 0) {
        const nextBeat = choreoQueue.shift()!
        startChoreoBeat(nextBeat, choreoQueue.length === 0)
      } else if (choreoOnComplete) {
        const cb = choreoOnComplete
        choreoOnComplete = null
        cb()
      }
    }
  }

  // 4. Physics integration
  if (isFlying.value) {
    stepBallisticPhysics(dt)
    stepSpring(squashY, 1.0, 180, 10, dt)
    stepSpring(jumpY, 0, 180, 12, dt)
    stepSpring(rotX, 0, 90, 10, dt)
    stepSpring(rotY, 0, 90, 10, dt)
  } else {
    const baseSquash = isDragging.value
      ? 1.07
      : 1 + Math.sin(simTime * meta.breatheFreq) * meta.breatheAmp * motionScale
    const targetSquash =
      antWeight > 0
        ? baseSquash + (activeProfile.preSquash - baseSquash) * antWeight
        : baseSquash
    stepSpring(squashY, targetSquash, antWeight > 0 ? 190 : 135, 11.5, dt)

    const baseJump = isDragging.value
      ? -4
      : -Math.abs(Math.sin(simTime * (meta.breatheFreq * 0.5))) * meta.bobAmp * motionScale
    const targetJump =
      antWeight > 0 ? baseJump + (activeProfile.preJump - baseJump) * antWeight : baseJump
    stepSpring(jumpY, targetJump, antWeight > 0 ? 180 : 120, 10.5, dt)

    const baseTiltZ = isDragging.value
      ? 0
      : Math.sin(simTime * (meta.breatheFreq * 0.55)) * meta.swayAmp * motionScale
    const targetTiltZ =
      antWeight > 0 ? baseTiltZ + (activeProfile.preTilt - baseTiltZ) * antWeight : baseTiltZ
    stepSpring(tiltZ, targetTiltZ, antWeight > 0 ? 150 : 90, 8.5, dt)

    let targetRotY = 0
    let targetRotX = 0
    if (pointerTracked && !reducedMotion && !isDragging.value && currentPose.value !== 'sleep') {
      const cx = posX.value + sizePx.value * 0.5
      const cy = posY.value + sizePx.value * 0.45
      const nx = clamp((pointerClientX - cx) / 360, -1, 1)
      const ny = clamp((pointerClientY - cy) / 300, -1, 1)
      targetRotY = nx * 8.5
      targetRotX = -ny * 5.5
    }
    if (antWeight > 0) {
      targetRotY += activeProfile.preRotY * antWeight
    }
    stepSpring(rotY, targetRotY, 78, 11, dt)
    stepSpring(rotX, targetRotX, 78, 11, dt)
  }

  const sy = clamp(squashY.v, 0.78, 1.24)
  const sx = 1 / Math.sqrt(sy)
  const tz = isFlying.value ? tiltZ.v : clamp(tiltZ.v, -26, 26)
  const originStr = isFlying.value ? '50% 50%' : '50% 92%'

  motionTransform.value = `perspective(720px) translate3d(0, ${jumpY.v.toFixed(2)}px, 0) rotateZ(${tz.toFixed(2)}deg) rotateX(${rotX.v.toFixed(2)}deg) rotateY(${rotY.v.toFixed(2)}deg) scale3d(${sx.toFixed(4)}, ${sy.toFixed(4)}, 1)`
  if (canvasRef.value) {
    canvasRef.value.style.transformOrigin = originStr
  }

  renderCanvas()
  rafId = window.requestAnimationFrame(animateFrame)
}

const syncFromAiState = (state: YuuAiState): void => {
  // Peaceful sleep, minimized Sparklence & active pet-chat isolation
  if (minimized.value || isFlying.value || isDragging.value || currentPose.value === 'sleep' || petChatOpen.value) {
    return
  }
  switch (state) {
    case 'thinking':
      triggerAction('thinking', { sticky: true, durationMs: 0 })
      break
    case 'searching':
      triggerAction('searching', { sticky: true, durationMs: 0 })
      break
    case 'streaming':
      triggerAction('working', { sticky: true, durationMs: 0 })
      break
    case 'error':
      triggerAction('error', { sticky: true, durationMs: 6500 })
      break
    default:
      if (
        currentPose.value === 'thinking' ||
        currentPose.value === 'searching' ||
        currentPose.value === 'working' ||
        currentPose.value === 'error'
      ) {
        triggerAction('idle', { sticky: true, durationMs: 4200 })
      }
      break
  }
}

defineExpose({
  triggerAction,
  playComboRoutine,
  launchRandomFling,
  setBubbleMode,
  setSizePx,
  resetToBottomRight,
  openPetChat,
  togglePetChat,
  openWardrobe,
  toggleWardrobe,
  toggleSleep,
  triggerTimeGreeting: () => {
    const g = getTimeGreeting(petStore.personaId)
    if (g.pose === 'sleep') {
      playComboRoutine('bedtime')
    } else if (activeOutfit.value.hasTransitionSprites) {
      playChoreography(
        [
          {
            sprite: 'curtsy',
            holdSec: 1.0,
            anticipateSec: 0.16,
            morphSec: 0.30,
            quote: g.quote,
            squashVel: -1.4,
            spark: 'heart',
          },
          {
            sprite: g.pose,
            holdSec: 0,
            anticipateSec: 0.16,
            morphSec: 0.30,
            quote: g.quote,
          },
        ],
        { finalDurationMs: 5600 }
      )
      emit('actionTriggered', g.pose, '时段问候')
    } else {
      triggerAction(g.pose, { quote: g.quote, durationMs: 5600 })
      emit('actionTriggered', g.pose, '时段问候')
    }
  },
})

watch(
  () => petStore.outfitId,
  () => {
    preloadOutfitSprites(activeOutfit.value)
  }
)

watch(
  () => props.aiState,
  (next) => {
    syncFromAiState(next)
  }
)

watch(
  () => snowStore.yuuSnowEvent.seq,
  (seq) => {
    if (seq === 0) return
    if (
      minimized.value ||
      isFlying.value ||
      isDragging.value ||
      petChatOpen.value ||
      wardrobeOpen.value ||
      currentPose.value === 'sleep' ||
      props.aiState !== 'idle'
    ) {
      return
    }
    const kind = snowStore.yuuSnowEvent.kind
    if (kind === 'dusted') {
      const quote = pickRandomFrom(activePersona.value.snowDustedQuotes)
      triggerAction('shy', { quote, durationMs: 5400, skipChoreo: true })
    } else if (kind === 'frosted') {
      const quote = pickRandomFrom(activePersona.value.snowFrostedQuotes)
      triggerAction('thinking', { quote, durationMs: 5200, skipChoreo: true })
    } else {
      const quote = pickRandomFrom(activePersona.value.snowSweptQuotes)
      const pose: YuuSpriteKey = Math.random() < 0.65 ? 'happy' : 'curtsy'
      triggerAction(pose, { quote, durationMs: 4800, skipChoreo: true })
    }
  }
)

onMounted(() => {
  reducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false
  viewportW.value = window.innerWidth
  viewportH.value = window.innerHeight

  preloadOutfitSprites(activeOutfit.value)

  let restored = false
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (raw) {
      const parsed = JSON.parse(raw) as {
        x?: number
        y?: number
        sparkX?: number
        sparkY?: number
        sizePx?: number
        bubbleMode?: YuuBubbleMode
        minimized?: boolean
      }
      if (typeof parsed.sizePx === 'number') {
        sizePx.value = clamp(parsed.sizePx, MIN_SIZE, MAX_SIZE)
      }
      if (parsed.bubbleMode === 'card' || parsed.bubbleMode === 'text' || parsed.bubbleMode === 'off') {
        bubbleMode.value = parsed.bubbleMode
      }
      if (typeof parsed.minimized === 'boolean') {
        minimized.value = parsed.minimized
      }
      if (typeof parsed.x === 'number' && typeof parsed.y === 'number') {
        const clamped = clampViewportPos(parsed.x, parsed.y, sizePx.value)
        posX.value = clamped.x
        posY.value = clamped.y
        restored = true
      }
      if (typeof parsed.sparkX === 'number' && typeof parsed.sparkY === 'number') {
        const clampedSpark = clampSparkPos(parsed.sparkX, parsed.sparkY)
        sparkX.value = clampedSpark.x
        sparkY.value = clampedSpark.y
      } else if (restored) {
        syncSparkFromPet()
      }
    }
  } catch {
    // Fallback to default position
  }
  if (!restored) {
    resetToBottomRight()
  }

  syncCanvasResolution()
  const greeting = getTimeGreeting(petStore.personaId)
  currentPose.value = greeting.pose
  if (!minimized.value) {
    showSpeech(greeting.pose, greeting.quote, 4600)
  }

  window.addEventListener('pointermove', handleWindowPointerMove, { passive: true })
  window.addEventListener('click', handleWindowClick)
  window.addEventListener('keydown', handleWindowKeydown)
  window.addEventListener('resize', handleWindowResize)

  lastTs = 0
  rafId = window.requestAnimationFrame(animateFrame)
})

onUnmounted(() => {
  if (rafId !== null) window.cancelAnimationFrame(rafId)
  if (bubbleTimer !== null) window.clearTimeout(bubbleTimer)
  clearTransformTimers()
  cancelChoreography()
  window.removeEventListener('pointermove', handleWindowPointerMove)
  window.removeEventListener('click', handleWindowClick)
  window.removeEventListener('keydown', handleWindowKeydown)
  window.removeEventListener('resize', handleWindowResize)
})
</script>

<template>
  <Teleport to="body">
    <!-- Minimized Yuu-Sparklence (Draggable Silver-White Y-Wing Transformer) -->
    <YuuSparklence
      v-if="minimized"
      :phase="sparklencePhase"
      :x="sparkX"
      :y="sparkY"
      @move="handleSparklenceMove"
      @drag-end="saveLayout"
      @summon="handleSummonFromSparklence"
    />

    <!-- Floating Transparent Chibi Maid Stage (NEVER transition left/top to keep 60fps drag & throw zero-latency!) -->
    <div
      v-else
      data-yuu-pet-stage
      :data-yuu-flying="isFlying ? 'true' : 'false'"
      :data-yuu-dragging="isDragging ? 'true' : 'false'"
      :data-yuu-sleeping="currentPose === 'sleep' ? 'true' : 'false'"
      :class="[
        'fixed z-40 select-none transition-[transform,opacity,filter] duration-200',
        petSealingOut ? 'scale-50 opacity-0 brightness-150' : 'scale-100 opacity-100',
      ]"
      :style="{
        left: `${posX}px`,
        top: `${posY}px`,
        width: `${sizePx}px`,
        height: `${sizePx}px`,
      }"
      @mouseenter="hovered = true"
      @mouseleave="hovered = false"
      @wheel="handleWheel"
      @contextmenu="handleContextMenu"
    >
      <!-- Radiant Starlight Ring Burst Right as Yuu-chan Emerges from Sparklence -->
      <span
        v-if="petEmergeHalo"
        class="yuu-emerge-halo pointer-events-none absolute left-1/2 top-1/2 -z-10 h-28 w-28 -translate-x-1/2 -translate-y-1/2 rounded-full"
        aria-hidden="true"
      />
      <!-- Top Reaction Bubble (Hidden automatically while Pet Chat is open) -->
      <Transition
        enter-active-class="transition duration-200 ease-out"
        enter-from-class="translate-y-2 scale-95 opacity-0"
        enter-to-class="translate-y-0 scale-100 opacity-100"
        leave-active-class="transition duration-150 ease-in"
        leave-from-class="opacity-100"
        leave-to-class="translate-y-1 opacity-0"
      >
        <div
          v-if="bubbleVisible && !petChatOpen && !wardrobeOpen && bubbleMode === 'card' && bubbleQuote"
          class="pointer-events-none absolute -top-2 left-1/2 z-10 w-[216px] -translate-x-1/2 -translate-y-full rounded-2xl border border-neutral-200/90 bg-white/95 p-3 text-center shadow-[0_12px_34px_rgba(0,0,0,0.12)] backdrop-blur-md dark:border-neutral-700/90 dark:bg-surface-elevatedDark/95 dark:shadow-[0_14px_38px_rgba(0,0,0,0.45)]"
        >
          <div class="flex flex-col items-center">
            <span class="font-mono text-[11px] font-semibold tracking-wide text-neutral-500 dark:text-neutral-400">
              {{ bubbleTag }}
            </span>
            <img
              v-if="YUU_POSES[bubblePose].showCardByDefault"
              :src="bubbleCardImageUrl"
              :alt="bubbleTag"
              class="my-1 h-20 w-20 object-contain drop-shadow-sm"
            />
            <p class="mt-1 text-xs font-medium leading-relaxed text-neutral-800 dark:text-neutral-100">
              {{ bubbleQuote }}
            </p>
          </div>
          <span
            class="absolute -bottom-1.5 left-1/2 h-3 w-3 -translate-x-1/2 rotate-45 border-b border-r border-neutral-200/90 bg-white dark:border-neutral-700/90 dark:bg-surface-elevatedDark"
          />
        </div>

        <div
          v-else-if="bubbleVisible && !petChatOpen && !wardrobeOpen && bubbleMode === 'text' && bubbleQuote"
          class="pointer-events-none absolute -top-2 left-1/2 z-10 max-w-[236px] -translate-x-1/2 -translate-y-full rounded-2xl border border-neutral-200/90 bg-white/95 px-3 py-1.5 text-center text-xs leading-relaxed text-neutral-800 shadow-lg backdrop-blur-md dark:border-neutral-700 dark:bg-surface-elevatedDark/95 dark:text-neutral-100"
        >
          {{ bubbleQuote }}
          <span
            class="absolute -bottom-1 left-1/2 h-2.5 w-2.5 -translate-x-1/2 rotate-45 border-b border-r border-neutral-200/90 bg-white dark:border-neutral-700/90 dark:bg-surface-elevatedDark"
          />
        </div>
      </Transition>

      <!-- Floating Sparkle / Heart / Wall-Impact Burst Particles -->
      <div class="pointer-events-none absolute inset-0 overflow-visible">
        <span
          v-for="sp in sparks"
          :key="sp.id"
          class="yuu-spark absolute"
          :style="{
            left: `${sp.x}%`,
            top: `${sp.y}%`,
            '--dx': `${sp.dx}px`,
            '--dy': `${sp.dy}px`,
          }"
        >
          <svg
            v-if="sp.kind === 'heart'"
            class="h-3.5 w-3.5 text-rose-400"
            viewBox="0 0 24 24"
            fill="currentColor"
          >
            <path d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z" />
          </svg>
          <svg
            v-else-if="sp.kind === 'impact'"
            class="h-4 w-4 text-neutral-800 dark:text-neutral-100"
            viewBox="0 0 24 24"
            fill="currentColor"
          >
            <polygon points="12 2 14.5 9.2 22 12 14.5 14.8 12 22 9.5 14.8 2 12 9.5 9.2" />
          </svg>
          <svg
            v-else
            class="h-3.5 w-3.5 text-neutral-700 dark:text-neutral-200"
            viewBox="0 0 24 24"
            fill="currentColor"
          >
            <path d="M12 2l2.2 7.8L22 12l-7.8 2.2L12 22l-2.2-7.8L2 12l7.8-2.2z" />
          </svg>
        </span>
      </div>

      <!-- Dynamic Ground Shadow -->
      <div
        :class="[
          'pointer-events-none absolute bottom-1.5 left-1/2 -translate-x-1/2 rounded-full bg-black/15 blur-[5px] transition-all duration-200 dark:bg-black/45',
          isFlying
            ? 'h-1.5 w-8 opacity-0'
            : isDragging
              ? 'h-2 w-12 opacity-35'
              : currentPose === 'sleep'
                ? 'h-3 w-3/4 opacity-80'
                : 'h-2.5 w-1/2 opacity-75',
        ]"
      />

      <!-- 60fps Canvas Stage -->
      <canvas
        ref="canvasRef"
        :class="[
          'block h-full w-full touch-none drop-shadow-[0_4px_12px_rgba(0,0,0,0.12)] dark:drop-shadow-[0_6px_16px_rgba(0,0,0,0.42)]',
          isDragging ? 'cursor-grabbing' : 'cursor-grab',
        ]"
        :style="{
          transform: motionTransform,
          transformOrigin: isFlying ? '50% 50%' : '50% 92%',
          filter: motionBlurPx > 0.05 ? `blur(${motionBlurPx.toFixed(2)}px)` : undefined,
          willChange: 'transform',
        }"
        title="左键摸头/唤醒 · 右键菜单 · 悬停按 T 聊天 / W 衣橱 / Z 睡觉 · 滚轮缩放"
        @pointerdown="handlePointerDown"
        @pointermove="handlePointerMoveLocal"
        @pointerup="handlePointerUp"
        @pointercancel="handlePointerUp"
      />
    </div>

    <!-- Direct Overhead Pet Chat Card (Minimalist, Clamped to Viewport, Zero DB Pollution) -->
    <Transition
      enter-active-class="transition duration-150 ease-out"
      enter-from-class="translate-y-1.5 scale-[0.98] opacity-0"
      enter-to-class="translate-y-0 scale-100 opacity-100"
      leave-active-class="transition duration-120 ease-in"
      leave-from-class="opacity-100"
      leave-to-class="translate-y-1 opacity-0"
    >
      <div
        v-if="petChatOpen && !minimized"
        data-yuu-chat
        class="fixed z-50 flex flex-col overflow-hidden rounded-2xl border border-neutral-200/95 bg-white/95 shadow-2xl backdrop-blur-md dark:border-neutral-700/95 dark:bg-surface-elevatedDark/95"
        :style="petChatStyle"
      >
        <!-- Compact Header -->
        <div class="flex items-center justify-between gap-2 border-b border-neutral-100 px-3 py-2 dark:border-neutral-700/80">
          <div class="flex min-w-0 items-center gap-2">
            <img
              :src="resolvePoseUrl(currentPose, activeOutfit)"
              alt="Yuu 酱"
              class="h-6 w-6 shrink-0 rounded-full bg-neutral-100 object-contain dark:bg-neutral-800"
            />
            <div class="min-w-0">
              <div class="flex items-center gap-1.5">
                <p class="truncate text-xs font-medium text-neutral-900 dark:text-neutral-100">
                  Yuu 酱
                </p>
                <span class="shrink-0 rounded-full border border-neutral-200 px-1.5 py-0.2 text-[9px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400">
                  {{ activePersona.name }}
                </span>
              </div>
              <p class="text-[10px] text-neutral-400 dark:text-neutral-500">
                {{ petChatSending ? '正在思考回复…' : '桌面闲聊 · 随聊随动' }}
              </p>
            </div>
          </div>

          <div class="flex shrink-0 items-center gap-1">
            <button
              type="button"
              class="rounded-md px-1.5 py-0.5 text-[10px] text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
              title="切换服装/头饰/语气"
              @click="openWardrobe('persona')"
            >
              衣橱
            </button>
            <button
              v-if="petChatMessages.length > 0"
              type="button"
              class="rounded-md px-1.5 py-0.5 text-[10px] text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
              title="清空本地闲聊记录"
              @click="clearPetChatHistory"
            >
              清空
            </button>
            <button
              type="button"
              class="inline-flex h-6 w-6 items-center justify-center rounded-md text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-900 dark:hover:bg-neutral-800 dark:hover:text-white"
              title="收起对话 (Esc)"
              @click="closePetChat"
            >
              <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                <line x1="18" y1="6" x2="6" y2="18" />
                <line x1="6" y1="6" x2="18" y2="18" />
              </svg>
            </button>
          </div>
        </div>

        <!-- Messages List -->
        <div
          ref="petChatScrollRef"
          class="flex max-h-[216px] min-h-[118px] flex-col gap-2 overflow-y-auto px-3 py-2.5 text-xs"
        >
          <div
            v-if="petChatMessages.length === 0"
            class="flex flex-1 flex-col items-center justify-center gap-2 py-3 text-center"
          >
            <p class="text-[11px] leading-relaxed text-neutral-500 dark:text-neutral-400">
              当前语气：{{ activePersona.name }} · {{ activePersona.description }}
            </p>
            <div class="flex flex-wrap justify-center gap-1.5">
              <button
                v-for="qp in petQuickPrompts"
                :key="qp"
                type="button"
                class="rounded-full border border-neutral-200 px-2.5 py-1 text-[10px] text-neutral-600 transition-colors hover:border-neutral-400 hover:text-neutral-900 dark:border-neutral-700 dark:text-neutral-300 dark:hover:border-neutral-500 dark:hover:text-white"
                @click="handleSendPetMessage(qp)"
              >
                {{ qp }}
              </button>
            </div>
          </div>

          <template v-else>
            <div
              v-for="msg in petChatMessages"
              :key="msg.id"
              :class="[
                'flex',
                msg.role === 'user' ? 'justify-end' : 'justify-start',
              ]"
            >
              <div
                :class="[
                  'max-w-[85%] whitespace-pre-wrap break-words rounded-2xl px-2.5 py-1.5 leading-relaxed',
                  msg.role === 'user'
                    ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
                    : 'border border-neutral-200/80 bg-surface-subtle text-neutral-800 dark:border-neutral-700/80 dark:bg-surface-dark dark:text-neutral-100',
                ]"
              >
                {{ msg.content }}
              </div>
            </div>

            <div v-if="petChatSending" class="flex justify-start">
              <div class="inline-flex items-center gap-1 rounded-2xl border border-neutral-200/80 bg-surface-subtle px-3 py-2 dark:border-neutral-700/80 dark:bg-surface-dark">
                <span class="h-1.5 w-1.5 animate-pulse rounded-full bg-neutral-400" />
                <span class="h-1.5 w-1.5 animate-pulse rounded-full bg-neutral-400 [animation-delay:150ms]" />
                <span class="h-1.5 w-1.5 animate-pulse rounded-full bg-neutral-400 [animation-delay:300ms]" />
              </div>
            </div>
          </template>
        </div>

        <!-- Inline Error Hint -->
        <p
          v-if="petChatError"
          class="border-t border-red-200/60 bg-red-50/70 px-3 py-1 text-[10px] text-red-600 dark:border-red-900/50 dark:bg-red-950/30 dark:text-red-400"
        >
          {{ petChatError }}
        </p>

        <!-- Input Bar -->
        <form
          class="flex items-center gap-1.5 border-t border-neutral-100 px-2.5 py-2 dark:border-neutral-700/80"
          @submit.prevent="handleSendPetMessage()"
        >
          <input
            ref="petChatInputRef"
            v-model="petChatDraft"
            type="text"
            maxlength="500"
            :disabled="petChatSending"
            placeholder="对 Yuu 酱说点什么..."
            class="min-w-0 flex-1 rounded-xl border border-neutral-200/90 bg-white px-2.5 py-1.5 text-xs text-neutral-900 placeholder-neutral-400 focus:border-neutral-400 focus:outline-none disabled:opacity-60 dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
          />
          <button
            type="submit"
            :disabled="petChatSending || !petChatDraft.trim()"
            class="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-xl bg-neutral-900 text-white transition-opacity hover:opacity-90 disabled:opacity-35 dark:bg-white dark:text-neutral-900"
            title="发送"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <line x1="22" y1="2" x2="11" y2="13" />
              <polygon points="22 2 15 22 11 13 2 9 22 2" />
            </svg>
          </button>
        </form>
      </div>
    </Transition>

    <!-- Minimalist Floating Wardrobe Popover (Outfit / Headwear / Persona) -->
    <Transition
      enter-active-class="transition duration-150 ease-out"
      enter-from-class="translate-y-1.5 scale-[0.98] opacity-0"
      enter-to-class="translate-y-0 scale-100 opacity-100"
      leave-active-class="transition duration-120 ease-in"
      leave-from-class="opacity-100"
      leave-to-class="translate-y-1 opacity-0"
    >
      <div
        v-if="wardrobeOpen && !minimized"
        data-yuu-wardrobe
        class="fixed z-50 flex flex-col overflow-hidden rounded-2xl border border-neutral-200/95 bg-white/95 shadow-2xl backdrop-blur-md dark:border-neutral-700/95 dark:bg-surface-elevatedDark/95"
        :style="petChatStyle"
      >
        <!-- Header -->
        <div class="flex items-center justify-between gap-2 border-b border-neutral-100 px-3 py-2 dark:border-neutral-700/80">
          <div class="min-w-0">
            <p class="truncate text-xs font-medium text-neutral-900 dark:text-neutral-100">
              Yuu 酱换装衣橱
            </p>
            <p class="truncate text-[10px] text-neutral-400 dark:text-neutral-500">
              {{ activeOutfit.name }} · {{ activePersona.name }}
            </p>
          </div>
          <button
            type="button"
            class="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-md text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-900 dark:hover:bg-neutral-800 dark:hover:text-white"
            title="收起衣橱 (Esc)"
            @click="closeWardrobe"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <line x1="18" y1="6" x2="6" y2="18" />
              <line x1="6" y1="6" x2="18" y2="18" />
            </svg>
          </button>
        </div>

        <!-- 3-Tab Switcher -->
        <div class="grid grid-cols-3 gap-1 border-b border-neutral-100 bg-neutral-50/70 p-1.5 dark:border-neutral-700/80 dark:bg-neutral-900/40">
          <button
            v-for="tab in ([
              { key: 'outfit', label: '服装', count: YUU_OUTFITS.length },
              { key: 'headwear', label: '头饰', count: YUU_HEADWEARS.length },
              { key: 'persona', label: '语气', count: YUU_PERSONA_LIST.length },
            ] as const)"
            :key="tab.key"
            type="button"
            :data-wardrobe-tab="tab.key"
            :class="[
              'flex items-center justify-center gap-1 rounded-xl py-1.5 text-[11px] font-medium transition-colors',
              wardrobeTab === tab.key
                ? 'bg-neutral-900 text-white shadow-sm dark:bg-white dark:text-neutral-900'
                : 'text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white',
            ]"
            @click="wardrobeTab = tab.key"
          >
            <span>{{ tab.label }}</span>
            <span class="font-mono text-[9px] opacity-70">{{ tab.count }}</span>
          </button>
        </div>

        <!-- Tab Body -->
        <div class="max-h-[252px] overflow-y-auto p-2.5">
          <!-- Tab 1: Outfits -->
          <div v-if="wardrobeTab === 'outfit'" class="space-y-1.5">
            <button
              v-for="outfit in YUU_OUTFITS"
              :key="outfit.id"
              type="button"
              :data-outfit-id="outfit.id"
              :class="[
                'flex w-full items-center gap-2.5 rounded-xl border p-2 text-left transition-all',
                petStore.outfitId === outfit.id
                  ? 'border-neutral-900 bg-neutral-900/5 ring-1 ring-neutral-900/15 dark:border-white dark:bg-white/10 dark:ring-white/20'
                  : 'border-neutral-200/80 hover:border-neutral-400 dark:border-neutral-700/80 dark:hover:border-neutral-500',
              ]"
              @click="handleSelectOutfit(outfit.id)"
            >
              <img
                :src="resolvePoseUrl('idle', outfit)"
                :alt="outfit.name"
                class="h-12 w-12 shrink-0 rounded-lg bg-neutral-100/80 object-contain p-0.5 dark:bg-neutral-800/80"
              />
              <div class="min-w-0 flex-1">
                <div class="flex items-center gap-1.5">
                  <span class="truncate text-xs font-medium text-neutral-900 dark:text-neutral-100">
                    {{ outfit.name }}
                  </span>
                  <span class="shrink-0 rounded-full border border-neutral-200 px-1.5 py-0.2 text-[9px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400">
                    {{ outfit.tag }}
                  </span>
                </div>
                <p class="mt-0.5 line-clamp-1 text-[10px] text-neutral-500 dark:text-neutral-400">
                  {{ outfit.description }}
                </p>
              </div>
              <span
                v-if="petStore.outfitId === outfit.id"
                class="h-2 w-2 shrink-0 rounded-full bg-neutral-900 dark:bg-white"
              />
            </button>
          </div>

          <!-- Tab 2: Headwear & Hair Accessories -->
          <div v-else-if="wardrobeTab === 'headwear'" class="grid grid-cols-2 gap-1.5">
            <button
              v-for="hw in YUU_HEADWEARS"
              :key="hw.id"
              type="button"
              :data-headwear-id="hw.id"
              :class="[
                'flex flex-col rounded-xl border p-2 text-left transition-all',
                petStore.headwearId === hw.id
                  ? 'border-neutral-900 bg-neutral-900 text-white dark:border-white dark:bg-white dark:text-neutral-900'
                  : 'border-neutral-200/80 text-neutral-800 hover:border-neutral-400 dark:border-neutral-700/80 dark:text-neutral-100 dark:hover:border-neutral-500',
              ]"
              @click="handleSelectHeadwear(hw.id)"
            >
              <div class="flex items-center justify-between gap-1">
                <span class="truncate text-[11px] font-medium">{{ hw.name }}</span>
                <span
                  :class="[
                    'shrink-0 rounded-full px-1.5 py-0.2 text-[9px]',
                    petStore.headwearId === hw.id
                      ? 'bg-white/20 text-white dark:bg-neutral-900/15 dark:text-neutral-900'
                      : 'bg-neutral-100 text-neutral-500 dark:bg-neutral-800 dark:text-neutral-400',
                  ]"
                >
                  {{ hw.tag }}
                </span>
              </div>
              <p
                :class="[
                  'mt-1 line-clamp-2 text-[10px] leading-snug',
                  petStore.headwearId === hw.id
                    ? 'text-white/75 dark:text-neutral-700'
                    : 'text-neutral-400 dark:text-neutral-500',
                ]"
              >
                {{
                  hw.id === 'twintails' && petStore.outfitId === 'academy_sailor'
                    ? '水手服自带双马尾，佩戴将叠加星夜发饰蝴蝶结'
                    : hw.description
                }}
              </p>
            </button>
          </div>

          <!-- Tab 3: Personality Personas -->
          <div v-else class="space-y-1.5">
            <button
              v-for="p in YUU_PERSONA_LIST"
              :key="p.id"
              type="button"
              :data-persona-id="p.id"
              :class="[
                'flex w-full flex-col rounded-xl border p-2.5 text-left transition-all',
                petStore.personaId === p.id
                  ? 'border-neutral-900 bg-neutral-900/5 ring-1 ring-neutral-900/15 dark:border-white dark:bg-white/10 dark:ring-white/20'
                  : 'border-neutral-200/80 hover:border-neutral-400 dark:border-neutral-700/80 dark:hover:border-neutral-500',
              ]"
              @click="handleSelectPersona(p.id)"
            >
              <div class="flex items-center justify-between gap-2">
                <div class="flex items-center gap-1.5">
                  <span class="text-xs font-medium text-neutral-900 dark:text-neutral-100">
                    {{ p.name }}
                  </span>
                  <span class="rounded-full border border-neutral-200 px-1.5 py-0.2 text-[9px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400">
                    {{ p.tag }}
                  </span>
                </div>
                <span
                  v-if="petStore.personaId === p.id"
                  class="h-2 w-2 shrink-0 rounded-full bg-neutral-900 dark:bg-white"
                />
              </div>
              <p class="mt-0.5 text-[10px] text-neutral-500 dark:text-neutral-400">
                {{ p.description }}
              </p>
              <p class="mt-1 line-clamp-1 font-mono text-[10px] text-neutral-400 dark:text-neutral-500">
                「{{ p.poseQuotes.idle?.[0] }}」
              </p>
            </button>
          </div>
        </div>

        <!-- Live Fitting Reaction Line -->
        <div
          v-if="wardrobeReaction"
          class="border-t border-neutral-100 bg-neutral-50/70 px-3 py-1.5 text-[10px] leading-relaxed text-neutral-500 dark:border-neutral-700/80 dark:bg-neutral-900/40 dark:text-neutral-400"
        >
          「{{ wardrobeReaction }}」
        </div>
      </div>
    </Transition>

    <!-- Collapsed Right-Click Menu (dsh-pet Inspired) -->
    <div
      v-if="contextMenu"
      data-yuu-menu
      class="fixed z-50 w-[190px] rounded-2xl border border-neutral-200 bg-white/95 p-1.5 shadow-2xl backdrop-blur-md dark:border-neutral-700 dark:bg-surface-elevatedDark/95"
      :style="{ left: `${contextMenu.x}px`, top: `${contextMenu.y}px` }"
      @contextmenu.prevent
    >
      <!-- Row 1: Direct Pet Chat -->
      <button
        type="button"
        class="flex w-full items-center justify-between gap-2 rounded-xl px-2.5 py-2 text-left text-xs text-neutral-800 transition-colors hover:bg-neutral-100 dark:text-neutral-100 dark:hover:bg-neutral-800"
        @mouseenter="activeSubmenu = null"
        @click="openPetChat"
      >
        <span class="flex items-center gap-2">
          <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
          </svg>
          <span>和 Yuu 酱聊天</span>
        </span>
        <kbd class="font-mono text-[10px] text-neutral-400">T</kbd>
      </button>

      <!-- Row 2: Collapsed Actions Flyout Submenu -->
      <div
        class="relative"
        @mouseenter="activeSubmenu = 'actions'"
      >
        <button
          type="button"
          :class="[
            'flex w-full items-center justify-between gap-2 rounded-xl px-2.5 py-2 text-left text-xs transition-colors',
            activeSubmenu === 'actions'
              ? 'bg-neutral-100 text-neutral-950 dark:bg-neutral-800 dark:text-white'
              : 'text-neutral-800 hover:bg-neutral-100 dark:text-neutral-100 dark:hover:bg-neutral-800',
          ]"
          @click.stop="activeSubmenu = 'actions'"
        >
          <span class="flex items-center gap-2">
            <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 2l2.4 7.2L22 12l-7.6 2.8L12 22l-2.4-7.2L2 12l7.6-2.8z" />
            </svg>
            <span>动作</span>
          </span>
          <svg class="h-3 w-3 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <polyline points="9 18 15 12 9 6" />
          </svg>
        </button>

        <!-- Actions Submenu Panel -->
        <div
          v-if="activeSubmenu === 'actions'"
          :class="[
            'absolute z-50 w-[218px] rounded-2xl border border-neutral-200 bg-white/95 p-2 shadow-2xl backdrop-blur-md dark:border-neutral-700 dark:bg-surface-elevatedDark/95',
            submenuOpensLeft ? 'right-full mr-1.5' : 'left-full ml-1.5',
            submenuAlignBottom ? 'bottom-0' : 'top-0',
          ]"
        >
          <p class="mb-1.5 px-1 text-[10px] font-medium text-neutral-400 dark:text-neutral-500">
            {{ activeOutfit.hasTransitionSprites ? '主姿态（自动衔接前摇）' : `${activeOutfit.name} · 已绘姿态` }}
          </p>
          <div class="grid grid-cols-2 gap-1">
            <button
              v-for="poseKey in YUU_ACTION_ORDER"
              :key="poseKey"
              type="button"
              :disabled="!isOutfitPoseAvailable(poseKey, activeOutfit)"
              :title="
                isOutfitPoseAvailable(poseKey, activeOutfit)
                  ? YUU_POSES[poseKey].label
                  : '当前服装该动作原画待补绘，切回「银白星夜女仆」可体验全套 12 动作'
              "
              :class="[
                'flex items-center justify-between gap-1 truncate rounded-lg border px-2 py-1.5 text-left text-[11px] transition-colors',
                !isOutfitPoseAvailable(poseKey, activeOutfit)
                  ? 'cursor-not-allowed border-neutral-200/40 text-neutral-400 opacity-45 dark:border-neutral-800 dark:text-neutral-500'
                  : currentPose === poseKey
                    ? 'border-neutral-900 bg-neutral-900 font-medium text-white dark:border-white dark:bg-white dark:text-neutral-900'
                    : 'border-neutral-200/80 text-neutral-700 hover:bg-neutral-100 dark:border-neutral-700/80 dark:text-neutral-200 dark:hover:bg-neutral-800',
              ]"
              @click="triggerAction(poseKey, { sticky: poseKey === 'sleep' || poseKey === 'idle' })"
            >
              <span class="truncate">{{ YUU_POSES[poseKey].label }}</span>
              <span
                v-if="!isOutfitPoseAvailable(poseKey, activeOutfit)"
                class="shrink-0 text-[9px] opacity-80"
              >
                待补
              </span>
            </button>
          </div>

          <template v-if="activeOutfit.hasTransitionSprites">
            <p class="mb-1 mt-2 px-1 text-[10px] font-medium text-neutral-400 dark:text-neutral-500">
              小动作
            </p>
            <div class="grid grid-cols-2 gap-1">
              <button
                v-for="tKey in YUU_TRANSITION_ORDER"
                :key="tKey"
                type="button"
                :class="[
                  'truncate rounded-lg border px-2 py-1 text-left text-[10px] transition-colors',
                  currentPose === tKey
                    ? 'border-neutral-900 bg-neutral-900 font-medium text-white dark:border-white dark:bg-white dark:text-neutral-900'
                    : 'border-neutral-200/60 text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:border-neutral-700/60 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white',
                ]"
                @click="triggerAction(tKey)"
              >
                {{ YUU_POSES[tKey].label }}
              </button>
            </div>
          </template>
          <p
            v-else
            class="mt-2 rounded-lg bg-neutral-100/80 px-2 py-1.5 text-[10px] leading-snug text-neutral-500 dark:bg-neutral-800/70 dark:text-neutral-400"
          >
            该服装已精绘 {{ activeOutfit.availableSprites.length }} 组纯手绘姿态；其余动作待补绘，原配女仆支持全套 12 动作。
          </p>

          <button
            type="button"
            class="mt-2 w-full rounded-lg border border-dashed border-neutral-300 px-2 py-1.5 text-center text-[11px] text-neutral-600 transition-colors hover:border-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:border-neutral-600 dark:text-neutral-300 dark:hover:bg-neutral-800 dark:hover:text-white"
            @click="launchRandomFling"
          >
            弹射扔出去
          </button>
        </div>
      </div>

      <!-- Row 2.5: Wardrobe (Outfits / Headwear / Persona) -->
      <button
        type="button"
        data-yuu-open-wardrobe
        class="flex w-full items-center justify-between gap-2 rounded-xl px-2.5 py-2 text-left text-xs text-neutral-800 transition-colors hover:bg-neutral-100 dark:text-neutral-100 dark:hover:bg-neutral-800"
        @mouseenter="activeSubmenu = null"
        @click="openWardrobe()"
      >
        <span class="flex items-center gap-2">
          <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 4a2 2 0 1 1 2 2c0 1.2-2 1.8-2 3" />
            <path d="M3.6 16.5L12 10l8.4 6.5A1.5 1.5 0 0 1 19.5 19h-15a1.5 1.5 0 0 1-.9-2.5z" />
          </svg>
          <span>换装衣橱</span>
        </span>
        <kbd class="font-mono text-[10px] text-neutral-400">W</kbd>
      </button>

      <!-- Row 3: Smart Sleep / Wake Toggle -->
      <button
        type="button"
        class="flex w-full items-center justify-between gap-2 rounded-xl px-2.5 py-2 text-left text-xs text-neutral-800 transition-colors hover:bg-neutral-100 dark:text-neutral-100 dark:hover:bg-neutral-800"
        @mouseenter="activeSubmenu = null"
        @click="toggleSleep"
      >
        <span class="flex items-center gap-2">
          <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z" />
          </svg>
          <span>{{ currentPose === 'sleep' ? '叫醒起来' : '去睡觉' }}</span>
        </span>
        <kbd class="font-mono text-[10px] text-neutral-400">Z</kbd>
      </button>

      <!-- Row 4: Spontaneous Mumble -->
      <button
        type="button"
        class="flex w-full items-center gap-2 rounded-xl px-2.5 py-2 text-left text-xs text-neutral-800 transition-colors hover:bg-neutral-100 dark:text-neutral-100 dark:hover:bg-neutral-800"
        @mouseenter="activeSubmenu = null"
        @click="triggerSpontaneousMumble"
      >
        <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="12" cy="12" r="9" />
          <path d="M8 14s1.5 2 4 2 4-2 4-2" />
          <line x1="9" y1="9" x2="9.01" y2="9" />
          <line x1="15" y1="9" x2="15.01" y2="9" />
        </svg>
        <span>碎碎念一句</span>
      </button>

      <!-- Row 5: Collapsed Settings Flyout Submenu -->
      <div
        class="relative"
        @mouseenter="activeSubmenu = 'settings'"
      >
        <button
          type="button"
          :class="[
            'flex w-full items-center justify-between gap-2 rounded-xl px-2.5 py-2 text-left text-xs transition-colors',
            activeSubmenu === 'settings'
              ? 'bg-neutral-100 text-neutral-950 dark:bg-neutral-800 dark:text-white'
              : 'text-neutral-800 hover:bg-neutral-100 dark:text-neutral-100 dark:hover:bg-neutral-800',
          ]"
          @click.stop="activeSubmenu = 'settings'"
        >
          <span class="flex items-center gap-2">
            <svg class="h-3.5 w-3.5 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
              <line x1="4" y1="21" x2="4" y2="14" />
              <line x1="4" y1="10" x2="4" y2="3" />
              <line x1="12" y1="21" x2="12" y2="12" />
              <line x1="12" y1="8" x2="12" y2="3" />
              <line x1="20" y1="21" x2="20" y2="16" />
              <line x1="20" y1="12" x2="20" y2="3" />
              <line x1="1" y1="14" x2="7" y2="14" />
              <line x1="9" y1="8" x2="15" y2="8" />
              <line x1="17" y1="16" x2="23" y2="16" />
            </svg>
            <span>设置</span>
          </span>
          <svg class="h-3 w-3 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <polyline points="9 18 15 12 9 6" />
          </svg>
        </button>

        <!-- Settings Submenu Panel -->
        <div
          v-if="activeSubmenu === 'settings'"
          :class="[
            'absolute z-50 w-[212px] rounded-2xl border border-neutral-200 bg-white/95 p-2.5 shadow-2xl backdrop-blur-md dark:border-neutral-700 dark:bg-surface-elevatedDark/95',
            submenuOpensLeft ? 'right-full mr-1.5' : 'left-full ml-1.5',
            submenuAlignBottom ? 'bottom-0' : 'top-0',
          ]"
        >
          <div>
            <p class="mb-1.5 text-[10px] font-medium text-neutral-400 dark:text-neutral-500">
              气泡样式
            </p>
            <div class="grid grid-cols-3 gap-1">
              <button
                v-for="m in ([
                  { k: 'card', l: '卡片' },
                  { k: 'text', l: '文字' },
                  { k: 'off', l: '关闭' },
                ] as const)"
                :key="m.k"
                type="button"
                :class="[
                  'rounded-lg py-1 text-center text-[11px] transition-colors',
                  bubbleMode === m.k
                    ? 'bg-neutral-900 font-medium text-white dark:bg-white dark:text-neutral-900'
                    : 'border border-neutral-200/80 text-neutral-600 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800',
                ]"
                @click="setBubbleMode(m.k)"
              >
                {{ m.l }}
              </button>
            </div>
          </div>

          <div class="mt-2.5">
            <div class="mb-1.5 flex items-center justify-between text-[10px] text-neutral-400 dark:text-neutral-500">
              <span>宠物大小</span>
              <span class="font-mono">{{ sizePx }}px</span>
            </div>
            <div class="grid grid-cols-3 gap-1">
              <button
                v-for="sz in ([
                  { px: 138, l: '小' },
                  { px: 168, l: '中' },
                  { px: 216, l: '大' },
                ] as const)"
                :key="sz.l"
                type="button"
                :class="[
                  'rounded-lg py-1 text-center text-[11px] transition-colors',
                  Math.abs(sizePx - sz.px) <= 14
                    ? 'bg-neutral-900 font-medium text-white dark:bg-white dark:text-neutral-900'
                    : 'border border-neutral-200/80 text-neutral-600 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800',
                ]"
                @click="setSizePx(sz.px)"
              >
                {{ sz.l }}
              </button>
            </div>
          </div>

          <div class="mt-2.5 space-y-1 border-t border-neutral-100 pt-2 dark:border-neutral-700/80">
            <button
              type="button"
              class="flex w-full items-center justify-between rounded-lg px-2 py-1.5 text-left text-[11px] text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800"
              @click="resetToBottomRight(); closeContextMenu()"
            >
              <span>复位右下角</span>
            </button>
            <button
              v-if="props.allowHide"
              type="button"
              class="flex w-full items-center justify-between rounded-lg px-2 py-1.5 text-left text-[11px] text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
              @click="handleHidePet"
            >
              <span>隐藏桌面宠物</span>
            </button>
          </div>
        </div>
      </div>

      <div class="my-1 border-t border-neutral-100 dark:border-neutral-700/80" />

      <!-- Row 6: Seal into Y-Sparklence -->
      <button
        type="button"
        class="flex w-full items-center gap-2 rounded-xl px-2.5 py-2 text-left text-xs text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-white"
        @mouseenter="activeSubmenu = null"
        @click="handleMinimize"
      >
        <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <path d="M5 4l7 9 7-9" />
          <line x1="12" y1="13" x2="12" y2="21" />
        </svg>
        <span>收起为 Y 变身器</span>
      </button>
    </div>
  </Teleport>
</template>

<style scoped>
@keyframes yuu-spark-float {
  0% {
    opacity: 0;
    transform: translate(-50%, -50%) scale(0.5);
  }
  20% {
    opacity: 1;
  }
  100% {
    opacity: 0;
    transform: translate(calc(-50% + var(--dx)), calc(-50% + var(--dy))) scale(1.15);
  }
}

.yuu-spark {
  animation: yuu-spark-float 0.8s cubic-bezier(0.22, 1, 0.36, 1) forwards;
}

@keyframes yuu-emerge-ring {
  0% {
    transform: translate(-50%, -50%) scale(0.35);
    opacity: 0.95;
  }
  100% {
    transform: translate(-50%, -50%) scale(1.95);
    opacity: 0;
  }
}

.yuu-emerge-halo {
  background: radial-gradient(circle, rgba(255, 255, 255, 0.88) 0%, rgba(224, 242, 254, 0.45) 45%, transparent 72%);
  border: 1.5px solid rgba(255, 255, 255, 0.8);
  animation: yuu-emerge-ring 0.65s cubic-bezier(0.16, 1, 0.3, 1) forwards;
}
</style>
