<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useSnowStore } from '@/stores/snow'
import { useThemeStore } from '@/stores/theme'

const route = useRoute()
const themeStore = useThemeStore()
const snowStore = useSnowStore()

const canvasRef = ref<HTMLCanvasElement | null>(null)

interface Snowflake {
  x: number
  y: number
  vx: number
  vy: number
  r: number
  depth: 0 | 1 | 2
  alpha: number
  swayPhase: number
  swayFreq: number
  swayAmp: number
  rot: number
  rotSpeed: number
  crystal: boolean
  iceTint: boolean
}

interface SweepPuff {
  x: number
  y: number
  vx: number
  vy: number
  r: number
  alpha: number
  life: number
  maxLife: number
  iceTint: boolean
}

type LedgeKind = 'composer' | 'card' | 'sidebar' | 'floor'

interface PetSnowPerch {
  /** Normalized horizontal offset across headband curve (-1 .. +1) */
  u: number
  /** Slight vertical scatter relative to the curved headband line */
  dy: number
  r: number
  crystal: boolean
  rot: number
  iceTint: boolean
  alpha: number
}

interface PetSnowTarget {
  left: number
  top: number
  width: number
  height: number
  sleeping: boolean
}

interface SnowLedge {
  id: string
  kind: LedgeKind
  left: number
  right: number
  y: number
  maxHeight: number
  growthRate: number
  bins: Float32Array
  /** Per-bin subtle static seed for natural scalloped overhang & sparkles */
  seeds: Float32Array
  prevLeft: number
  prevY: number
  hasMoved: boolean
  sleeping?: boolean
}

const BIN_WIDTH = 4

let rafId: number | null = null
let lastTs = 0
let simTime = 0
let viewW = 1280
let viewH = 760
let reducedMotion = false
let pageHidden = false

const flakes: Snowflake[] = []
const puffs: SweepPuff[] = []
const ledges = new Map<string, SnowLedge>()
const petPerches: PetSnowPerch[] = []
let petTarget: PetSnowTarget | null = null
let petPrevX = -9999
let petPrevY = -9999
const elementIdMap = new WeakMap<Element, string>()
let nextElId = 1
let lastSyncTs = 0

// Pointer tracking for wind swirl & interactive snow sweeping
let ptrX = -9999
let ptrY = -9999
let ptrPrevX = -9999
let ptrPrevY = -9999
let ptrVx = 0
let ptrVy = 0
let ptrActiveTs = 0

const clamp = (v: number, lo: number, hi: number): number => Math.min(hi, Math.max(lo, v))

const getElementLedgeId = (el: Element): string => {
  let id = elementIdMap.get(el)
  if (!id) {
    id = `ledge_${nextElId++}`
    elementIdMap.set(el, id)
  }
  return id
}

const desiredFlakeCount = (): number => {
  if (reducedMotion) return 24
  const base = clamp(Math.round((viewW * viewH) / 14000), 50, 94)
  return route.name === 'map' ? Math.round(base * 0.58) : base
}

const createFlake = (randomY: boolean): Snowflake => {
  const roll = Math.random()
  const depth: 0 | 1 | 2 = roll < 0.42 ? 0 : roll < 0.82 ? 1 : 2
  const crystal = depth === 2 && Math.random() < 0.72
  const r =
    depth === 0
      ? 0.95 + Math.random() * 0.65
      : depth === 1
        ? 1.5 + Math.random() * 1.0
        : crystal
          ? 3.2 + Math.random() * 1.6
          : 2.2 + Math.random() * 1.0
  const vy =
    depth === 0
      ? 18 + Math.random() * 14
      : depth === 1
        ? 32 + Math.random() * 20
        : 45 + Math.random() * 22
  const alpha =
    depth === 0
      ? 0.36 + Math.random() * 0.24
      : depth === 1
        ? 0.64 + Math.random() * 0.26
        : 0.84 + Math.random() * 0.16

  return {
    x: Math.random() * viewW,
    y: randomY ? Math.random() * viewH : -8 - Math.random() * 36,
    vx: (Math.random() - 0.5) * 10,
    vy,
    r,
    depth,
    alpha,
    swayPhase: Math.random() * Math.PI * 2,
    swayFreq: 0.55 + Math.random() * 0.9,
    swayAmp: 8 + depth * 5 + Math.random() * 8,
    rot: Math.random() * Math.PI * 2,
    rotSpeed: (Math.random() < 0.5 ? -1 : 1) * (0.45 + Math.random() * 0.95),
    crystal,
    iceTint: Math.random() < 0.28,
  }
}

const syncFlakePool = (): void => {
  const target = desiredFlakeCount()
  while (flakes.length < target) {
    flakes.push(createFlake(true))
  }
  if (flakes.length > target) {
    flakes.length = target
  }
}

const makeSeeds = (count: number): Float32Array => {
  const arr = new Float32Array(count)
  for (let i = 0; i < count; i++) {
    arr[i] = Math.random()
  }
  return arr
}

const resizeBinsPreservingSnow = (oldBins: Float32Array, nextCount: number): Float32Array => {
  if (oldBins.length === nextCount) return oldBins
  const next = new Float32Array(nextCount)
  if (oldBins.length === 0 || nextCount === 0) return next
  const ratio = (oldBins.length - 1) / Math.max(1, nextCount - 1)
  for (let i = 0; i < nextCount; i++) {
    const srcIdx = Math.min(oldBins.length - 1, Math.round(i * ratio))
    next[i] = oldBins[srcIdx] ?? 0
  }
  return next
}

const spawnPuffs = (
  x: number,
  y: number,
  baseVx: number,
  baseVy: number,
  count: number
): void => {
  for (let i = 0; i < count; i++) {
    if (puffs.length >= 170) {
      puffs.shift()
    }
    const maxLife = 0.45 + Math.random() * 0.55
    puffs.push({
      x: x + (Math.random() - 0.5) * 16,
      y: y + (Math.random() - 0.5) * 6,
      vx: baseVx + (Math.random() - 0.5) * 125,
      vy: baseVy - 28 - Math.random() * 95,
      r: 1.3 + Math.random() * 2.2,
      alpha: 0.85 + Math.random() * 0.15,
      life: maxLife,
      maxLife,
      iceTint: Math.random() < 0.35,
    })
  }
}

const upsertLedge = (
  id: string,
  kind: LedgeKind,
  left: number,
  right: number,
  y: number,
  maxHeight: number,
  growthRate: number,
  sleeping = false
): void => {
  const width = Math.max(0, right - left)
  if (width < 28 || y < 14 || y > viewH + 8) return
  const binCount = Math.max(8, Math.ceil(width / BIN_WIDTH))
  const existing = ledges.get(id)
  if (existing) {
    const dx = left - existing.left
    const dy = y - existing.y
    const jumpDist = Math.hypot(dx, dy)
    existing.kind = kind
    existing.left = left
    existing.right = right
    existing.y = y
    existing.maxHeight = maxHeight
    existing.growthRate = growthRate
    existing.sleeping = sleeping
    if (existing.bins.length !== binCount) {
      existing.bins = resizeBinsPreservingSnow(existing.bins, binCount)
      existing.seeds = makeSeeds(binCount)
    }
    if (jumpDist > 14) {
      const shedFactor = jumpDist > 42 ? 0.25 : 0.65
      let shedSum = 0
      for (let i = 0; i < existing.bins.length; i++) {
        const cur = existing.bins[i] ?? 0
        shedSum += cur * (1 - shedFactor)
        existing.bins[i] = cur * shedFactor
      }
      if (shedSum > 2.5) {
        spawnPuffs((left + right) * 0.5, y, dx * 2.2, dy * 1.4 - 30, Math.min(8, Math.ceil(shedSum * 0.5)))
      }
    }
    existing.prevLeft = left
    existing.prevY = y
    existing.hasMoved = true
  } else {
    ledges.set(id, {
      id,
      kind,
      left,
      right,
      y,
      maxHeight,
      growthRate,
      bins: new Float32Array(binCount),
      seeds: makeSeeds(binCount),
      prevLeft: left,
      prevY: y,
      hasMoved: true,
      sleeping,
    })
  }
}

const syncLedgesFromDom = (): void => {
  for (const ledge of ledges.values()) {
    ledge.hasMoved = false
  }

  // 1. Marked UI ledges (composer top, image prompt card, extension cards, left sidebar shelves, etc.)
  const els = document.querySelectorAll('[data-snow-ledge]')
  els.forEach((el) => {
    const rect = el.getBoundingClientRect()
    if (rect.width < 44 || rect.height < 14) return
    if (rect.top < 18 || rect.top > viewH - 22) return
    if (rect.right <= 0 || rect.left >= viewW) return
    const typeAttr = el.getAttribute('data-snow-ledge')
    const isComposer = typeAttr === 'composer'
    const isSidebar =
      typeAttr === 'sidebar-pill' ||
      typeAttr === 'sidebar-input' ||
      typeAttr === 'sidebar-divider'
    const inset = isComposer ? 20 : typeAttr === 'sidebar-divider' ? 8 : isSidebar ? 10 : 14
    const left = Math.max(4, rect.left + inset)
    const right = Math.min(viewW - 4, rect.right - inset)
    if (right - left < 28) return
    upsertLedge(
      getElementLedgeId(el),
      isComposer ? 'composer' : isSidebar ? 'sidebar' : 'card',
      left,
      right,
      rect.top + 0.5,
      isComposer ? 11 : isSidebar ? 5.5 : 8,
      0
    )
  })

  // 2. Yuu-chan Curved Headband Snow Perch Target (Natural Curved Hair Silhouette — Zero Flat Bar!)
  const petEl = document.querySelector('[data-yuu-pet-stage]')
  if (petEl) {
    const isFlying = petEl.getAttribute('data-yuu-flying') === 'true'
    const isDragging = petEl.getAttribute('data-yuu-dragging') === 'true'
    const isSleeping = petEl.getAttribute('data-yuu-sleeping') === 'true'
    const rect = petEl.getBoundingClientRect()
    if (!isFlying && !isDragging && rect.width >= 80 && rect.top >= 4 && rect.bottom <= viewH + 20) {
      if (petPrevX > -9000) {
        const moveDist = Math.hypot(rect.left - petPrevX, rect.top - petPrevY)
        if (moveDist > 16 && petPerches.length > 0) {
          // Moving Yuu-chan shakes perched snowflakes naturally into the air
          const cx = rect.left + rect.width * 0.5
          const cy = rect.top + rect.height * (isSleeping ? 0.62 : 0.2)
          spawnPuffs(cx, cy, (rect.left - petPrevX) * 2, -40, Math.min(8, petPerches.length))
          petPerches.length = 0
        }
      }
      petPrevX = rect.left
      petPrevY = rect.top
      petTarget = {
        left: rect.left,
        top: rect.top,
        width: rect.width,
        height: rect.height,
        sleeping: isSleeping,
      }
    } else {
      if (petPerches.length > 0 && petTarget) {
        spawnPuffs(
          petTarget.left + petTarget.width * 0.5,
          petTarget.top + petTarget.height * 0.2,
          0,
          -55,
          Math.min(8, petPerches.length)
        )
        petPerches.length = 0
      }
      petTarget = null
    }
  } else {
    petPerches.length = 0
    petTarget = null
  }

  // 3. Full-Width Viewport Bottom Floor Snowbank (Covers Both Left Sidebar & Main Content Seamlessly!)
  upsertLedge(
    'floor',
    'floor',
    4,
    viewW - 4,
    viewH,
    route.name === 'map' ? 8 : 12,
    0
  )

  for (const [id, ledge] of ledges.entries()) {
    if (!ledge.hasMoved) {
      ledges.delete(id)
    }
  }
}

const depositSnow = (ledge: SnowLedge, x: number, amount: number): void => {
  const bins = ledge.bins
  if (bins.length === 0) return
  const idx = Math.floor((x - ledge.left) / BIN_WIDTH)
  if (idx < 0 || idx >= bins.length) return

  // Pure flake-impact rounded snow-pillow deposition (builds authentic patchy clumps -> organic rolling mounds!)
  const radiusBins = 4
  for (let k = -radiusBins; k <= radiusBins; k++) {
    const j = idx + k
    if (j >= 0 && j < bins.length) {
      const u = k / (radiusBins + 0.4)
      const dome = Math.max(0, Math.cos(u * Math.PI * 0.5))
      const weight = dome * dome
      const edgeFade = Math.min(1, (j + 1) / 3.8, (bins.length - j) / 3.8)
      const cap = ledge.maxHeight * edgeFade
      bins[j] = Math.min(cap, (bins[j] ?? 0) + amount * weight * edgeFade)
    }
  }
}

const sweepLedgesAtPointer = (mx: number, my: number, vx: number, vy: number): void => {
  const speed = Math.hypot(vx, vy)
  if (speed < 28) return

  // Tight physical contact brush radius so snow only sweeps away when the cursor actually touches the drift
  const brushRadius = clamp(9 + speed * 0.004, 9, 14)
  const strength = clamp(0.65 + speed * 0.0022, 0.65, 3.0)

  for (const ledge of ledges.values()) {
    if (mx < ledge.left - brushRadius || mx > ledge.right + brushRadius) continue
    const verticalWindowTop = ledge.y - ledge.maxHeight - brushRadius
    const verticalWindowBottom = ledge.y + 2 + brushRadius
    if (my < verticalWindowTop || my > verticalWindowBottom) continue

    const bins = ledge.bins
    let totalSwept = 0
    const startIdx = Math.max(0, Math.floor((mx - brushRadius - ledge.left) / BIN_WIDTH))
    const endIdx = Math.min(bins.length - 1, Math.ceil((mx + brushRadius - ledge.left) / BIN_WIDTH))
    const snowBottom = ledge.y + (ledge.kind === 'floor' ? 2 : 1.5)

    for (let i = startIdx; i <= endIdx; i++) {
      const cur = bins[i] ?? 0
      if (cur <= 0.08) continue
      const bx = ledge.left + (i + 0.5) * BIN_WIDTH
      const snowTop = ledge.y - cur
      // Exact 2D distance from cursor tip to this bin's vertical snow column [snowTop, snowBottom]
      const dy = my < snowTop ? snowTop - my : my > snowBottom ? my - snowBottom : 0
      const dist2D = Math.hypot(bx - mx, dy)
      if (dist2D >= brushRadius) continue

      const falloff = Math.cos((dist2D / brushRadius) * (Math.PI * 0.5))
      const removed = Math.min(cur, strength * falloff * 2.4)
      bins[i] = Math.max(0, cur - removed)
      totalSwept += removed
    }

    if (totalSwept > 0.3) {
      const puffCount = clamp(Math.ceil(totalSwept * 1.15), 2, 8)
      spawnPuffs(
        mx,
        Math.min(my, ledge.y - 2),
        clamp(vx * 0.26, -240, 240),
        clamp(vy * 0.18 - 58, -225, -25),
        puffCount
      )
    }
  }

  // Sweep delicately perched snowflakes right off Yuu-chan's curved headband only on direct contact
  if (petTarget && petPerches.length > 0) {
    let sweptPetCount = 0
    for (let i = petPerches.length - 1; i >= 0; i--) {
      const perch = petPerches[i]!
      const pos = getPetPerchCoords(petTarget, perch)
      if (Math.hypot(pos.x - mx, pos.y - my) < perch.r + 10) {
        petPerches.splice(i, 1)
        sweptPetCount++
        spawnPuffs(
          pos.x,
          pos.y,
          clamp(vx * 0.28, -220, 220),
          clamp(vy * 0.18 - 55, -210, -25),
          2
        )
      }
    }
    if (sweptPetCount >= 1 && !petTarget.sleeping) {
      snowStore.notifyYuuSnow('swept')
    }
  }
}

/** Map normalized curved headband coordinate u (-1..1) onto Yuu-chan's actual dome head arc */
const getPetHeadCurveY = (target: PetSnowTarget, u: number): number => {
  if (target.sleeping) {
    return target.top + target.height * (0.625 + 0.065 * u * u)
  }
  // Matches Yuu-chan's real rounded maid headband: crown at 16%, curving gently down to 25.5% near side bows
  return target.top + target.height * (0.162 + 0.095 * u * u)
}

const getPetPerchCoords = (target: PetSnowTarget, perch: PetSnowPerch): { x: number; y: number } => {
  const halfSpan = target.width * (target.sleeping ? 0.22 : 0.175)
  const cx = target.left + target.width * 0.5
  return {
    x: cx + perch.u * halfSpan,
    y: getPetHeadCurveY(target, perch.u) + perch.dy,
  }
}

/** Render delicate snowflakes & soft micro-puffs nestled right along Yuu-chan's curved maid headband */
const drawPetPerchedSnow = (ctx: CanvasRenderingContext2D, isDark: boolean): void => {
  if (!petTarget || petPerches.length === 0) return

  ctx.save()
  for (let i = 0; i < petPerches.length; i++) {
    const perch = petPerches[i]!
    const { x, y } = getPetPerchCoords(petTarget, perch)

    // Subtle crisp dark drop shadow underneath each perched flake so it pops against her silver hair!
    if (perch.crystal) {
      drawCrystalFlake(ctx, x, y + 0.8, perch.r, perch.rot, 'rgba(30, 41, 59, 0.34)')
      const fg = perch.iceTint
        ? `rgba(186, 230, 253, ${perch.alpha.toFixed(2)})`
        : `rgba(255, 255, 255, ${perch.alpha.toFixed(2)})`
      drawCrystalFlake(ctx, x, y, perch.r, perch.rot, fg)
    } else {
      // Soft pillowy snow-dot nestled in the frilled lace/hair
      ctx.beginPath()
      ctx.arc(x, y + 0.8, perch.r * 1.08, 0, Math.PI * 2)
      ctx.fillStyle = isDark ? 'rgba(15, 23, 42, 0.36)' : 'rgba(100, 116, 139, 0.24)'
      ctx.fill()

      ctx.beginPath()
      ctx.arc(x, y, perch.r, 0, Math.PI * 2)
      ctx.fillStyle = perch.iceTint ? 'rgba(224, 242, 254, 0.96)' : 'rgba(255, 255, 255, 0.97)'
      ctx.fill()

      ctx.strokeStyle = 'rgba(125, 185, 226, 0.55)'
      ctx.lineWidth = 0.55
      ctx.stroke()
    }
  }
  ctx.restore()
}

const handlePointerMove = (event: PointerEvent): void => {
  const now = performance.now()
  const nx = event.clientX
  const ny = event.clientY
  if (ptrPrevX > -9000 && now - ptrActiveTs < 120) {
    const dt = Math.max(0.008, (now - ptrActiveTs) / 1000)
    const rawVx = (nx - ptrPrevX) / dt
    const rawVy = (ny - ptrPrevY) / dt
    ptrVx = ptrVx * 0.45 + rawVx * 0.55
    ptrVy = ptrVy * 0.45 + rawVy * 0.55
    sweepLedgesAtPointer((ptrPrevX + nx) * 0.5, (ptrPrevY + ny) * 0.5, ptrVx, ptrVy)
    sweepLedgesAtPointer(nx, ny, ptrVx, ptrVy)
  } else {
    ptrVx = 0
    ptrVy = 0
  }
  ptrPrevX = nx
  ptrPrevY = ny
  ptrX = nx
  ptrY = ny
  ptrActiveTs = now
}

const handleTypingJostle = (event: KeyboardEvent): void => {
  const target = event.target as HTMLElement | null
  if (!target) return
  if (target.tagName !== 'TEXTAREA' && target.tagName !== 'INPUT') return
  const ledgeHost = target.closest('[data-snow-ledge]')
  if (!ledgeHost) return
  const id = elementIdMap.get(ledgeHost)
  if (!id) return
  const ledge = ledges.get(id)
  if (!ledge) return

  const bins = ledge.bins
  let peak = 0
  let peakIdx = 0
  for (let i = 0; i < bins.length; i++) {
    const v = bins[i] ?? 0
    if (v > peak) {
      peak = v
      peakIdx = i
    }
  }
  if (peak > 2.8 && Math.random() < 0.35) {
    const drop = Math.min(0.45, peak * 0.07)
    bins[peakIdx] = Math.max(0, peak - drop)
    spawnPuffs(ledge.left + peakIdx * BIN_WIDTH, ledge.y - peak * 0.6, (Math.random() - 0.5) * 40, -20, 1)
  }
}

const setupCanvas = (): void => {
  const canvas = canvasRef.value
  if (!canvas) return
  viewW = window.innerWidth
  viewH = window.innerHeight
  const dpr = Math.min(window.devicePixelRatio || 1, 2)
  canvas.width = Math.round(viewW * dpr)
  canvas.height = Math.round(viewH * dpr)
  const ctx = canvas.getContext('2d')
  if (ctx) {
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  }
  syncFlakePool()
  syncLedgesFromDom()
}

const handleVisibilityChange = (): void => {
  pageHidden = document.visibilityState === 'hidden'
  if (!pageHidden) {
    lastTs = 0
  }
}

/** Draw a crisp miniature 6-branch ice snowflake for foreground crystals */
const drawCrystalFlake = (
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  r: number,
  rot: number,
  strokeColor: string
): void => {
  ctx.save()
  ctx.translate(x, y)
  ctx.rotate(rot)
  ctx.strokeStyle = strokeColor
  ctx.lineWidth = Math.max(0.75, r * 0.21)
  ctx.lineCap = 'round'

  ctx.beginPath()
  for (let arm = 0; arm < 3; arm++) {
    const a = (arm * Math.PI) / 3
    const ca = Math.cos(a)
    const sa = Math.sin(a)
    ctx.moveTo(-ca * r, -sa * r)
    ctx.lineTo(ca * r, sa * r)

    // Delicate side barbs near outer tips on larger crystals
    if (r >= 3.3) {
      const bLen = r * 0.34
      const bx = ca * r * 0.58
      const by = sa * r * 0.58
      const a1 = a + 0.62
      const a2 = a - 0.62
      ctx.moveTo(bx, by)
      ctx.lineTo(bx + Math.cos(a1) * bLen, by + Math.sin(a1) * bLen)
      ctx.moveTo(bx, by)
      ctx.lineTo(bx + Math.cos(a2) * bLen, by + Math.sin(a2) * bLen)
      ctx.moveTo(-bx, -by)
      ctx.lineTo(-bx - Math.cos(a1) * bLen, -by - Math.sin(a1) * bLen)
      ctx.moveTo(-bx, -by)
      ctx.lineTo(-bx - Math.cos(a2) * bLen, -by - Math.sin(a2) * bLen)
    }
  }
  ctx.stroke()

  // Crisp bright snowflake center dot
  ctx.beginPath()
  ctx.arc(0, 0, Math.max(0.65, r * 0.2), 0, Math.PI * 2)
  ctx.fillStyle = strokeColor
  ctx.fill()
  ctx.restore()
}

/**
 * Draw crisp, fluffy, sculpted snowdrifts resting physically ON each ledge:
 * - Zero muddy blur fog
 * - Soft rounded snow pillows with subtle scalloped overhang hugging the box rim
 * - Crisp 2-tone snow shading (pure snow-white cap + glacial powder-blue underside crease)
 * - Tiny sparkling frost glints on fresh drifts
 */
const drawLedgeSnow = (ctx: CanvasRenderingContext2D, ledge: SnowLedge, isDark: boolean): void => {
  const bins = ledge.bins
  const seeds = ledge.seeds
  const n = bins.length
  if (n < 4) return

  let maxVal = 0
  for (let i = 0; i < n; i++) {
    const v = bins[i] ?? 0
    if (v > maxVal) maxVal = v
  }
  if (maxVal < 0.35) return

  const isFloor = ledge.kind === 'floor'
  const baseY = ledge.y + (isFloor ? 1 : 0.4)

  // Compute subtle slim snow overhang hugging the box lip (strictly capped to keep reference slim profile)
  const overhangAt = (i: number): number => {
    if (isFloor) return 1
    const h = bins[i] ?? 0
    if (h < 0.7) return 0
    const scallop = 0.5 + 0.5 * Math.sin(i * 0.55 + (seeds[i] ?? 0) * 2.1)
    return clamp(h * 0.15 * (0.55 + scallop * 0.55), 0.35, 1.5)
  }

  // Split into contiguous snowy runs so patchy snow clumps & swept-clean gaps stay 100% authentic & crisp
  let i = 0
  while (i < n) {
    while (i < n && (bins[i] ?? 0) < 0.45) i++
    if (i >= n) break
    const runStart = i
    while (i < n && (bins[i] ?? 0) >= 0.45) i++
    const runEnd = i - 1
    if (runEnd - runStart < 1) continue

    let runMax = 0
    for (let k = runStart; k <= runEnd; k++) {
      if ((bins[k] ?? 0) > runMax) runMax = bins[k] ?? 0
    }

    const leftEdgeX = ledge.left + Math.max(0, runStart - 0.5) * BIN_WIDTH
    const rightEdgeX = ledge.left + Math.min(n, runEnd + 1.5) * BIN_WIDTH

    // Helper: trace organic fluffy pillow contour with micro-bumpy cotton-like snow crest
    const traceSnowCapPath = (topScale: number, bottomOffset: number): void => {
      ctx.beginPath()
      ctx.moveTo(leftEdgeX, baseY + bottomOffset)

      for (let k = runStart; k <= runEnd; k++) {
        const h = bins[k] ?? 0
        const fluff = h > 1.2 ? (0.5 + 0.5 * Math.sin(k * 0.85 + (seeds[k] ?? 0) * 3.1)) * Math.min(1.0, h * 0.1) : 0
        const cappedH = Math.min(ledge.maxHeight, h + fluff)
        const curX = ledge.left + (k + 0.5) * BIN_WIDTH
        const curY = baseY - cappedH * topScale
        if (k === runStart) {
          ctx.quadraticCurveTo(leftEdgeX + BIN_WIDTH * 0.15, curY, curX, curY)
        } else {
          const prevH = bins[k - 1] ?? 0
          const prevFluff =
            prevH > 1.2
              ? (0.5 + 0.5 * Math.sin((k - 1) * 0.85 + (seeds[k - 1] ?? 0) * 3.1)) * Math.min(1.0, prevH * 0.1)
              : 0
          const prevCappedH = Math.min(ledge.maxHeight, prevH + prevFluff)
          const prevX = ledge.left + (k - 0.5) * BIN_WIDTH
          const prevY = baseY - prevCappedH * topScale
          ctx.quadraticCurveTo(prevX, prevY, (prevX + curX) * 0.5, (prevY + curY) * 0.5)
        }
      }
      const lastH = bins[runEnd] ?? 0
      const lastX = ledge.left + (runEnd + 0.5) * BIN_WIDTH
      const lastY = baseY - lastH * topScale
      ctx.quadraticCurveTo(lastX, lastY, rightEdgeX, baseY + bottomOffset)

      if (isFloor) {
        ctx.lineTo(leftEdgeX, baseY + 2)
      } else {
        for (let k = runEnd; k >= runStart; k--) {
          const curX = ledge.left + (k + 0.5) * BIN_WIDTH
          const curBottom = baseY + bottomOffset + overhangAt(k)
          if (k === runEnd) {
            ctx.lineTo(curX, curBottom)
          } else {
            const nextX = ledge.left + (k + 1.5) * BIN_WIDTH
            const nextBottom = baseY + bottomOffset + overhangAt(k + 1)
            ctx.quadraticCurveTo(
              nextX,
              nextBottom,
              (nextX + curX) * 0.5,
              (nextBottom + curBottom) * 0.5
            )
          }
        }
        ctx.lineTo(leftEdgeX, baseY + bottomOffset)
      }
      ctx.closePath()
    }

    ctx.save()

    // 1. Crisp contact shadow right beneath the snow lip
    if (!isFloor) {
      traceSnowCapPath(0.94, 1.5)
      ctx.fillStyle = isDark ? 'rgba(2, 6, 23, 0.62)' : 'rgba(71, 85, 105, 0.22)'
      ctx.fill()
    }

    // 2. Main crisp snowy body: pure white powder top + subtle glacial-blue underside shadow
    traceSnowCapPath(1.0, 0)
    const bodyGrad = ctx.createLinearGradient(0, baseY - runMax - 2, 0, baseY + 4.5)
    if (isDark) {
      bodyGrad.addColorStop(0, '#ffffff')
      bodyGrad.addColorStop(0.5, '#f8fafc')
      bodyGrad.addColorStop(0.8, '#d4e8f8')
      bodyGrad.addColorStop(1, '#9fc4e2')
    } else {
      bodyGrad.addColorStop(0, '#ffffff')
      bodyGrad.addColorStop(0.52, '#f0f9ff')
      bodyGrad.addColorStop(0.84, '#cce6fa')
      bodyGrad.addColorStop(1, '#96c2e6')
    }
    ctx.fillStyle = bodyGrad
    ctx.fill()

    // Crisp frost rim
    ctx.strokeStyle = isDark ? 'rgba(255, 255, 255, 0.65)' : 'rgba(120, 182, 224, 0.78)'
    ctx.lineWidth = isDark ? 0.55 : 0.85
    ctx.stroke()

    // 3. Soft internal fluffy snow-puff lobes along the clump (breaks flat vector feel into plush powder snow!)
    for (let k = runStart + 1; k < runEnd; k += 2) {
      const h = bins[k] ?? 0
      if (h < 1.35) continue
      const seed = seeds[k] ?? 0
      const px = ledge.left + (k + 0.5) * BIN_WIDTH + (seed - 0.5) * 2
      const py = baseY - h * 0.45 + 0.4
      const pr = clamp(h * (0.48 + seed * 0.24), 1.4, 5.2)
      ctx.beginPath()
      ctx.arc(px, py, pr, 0, Math.PI * 2)
      ctx.fillStyle = isDark ? 'rgba(255, 255, 255, 0.85)' : 'rgba(255, 255, 255, 0.92)'
      ctx.fill()
    }

    // 4. Tiny crisp powder grains & ice sparkles twinkling gently on snow mounds
    for (let k = runStart + 1; k < runEnd; k += 3) {
      const h = bins[k] ?? 0
      if (h < 2.2) continue
      const seed = seeds[k] ?? 0
      const sx = ledge.left + (k + 0.5) * BIN_WIDTH
      const sy = baseY - h * (0.35 + seed * 0.45)

      const twinkle = Math.sin(simTime * 2.2 + seed * 22)
      if (twinkle > 0.6) {
        const glintAlpha = ((twinkle - 0.6) / 0.4) * 0.95
        const arm = 1.6 + seed * 1.2
        ctx.strokeStyle = isDark
          ? `rgba(255, 255, 255, ${glintAlpha.toFixed(2)})`
          : `rgba(56, 142, 206, ${(glintAlpha * 0.75).toFixed(2)})`
        ctx.lineWidth = 0.75
        ctx.beginPath()
        ctx.moveTo(sx - arm, sy)
        ctx.lineTo(sx + arm, sy)
        ctx.moveTo(sx, sy - arm)
        ctx.lineTo(sx, sy + arm)
        ctx.stroke()
      }
    }

    ctx.restore()
  }
}

const animate = (ts: number): void => {
  if (!pageHidden) {
    const canvas = canvasRef.value
    const ctx = canvas?.getContext('2d')
    if (canvas && ctx) {
      // Self-healing DPR & transform sync every frame (prevents offset on browser zoom or GPU sleep)
      const dpr = Math.min(window.devicePixelRatio || 1, 2)
      const targetW = Math.round(viewW * dpr)
      const targetH = Math.round(viewH * dpr)
      if (canvas.width !== targetW || canvas.height !== targetH) {
        canvas.width = targetW
        canvas.height = targetH
      }
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0)

      const dt = lastTs > 0 ? Math.min(0.045, (ts - lastTs) / 1000) : 0.016
      lastTs = ts
      simTime += dt

      if (ts - lastSyncTs > 320) {
        lastSyncTs = ts
        syncLedgesFromDom()
      }

      if (ts - ptrActiveTs > 90) {
        ptrVx *= Math.exp(-9 * dt)
        ptrVy *= Math.exp(-9 * dt)
      }

      const isDark = themeStore.resolvedTheme === 'dark'
      const globalWind = Math.sin(simTime * 0.28) * 11 + Math.cos(simTime * 0.13) * 5

      ctx.clearRect(0, 0, viewW, viewH)

      // 1. Progressive organic pillowy snow accumulation ("越积越多")
      for (const ledge of ledges.values()) {
        const bins = ledge.bins
        const n = bins.length
        if (n < 4) continue

        if (!reducedMotion && ledge.growthRate > 0) {
          // Multi-frequency stationary hills give natural puffy snowbank undulations!
          for (let i = 1; i < n - 1; i++) {
            const edgeFade = Math.min(1, i / 4.2, (n - 1 - i) / 4.2)
            const hillMod =
              0.55 +
              0.27 * Math.sin(i * 0.19 + ledge.left * 0.03) +
              0.18 * Math.cos(i * 0.43 - ledge.y * 0.02)
            const cap = ledge.maxHeight * edgeFade * (0.72 + hillMod * 0.42)
            const cur = bins[i] ?? 0
            if (cur < cap) {
              bins[i] = Math.min(cap, cur + ledge.growthRate * hillMod * edgeFade * dt)
            }
          }
        }

        // Very gentle angle-of-repose avalanche smoothing ONLY where slope is steep (preserves distinct fluffy mounds!)
        for (let i = 1; i < n - 1; i++) {
          const cur = bins[i] ?? 0
          const leftVal = bins[i - 1] ?? 0
          const rightVal = bins[i + 1] ?? 0
          if (cur - leftVal > 1.35) {
            const flow = (cur - leftVal - 1.35) * Math.min(0.25, dt * 3.5)
            bins[i] = cur - flow
            bins[i - 1] = leftVal + flow
          }
          if ((bins[i] ?? 0) - rightVal > 1.35) {
            const flow = ((bins[i] ?? 0) - rightVal - 1.35) * Math.min(0.25, dt * 3.5)
            bins[i] = (bins[i] ?? 0) - flow
            bins[i + 1] = rightVal + flow
          }
        }
        bins[0] = (bins[0] ?? 0) * 0.72
        bins[n - 1] = (bins[n - 1] ?? 0) * 0.72
      }

      // 2. Step & render crisp 3-layer snowflakes (with delicate rotating 6-branch ice crystals)
      const pointerFresh = ts - ptrActiveTs < 180
      for (let i = 0; i < flakes.length; i++) {
        const f = flakes[i]
        if (!f) continue

        const prevY = f.y
        const sway = Math.sin(simTime * f.swayFreq + f.swayPhase) * f.swayAmp
        f.vx += (globalWind * (0.45 + f.depth * 0.35) + sway - f.vx) * Math.min(1, dt * 1.8)

        if (pointerFresh) {
          const dx = f.x - ptrX
          const dy = f.y - ptrY
          const distSq = dx * dx + dy * dy
          const windR = 92
          if (distSq > 4 && distSq < windR * windR) {
            const dist = Math.sqrt(distSq)
            const factor = (1 - dist / windR) * dt * 4.2
            f.vx += clamp(ptrVx * 0.38, -220, 220) * factor + (dx / dist) * 58 * factor
            f.vy += clamp(ptrVy * 0.14, -70, 70) * factor
          }
        }

        const targetVy = f.depth === 0 ? 24 : f.depth === 1 ? 40 : 54
        f.vy += (targetVy - f.vy) * Math.min(1, dt * 1.6)
        f.x += f.vx * dt
        f.y += f.vy * dt
        f.rot += f.rotSpeed * dt

        if (f.x < -12) f.x = viewW + 10
        if (f.x > viewW + 12) f.x = -10

        let landed = false

        // Check delicate curved headband landing on Yuu-chan first (hard cap at 8 perched flakes)
        if (petTarget && petPerches.length < 8) {
          const halfSpan = petTarget.width * (petTarget.sleeping ? 0.22 : 0.175)
          const cx = petTarget.left + petTarget.width * 0.5
          const u = (f.x - cx) / Math.max(1, halfSpan)
          // Avoid stacking right on top of the thin central ahoge tip (leave |u| < 0.08 cleaner)
          if (Math.abs(u) <= 0.96 && (petTarget.sleeping || Math.abs(u) >= 0.08)) {
            const curveY = getPetHeadCurveY(petTarget, u)
            if (prevY <= curveY + 2 && f.y >= curveY - 2 && (f.depth >= 1 || Math.random() < 0.45)) {
              petPerches.push({
                u,
                dy: (Math.random() - 0.35) * 4.5,
                r: f.crystal ? clamp(f.r * 0.95, 2.8, 4.4) : clamp(f.r * 1.15, 1.8, 3.3),
                crystal: f.crystal || Math.random() < 0.42,
                rot: f.rot,
                iceTint: f.iceTint || Math.random() < 0.45,
                alpha: 0.92 + Math.random() * 0.08,
              })
              if (!petTarget.sleeping && petPerches.length >= 5) {
                snowStore.notifyYuuSnow('dusted')
              }
              landed = true
            }
          }
        }

        if (!landed) {
          for (const ledge of ledges.values()) {
            if (f.x >= ledge.left && f.x <= ledge.right && prevY <= ledge.y + 2 && f.y >= ledge.y - 2) {
              if (ledge.kind === 'floor' || f.depth >= 1 || Math.random() < 0.55) {
                depositSnow(ledge, f.x, 0.72 + f.r * 0.42)
                landed = true
                break
              }
            }
          }
        }

        if (landed || f.y > viewH + 12) {
          const reset = createFlake(false)
          f.x = reset.x
          f.y = reset.y
          f.vx = reset.vx
          f.vy = reset.vy
          f.r = reset.r
          f.depth = reset.depth
          f.alpha = reset.alpha
          f.rot = reset.rot
          f.rotSpeed = reset.rotSpeed
          f.crystal = reset.crystal
          f.iceTint = reset.iceTint
          continue
        }

        const color = isDark
          ? f.iceTint
            ? `rgba(204, 238, 255, ${f.alpha.toFixed(3)})`
            : `rgba(255, 255, 255, ${f.alpha.toFixed(3)})`
          : f.iceTint
            ? `rgba(105, 174, 222, ${(f.alpha * 0.88).toFixed(3)})`
            : `rgba(138, 168, 198, ${(f.alpha * 0.78).toFixed(3)})`

        if (f.crystal) {
          drawCrystalFlake(ctx, f.x, f.y, f.r, f.rot, color)
        } else {
          ctx.beginPath()
          ctx.arc(f.x, f.y, f.r, 0, Math.PI * 2)
          ctx.fillStyle = color
          ctx.fill()
        }
      }

      // 3. Render crisp sculpted snowdrifts on all ledges & delicate perched snow on Yuu-chan's hair arc
      for (const ledge of ledges.values()) {
        drawLedgeSnow(ctx, ledge, isDark)
      }
      drawPetPerchedSnow(ctx, isDark)

      // 4. Step & render crisp brushed snow-puff bursts
      for (let i = puffs.length - 1; i >= 0; i--) {
        const pf = puffs[i]
        if (!pf) continue
        pf.life -= dt
        if (pf.life <= 0) {
          puffs.splice(i, 1)
          continue
        }
        pf.vy += 260 * dt
        pf.vx *= Math.exp(-1.8 * dt)
        pf.x += pf.vx * dt
        pf.y += pf.vy * dt
        const ratio = pf.life / pf.maxLife
        const curAlpha = pf.alpha * ratio
        ctx.beginPath()
        ctx.arc(pf.x, pf.y, pf.r * (0.45 + ratio * 0.55), 0, Math.PI * 2)
        ctx.fillStyle = isDark
          ? pf.iceTint
            ? `rgba(204, 238, 255, ${curAlpha.toFixed(3)})`
            : `rgba(255, 255, 255, ${curAlpha.toFixed(3)})`
          : pf.iceTint
            ? `rgba(96, 168, 218, ${(curAlpha * 0.9).toFixed(3)})`
            : `rgba(148, 178, 206, ${(curAlpha * 0.85).toFixed(3)})`
        ctx.fill()
      }
    }
  }

  rafId = window.requestAnimationFrame(animate)
}

watch(
  () => route.fullPath,
  () => {
    window.setTimeout(() => {
      syncFlakePool()
      syncLedgesFromDom()
    }, 120)
  }
)

onMounted(() => {
  reducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false
  pageHidden = document.visibilityState === 'hidden'
  setupCanvas()

  window.addEventListener('resize', setupCanvas)
  window.addEventListener('pointermove', handlePointerMove, { passive: true })
  window.addEventListener('keydown', handleTypingJostle, { passive: true })
  document.addEventListener('visibilitychange', handleVisibilityChange)

  lastTs = 0
  rafId = window.requestAnimationFrame(animate)
})

onUnmounted(() => {
  if (rafId !== null) {
    window.cancelAnimationFrame(rafId)
    rafId = null
  }
  window.removeEventListener('resize', setupCanvas)
  window.removeEventListener('pointermove', handlePointerMove)
  window.removeEventListener('keydown', handleTypingJostle)
  document.removeEventListener('visibilitychange', handleVisibilityChange)
})
</script>

<template>
  <Teleport to="body">
    <canvas
      ref="canvasRef"
      class="pointer-events-none fixed inset-0 z-[45] h-screen w-screen"
      aria-hidden="true"
    />
  </Teleport>
</template>
