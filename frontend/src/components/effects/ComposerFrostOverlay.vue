<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { useSnowStore } from '@/stores/snow'
import { useThemeStore } from '@/stores/theme'

const props = withDefaults(
  defineProps<{
    typingPulse?: number
    sendPulse?: number
  }>(),
  {
    typingPulse: 0,
    sendPulse: 0,
  }
)

const snowStore = useSnowStore()
const themeStore = useThemeStore()

const hostRef = ref<HTMLDivElement | null>(null)
const canvasRef = ref<HTMLCanvasElement | null>(null)
const exposedLevel = ref('0.00')

interface FrostSegment {
  x1: number
  y1: number
  x2: number
  y2: number
  width: number
  alpha: number
  /** Normalized frost threshold [0..1] at which this ice needle crystallizes */
  reveal: number
  iceTint: boolean
}

interface FrostGrain {
  x: number
  y: number
  r: number
  alpha: number
  reveal: number
  sparklePhase: number
  iceTint: boolean
}

interface WipeSpark {
  x: number
  y: number
  vx: number
  vy: number
  r: number
  life: number
  maxLife: number
}

// Deterministic seeded PRNG so window frost patterns stay organic and never flicker on redraw
function mulberry32(seed: number): () => number {
  let a = seed >>> 0
  return () => {
    a |= 0
    a = (a + 0x6d2b79f5) | 0
    let t = Math.imul(a ^ (a >>> 15), 1 | a)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

let segments: FrostSegment[] = []
let grains: FrostGrain[] = []
const wipeSparks: WipeSpark[] = []

let cssW = 720
let cssH = 112
let rafId: number | null = null
let resizeObserver: ResizeObserver | null = null
let lastTs = 0
let simTime = 0
let pageHidden = false
let reducedMotion = false

// Progressive frost state: starts subtle, creeps organically inward, melts on typing/send/snow-off
let frostLevel = 0
let frostTargetFloor = 0
let lastWarmActivityTs = 0
let frostEasterEggFired = false

// Offscreen buffers: composite scratch + persistent mouse-wipe erase mask
let frostScratchCanvas: HTMLCanvasElement | null = null
let wipeMaskCanvas: HTMLCanvasElement | null = null
let hasActiveWipe = false
let wipePrevX = -9999
let wipePrevY = -9999
let lastWipeTs = 0

const clamp = (v: number, lo: number, hi: number): number => Math.min(hi, Math.max(lo, v))

const buildFrostGeometry = (w: number, h: number): void => {
  segments = []
  grains = []
  if (w < 120 || h < 48) return

  const rng = mulberry32(20261226)
  const rightSpread = Math.min(w * 0.27, 205)
  const leftSpread = Math.min(w * 0.21, 160)

  const growBranch = (
    x: number,
    y: number,
    angle: number,
    len: number,
    width: number,
    depth: number,
    baseReveal: number,
    alphaScale: number
  ): void => {
    if (len < 3.2 || depth > 3) return
    const steps = depth === 0 ? 4 : depth === 1 ? 3 : 2
    let cx = x
    let cy = y
    let curAngle = angle
    const stepLen = len / steps

    for (let s = 0; s < steps; s++) {
      curAngle += (rng() - 0.5) * 0.34
      const nx = cx + Math.cos(curAngle) * stepLen
      const ny = cy + Math.sin(curAngle) * stepLen
      const prog = (s + 1) / steps
      const segReveal = clamp(baseReveal + prog * (depth === 0 ? 0.42 : 0.24), 0.02, 0.98)
      const segAlpha = alphaScale * (1 - prog * 0.45) * (depth === 0 ? 0.55 : depth === 1 ? 0.42 : 0.28)

      segments.push({
        x1: cx,
        y1: cy,
        x2: nx,
        y2: ny,
        width: Math.max(0.35, width * (1 - prog * 0.45)),
        alpha: segAlpha,
        reveal: segReveal,
        iceTint: rng() < 0.32,
      })

      // Sprout delicate 45-62 deg ice-fern needles along primary & secondary veins
      if (depth < 2 && (s > 0 || depth === 0)) {
        const needleCount = depth === 0 ? 2 : 1
        for (let b = 0; b < needleCount; b++) {
          const side = b === 0 ? (rng() < 0.5 ? -1 : 1) : -1
          const forkAngle = curAngle + side * (0.62 + rng() * 0.46)
          const forkLen = stepLen * (0.65 + rng() * 0.72) * (1 - prog * 0.22)
          growBranch(
            nx,
            ny,
            forkAngle,
            forkLen,
            width * 0.68,
            depth + 1,
            segReveal + 0.04,
            alphaScale * 0.82
          )
        }
      }

      cx = nx
      cy = ny
    }
  }

  // 1. Top-Right Corner & Upper-Right Edge (richest frost cluster, matching reference look)
  for (let i = 0; i < 16; i++) {
    const t = i / 15
    const fromTop = i < 10
    const rx = fromTop ? w - 4 - Math.pow(t * 1.45, 1.35) * rightSpread : w - 1
    const ry = fromTop ? 1 : 4 + ((i - 10) / 5) * (h * 0.65)
    const inwardAngle = fromTop
      ? Math.PI * 0.56 + (rng() - 0.35) * 0.62
      : Math.PI * 0.92 + (rng() - 0.5) * 0.65
    const distNorm = (w - rx) / Math.max(1, rightSpread)
    const len = (22 + rng() * 44) * (1.1 - distNorm * 0.55)
    growBranch(rx, ry, inwardAngle, len, 0.95 + rng() * 0.4, 0, distNorm * 0.38, 0.88)
  }

  // 2. Bottom-Right Corner & Lower-Right Edge
  for (let i = 0; i < 12; i++) {
    const t = i / 11
    const fromBottom = i < 8
    const rx = fromBottom ? w - 4 - Math.pow(t * 1.3, 1.35) * (rightSpread * 0.86) : w - 1
    const ry = fromBottom ? h - 1 : h - 4 - ((i - 8) / 3) * (h * 0.48)
    const inwardAngle = fromBottom
      ? -Math.PI * 0.56 + (rng() - 0.5) * 0.58
      : -Math.PI * 0.9 + (rng() - 0.5) * 0.55
    const distNorm = (w - rx) / Math.max(1, rightSpread)
    const len = (18 + rng() * 34) * (1.05 - distNorm * 0.52)
    growBranch(rx, ry, inwardAngle, len, 0.85 + rng() * 0.35, 0, 0.08 + distNorm * 0.4, 0.78)
  }

  // 3. Top-Left Corner & Upper-Left Edge (delicate balanced asymmetry)
  for (let i = 0; i < 11; i++) {
    const t = i / 10
    const fromTop = i < 7
    const rx = fromTop ? 4 + Math.pow(t * 1.35, 1.35) * leftSpread : 1
    const ry = fromTop ? 1 : 4 + ((i - 7) / 3) * (h * 0.55)
    const inwardAngle = fromTop
      ? Math.PI * 0.44 + (rng() - 0.65) * 0.58
      : 0.08 + (rng() - 0.5) * 0.58
    const distNorm = rx / Math.max(1, leftSpread)
    const len = (18 + rng() * 34) * (1.05 - distNorm * 0.55)
    growBranch(rx, ry, inwardAngle, len, 0.85 + rng() * 0.35, 0, 0.06 + distNorm * 0.4, 0.76)
  }

  // 4. Bottom-Left Corner & Lower-Left Edge
  for (let i = 0; i < 10; i++) {
    const t = i / 9
    const fromBottom = i < 6
    const rx = fromBottom ? 4 + Math.pow(t * 1.3, 1.35) * (leftSpread * 0.88) : 1
    const ry = fromBottom ? h - 1 : h - 4 - ((i - 6) / 3) * (h * 0.5)
    const inwardAngle = fromBottom
      ? -Math.PI * 0.44 + (rng() - 0.5) * 0.55
      : -0.08 + (rng() - 0.5) * 0.55
    const distNorm = rx / Math.max(1, leftSpread)
    const len = (16 + rng() * 30) * (1.0 - distNorm * 0.5)
    growBranch(rx, ry, inwardAngle, len, 0.8 + rng() * 0.3, 0, 0.1 + distNorm * 0.4, 0.72)
  }

  // 5. Fine Powdery Hoarfrost Grain Speckles (clustered quadratically at right/left rims & corners)
  const grainCount = clamp(Math.round((w * h) / 175), 320, 620)
  for (let i = 0; i < grainCount; i++) {
    const sideRoll = rng()
    let gx = 0
    let gy = 0
    let edgeProximity = 1

    if (sideRoll < 0.52) {
      // Right edge & right corners (matching Image 2's airy right-side frost dust!)
      const depth = Math.pow(rng(), 2.2)
      gx = w - 1 - depth * (rightSpread * 1.25)
      gy = rng() * h
      const cornerBias = Math.min(gy, h - gy) / (h * 0.5)
      edgeProximity = clamp(1 - depth * (0.72 + cornerBias * 0.35), 0.05, 1)
    } else if (sideRoll < 0.88) {
      // Left edge & left corners
      const depth = Math.pow(rng(), 2.3)
      gx = 1 + depth * (leftSpread * 1.15)
      gy = rng() * h
      const cornerBias = Math.min(gy, h - gy) / (h * 0.5)
      edgeProximity = clamp(1 - depth * (0.76 + cornerBias * 0.32), 0.05, 1)
    } else {
      // Ultra-slim top & bottom outer 9px glass rim frost dust
      gx = rng() * w
      const topRim = rng() < 0.55
      const depth = Math.pow(rng(), 2.6)
      gy = topRim ? 1 + depth * 11 : h - 1 - depth * 10
      edgeProximity = clamp((1 - depth) * 0.65, 0.08, 0.7)
    }

    grains.push({
      x: gx,
      y: gy,
      r: 0.45 + rng() * 0.85,
      alpha: (0.18 + rng() * 0.48) * edgeProximity,
      reveal: clamp((1 - edgeProximity) * 0.85 + rng() * 0.14, 0.02, 0.98),
      sparklePhase: rng() * Math.PI * 2,
      iceTint: rng() < 0.36,
    })
  }
}

const syncSize = (): void => {
  const host = hostRef.value
  const canvas = canvasRef.value
  if (!host || !canvas) return
  const rect = host.getBoundingClientRect()
  const nextW = Math.max(100, Math.round(rect.width))
  const nextH = Math.max(48, Math.round(rect.height))
  const dpr = Math.min(window.devicePixelRatio || 1, 2)
  const sizeChanged = Math.abs(nextW - cssW) > 2 || Math.abs(nextH - cssH) > 2

  cssW = nextW
  cssH = nextH

  const targetW = Math.round(cssW * dpr)
  const targetH = Math.round(cssH * dpr)
  if (canvas.width !== targetW || canvas.height !== targetH) {
    canvas.width = targetW
    canvas.height = targetH
  }

  if (!frostScratchCanvas) {
    frostScratchCanvas = document.createElement('canvas')
  }
  if (frostScratchCanvas.width !== targetW || frostScratchCanvas.height !== targetH) {
    frostScratchCanvas.width = targetW
    frostScratchCanvas.height = targetH
  }

  const maskW = Math.max(64, Math.round(cssW * 0.5))
  const maskH = Math.max(32, Math.round(cssH * 0.5))
  if (!wipeMaskCanvas) {
    wipeMaskCanvas = document.createElement('canvas')
    wipeMaskCanvas.width = maskW
    wipeMaskCanvas.height = maskH
  } else if (wipeMaskCanvas.width !== maskW || wipeMaskCanvas.height !== maskH) {
    wipeMaskCanvas.width = maskW
    wipeMaskCanvas.height = maskH
    hasActiveWipe = false
  }

  if (sizeChanged || segments.length === 0) {
    buildFrostGeometry(cssW, cssH)
  }
}

const stampWipeAt = (lx: number, ly: number, vx: number, vy: number): void => {
  if (!wipeMaskCanvas) return
  const mctx = wipeMaskCanvas.getContext('2d')
  if (!mctx) return
  const scaleX = wipeMaskCanvas.width / Math.max(1, cssW)
  const scaleY = wipeMaskCanvas.height / Math.max(1, cssH)
  const mx = lx * scaleX
  const my = ly * scaleY
  const r = 13

  const grad = mctx.createRadialGradient(mx, my, r * 0.15, mx, my, r)
  grad.addColorStop(0, 'rgba(255, 255, 255, 0.92)')
  grad.addColorStop(0.55, 'rgba(255, 255, 255, 0.48)')
  grad.addColorStop(1, 'rgba(255, 255, 255, 0)')

  mctx.save()
  mctx.globalCompositeOperation = 'source-over'
  mctx.fillStyle = grad
  mctx.beginPath()
  mctx.arc(mx, my, r, 0, Math.PI * 2)
  mctx.fill()
  mctx.restore()
  hasActiveWipe = true

  // Spawn delicate glittering frost dust motes when wiping a genuinely frosted edge/corner
  const nearFrostedRim =
    lx < cssW * 0.25 || lx > cssW * 0.72 || ly < 14 || ly > cssH - 14
  if (nearFrostedRim && frostLevel > 0.2 && Math.random() < 0.65) {
    for (let i = 0; i < 2; i++) {
      if (wipeSparks.length >= 48) wipeSparks.shift()
      const maxLife = 0.35 + Math.random() * 0.35
      wipeSparks.push({
        x: lx + (Math.random() - 0.5) * 10,
        y: ly + (Math.random() - 0.5) * 8,
        vx: clamp(vx * 0.14, -90, 90) + (Math.random() - 0.5) * 38,
        vy: clamp(vy * 0.14, -70, 70) - 10 - Math.random() * 24,
        r: 0.9 + Math.random() * 1.1,
        life: maxLife,
        maxLife,
      })
    }
  }
}

const handlePointerMove = (event: PointerEvent): void => {
  if (!snowStore.enabled || frostLevel < 0.12) return
  const host = hostRef.value
  if (!host) return
  const rect = host.getBoundingClientRect()
  const lx = event.clientX - rect.left
  const ly = event.clientY - rect.top
  if (lx < -4 || lx > rect.width + 4 || ly < -4 || ly > rect.height + 4) {
    wipePrevX = -9999
    wipePrevY = -9999
    return
  }

  const now = performance.now()
  let vx = 0
  let vy = 0
  if (wipePrevX > -9000 && now - lastWipeTs < 120) {
    const dt = Math.max(0.008, (now - lastWipeTs) / 1000)
    vx = (lx - wipePrevX) / dt
    vy = (ly - wipePrevY) / dt
    if (Math.hypot(vx, vy) >= 24) {
      stampWipeAt((wipePrevX + lx) * 0.5, (wipePrevY + ly) * 0.5, vx, vy)
      stampWipeAt(lx, ly, vx, vy)
    }
  }
  wipePrevX = lx
  wipePrevY = ly
  lastWipeTs = now
}

const drawCornerFog = (
  ctx: CanvasRenderingContext2D,
  w: number,
  h: number,
  level: number,
  isDark: boolean
): void => {
  const mistAlpha = level * (isDark ? 0.16 : 0.22)
  if (mistAlpha <= 0.004) return

  const corners: Array<{ x: number; y: number; r: number; weight: number }> = [
    { x: w, y: 0, r: Math.min(w * 0.3, 210), weight: 1.0 },
    { x: w, y: h, r: Math.min(w * 0.25, 175), weight: 0.85 },
    { x: 0, y: 0, r: Math.min(w * 0.21, 150), weight: 0.72 },
    { x: 0, y: h, r: Math.min(w * 0.22, 160), weight: 0.78 },
  ]

  for (const c of corners) {
    const g = ctx.createRadialGradient(c.x, c.y, 2, c.x, c.y, c.r * (0.45 + level * 0.55))
    const a0 = (mistAlpha * c.weight).toFixed(3)
    const a1 = (mistAlpha * c.weight * 0.38).toFixed(3)
    if (isDark) {
      g.addColorStop(0, `rgba(226, 240, 252, ${a0})`)
      g.addColorStop(0.42, `rgba(186, 224, 248, ${a1})`)
      g.addColorStop(1, 'rgba(186, 224, 248, 0)')
    } else {
      g.addColorStop(0, `rgba(147, 197, 253, ${a0})`)
      g.addColorStop(0.45, `rgba(186, 230, 253, ${a1})`)
      g.addColorStop(1, 'rgba(186, 230, 253, 0)')
    }
    ctx.fillStyle = g
    ctx.fillRect(0, 0, w, h)
  }
}

const animate = (ts: number): void => {
  if (!pageHidden) {
    const canvas = canvasRef.value
    const ctx = canvas?.getContext('2d')
    const sctx = frostScratchCanvas?.getContext('2d')
    if (canvas && ctx && frostScratchCanvas && sctx) {
      const dpr = Math.min(window.devicePixelRatio || 1, 2)
      const targetW = Math.round(cssW * dpr)
      const targetH = Math.round(cssH * dpr)
      if (canvas.width !== targetW || canvas.height !== targetH) {
        syncSize()
      }

      const dt = lastTs > 0 ? Math.min(0.05, (ts - lastTs) / 1000) : 0.016
      lastTs = ts
      simTime += dt

      // 1. Update frost growth / typing melt / snow-off thaw
      const now = performance.now()
      if (!snowStore.enabled) {
        frostLevel = Math.max(0, frostLevel - dt * 0.72)
        frostTargetFloor = 0
        frostEasterEggFired = false
      } else {
        const sinceTypingMs = now - lastWarmActivityTs
        if (frostLevel > frostTargetFloor && sinceTypingMs < 650) {
          // Smooth warm-breath melt immediately following keystrokes / sending
          frostLevel = Math.max(frostTargetFloor, frostLevel - dt * 0.45)
        } else if (sinceTypingMs >= 4200 || lastWarmActivityTs === 0) {
          // Gentle, authentic creeping frost build-up when idle (~34s to full bloom)
          const growthRate = reducedMotion ? 0.012 : 0.029
          frostLevel = Math.min(1, frostLevel + growthRate * dt)
          frostTargetFloor = frostLevel
        }

        if (frostLevel >= 0.8 && !frostEasterEggFired) {
          frostEasterEggFired = true
          snowStore.notifyYuuSnow('frosted')
        } else if (frostLevel < 0.35) {
          frostEasterEggFired = false
        }
      }

      exposedLevel.value = frostLevel.toFixed(2)

      // 2. Slowly re-freeze wiped streaks back into frost over ~12s
      if (hasActiveWipe && wipeMaskCanvas) {
        const mctx = wipeMaskCanvas.getContext('2d')
        if (mctx) {
          mctx.save()
          mctx.globalCompositeOperation = 'destination-out'
          mctx.fillStyle = `rgba(0, 0, 0, ${Math.min(0.2, dt * 0.085).toFixed(4)})`
          mctx.fillRect(0, 0, wipeMaskCanvas.width, wipeMaskCanvas.height)
          mctx.restore()
        }
      }

      ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
      ctx.clearRect(0, 0, cssW, cssH)

      const isDark = themeStore.resolvedTheme === 'dark'

      // 3. Render 3-layer frost onto scratch canvas, mask out mouse-wiped streaks, then composite
      if (frostLevel > 0.015) {
        sctx.setTransform(dpr, 0, 0, dpr, 0, 0)
        sctx.clearRect(0, 0, cssW, cssH)

        // Layer A: soft frosted corner fog vignette
        drawCornerFog(sctx, cssW, cssH, frostLevel, isDark)

        // Layer B: crisp feathery ice-crystal veins & hairline winter cracks
        sctx.lineCap = 'round'
        for (let i = 0; i < segments.length; i++) {
          const seg = segments[i]!
          if (frostLevel <= seg.reveal) continue
          const localVis = clamp((frostLevel - seg.reveal) / 0.22, 0, 1)
          const alpha = seg.alpha * localVis * (isDark ? 1 : 0.88)
          if (alpha <= 0.01) continue

          sctx.strokeStyle = isDark
            ? seg.iceTint
              ? `rgba(196, 232, 255, ${alpha.toFixed(3)})`
              : `rgba(248, 250, 252, ${alpha.toFixed(3)})`
            : seg.iceTint
              ? `rgba(56, 152, 224, ${(alpha * 0.92).toFixed(3)})`
              : `rgba(96, 165, 220, ${(alpha * 0.82).toFixed(3)})`
          sctx.lineWidth = seg.width
          sctx.beginPath()
          sctx.moveTo(seg.x1, seg.y1)
          sctx.lineTo(seg.x2, seg.y2)
          sctx.stroke()
        }

        // Layer C: powdery hoarfrost grain dust & subtle crystalline glints
        for (let i = 0; i < grains.length; i++) {
          const g = grains[i]!
          if (frostLevel <= g.reveal) continue
          const localVis = clamp((frostLevel - g.reveal) / 0.2, 0, 1)
          const twinkle = 0.8 + 0.2 * Math.sin(simTime * 1.9 + g.sparklePhase)
          const alpha = g.alpha * localVis * twinkle
          if (alpha <= 0.012) continue

          sctx.fillStyle = isDark
            ? g.iceTint
              ? `rgba(196, 234, 255, ${alpha.toFixed(3)})`
              : `rgba(255, 255, 255, ${alpha.toFixed(3)})`
            : g.iceTint
              ? `rgba(56, 152, 224, ${(alpha * 0.85).toFixed(3)})`
              : `rgba(116, 174, 222, ${(alpha * 0.78).toFixed(3)})`
          sctx.beginPath()
          sctx.arc(g.x, g.y, g.r, 0, Math.PI * 2)
          sctx.fill()
        }

        // Apply tactile mouse-wiped transparent streaks
        if (hasActiveWipe && wipeMaskCanvas) {
          sctx.save()
          sctx.globalCompositeOperation = 'destination-out'
          sctx.drawImage(wipeMaskCanvas, 0, 0, cssW, cssH)
          sctx.restore()
        }

        // Draw masked frost onto visible overlay canvas
        ctx.drawImage(frostScratchCanvas, 0, 0, cssW, cssH)
      }

      // 4. Step & draw delicate ice-dust motes lifted by wiping
      for (let i = wipeSparks.length - 1; i >= 0; i--) {
        const sp = wipeSparks[i]!
        sp.life -= dt
        if (sp.life <= 0) {
          wipeSparks.splice(i, 1)
          continue
        }
        sp.x += sp.vx * dt
        sp.y += sp.vy * dt
        sp.vy += 45 * dt
        const a = (sp.life / sp.maxLife) * 0.85
        ctx.fillStyle = isDark
          ? `rgba(224, 242, 254, ${a.toFixed(3)})`
          : `rgba(56, 152, 224, ${(a * 0.8).toFixed(3)})`
        ctx.beginPath()
        ctx.arc(sp.x, sp.y, sp.r, 0, Math.PI * 2)
        ctx.fill()
      }
    }
  }

  rafId = window.requestAnimationFrame(animate)
}

watch(
  () => props.typingPulse,
  (next, prev) => {
    if (next === prev || !snowStore.enabled) return
    lastWarmActivityTs = performance.now()
    frostTargetFloor = Math.max(0.05, frostLevel - 0.085)
  }
)

watch(
  () => props.sendPulse,
  (next, prev) => {
    if (next === prev || !snowStore.enabled) return
    lastWarmActivityTs = performance.now()
    frostTargetFloor = Math.max(0.04, frostLevel - 0.28)
  }
)

const handleVisibilityChange = (): void => {
  pageHidden = document.visibilityState === 'hidden'
  if (!pageHidden) lastTs = 0
}

onMounted(() => {
  reducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false
  // Start with a very faint whisper of corner frost when snow is active so user immediately feels winter ambiance
  frostLevel = snowStore.enabled ? 0.16 : 0
  frostTargetFloor = frostLevel
  syncSize()

  if (hostRef.value && typeof ResizeObserver !== 'undefined') {
    resizeObserver = new ResizeObserver(() => {
      syncSize()
    })
    resizeObserver.observe(hostRef.value)
  }

  window.addEventListener('pointermove', handlePointerMove, { passive: true })
  document.addEventListener('visibilitychange', handleVisibilityChange)

  lastTs = 0
  rafId = window.requestAnimationFrame(animate)
})

onUnmounted(() => {
  if (rafId !== null) window.cancelAnimationFrame(rafId)
  resizeObserver?.disconnect()
  window.removeEventListener('pointermove', handlePointerMove)
  document.removeEventListener('visibilitychange', handleVisibilityChange)
})
</script>

<template>
  <div
    ref="hostRef"
    class="pointer-events-none absolute inset-0 z-10 overflow-hidden rounded-3xl"
    aria-hidden="true"
  >
    <canvas
      ref="canvasRef"
      data-composer-frost
      :data-frost-level="exposedLevel"
      class="block h-full w-full"
    />
  </div>
</template>
