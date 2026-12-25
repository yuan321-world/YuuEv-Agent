<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { useThemeStore } from '@/stores/theme'

const props = withDefaults(
  defineProps<{
    active?: boolean
    typingPulse?: number
  }>(),
  {
    active: false,
    typingPulse: 0,
  }
)

const themeStore = useThemeStore()
const canvasRef = ref<HTMLCanvasElement | null>(null)
const hovered = ref(false)

interface OrbParticle {
  angle: number
  baseRadius: number
  radiusDrift: number
  angularSpeed: number
  driftSpeed: number
  phase: number
  size: number
  alpha: number
  x: number
  y: number
}

interface ClickWave {
  radius: number
  maxRadius: number
  alpha: number
}

const LOGICAL_SIZE = 224
const CENTER = LOGICAL_SIZE / 2
const CORE_RADIUS = 56
const PARTICLE_COUNT = 54

let rafId: number | null = null
let lastFrameTime = 0
let simTime = 0
let energy = 0
let hoverEnergy = 0
let pulseEnergy = 0
let pointerX = CENTER
let pointerY = CENTER
let pointerInside = false
let reducedMotion = false

const particles: OrbParticle[] = []
const clickWaves: ClickWave[] = []

const initParticles = (): void => {
  particles.length = 0
  for (let i = 0; i < PARTICLE_COUNT; i++) {
    const ratio = (i + 0.5) / PARTICLE_COUNT
    // Keep a calm inner breathing clearance around the central "Y"
    const baseRadius = 19 + Math.sqrt(ratio) * (CORE_RADIUS - 21)
    const angle = (i * 2.399963229728653) % (Math.PI * 2) // golden-angle distribution
    const dir = i % 3 === 0 ? -1 : 1
    particles.push({
      angle,
      baseRadius,
      radiusDrift: 1.8 + (i % 5) * 0.9,
      angularSpeed: dir * (0.14 + (i % 7) * 0.045),
      driftSpeed: 0.7 + (i % 4) * 0.32,
      phase: i * 1.17,
      size: 0.85 + (i % 4) * 0.38,
      alpha: 0.22 + ((i * 19) % 10) * 0.055,
      x: CENTER + Math.cos(angle) * baseRadius,
      y: CENTER + Math.sin(angle) * baseRadius,
    })
  }
}

const spawnClickWave = (initialAlpha = 0.32): void => {
  if (clickWaves.length > 5) {
    clickWaves.shift()
  }
  clickWaves.push({
    radius: CORE_RADIUS - 4,
    maxRadius: LOGICAL_SIZE / 2 - 6,
    alpha: initialAlpha,
  })
}

const handlePointerMove = (event: MouseEvent): void => {
  const el = canvasRef.value
  if (!el) return
  const rect = el.getBoundingClientRect()
  pointerX = ((event.clientX - rect.left) / rect.width) * LOGICAL_SIZE
  pointerY = ((event.clientY - rect.top) / rect.height) * LOGICAL_SIZE
  pointerInside = true
  hovered.value = true
}

const handlePointerLeave = (): void => {
  pointerInside = false
  hovered.value = false
}

const handleOrbClick = (): void => {
  pulseEnergy = Math.min(1.4, pulseEnergy + 0.9)
  spawnClickWave(0.4)
}

watch(
  () => props.typingPulse,
  (next, prev) => {
    if (next !== prev) {
      pulseEnergy = Math.min(1.2, pulseEnergy + 0.42)
      if (next % 4 === 1) {
        spawnClickWave(0.22)
      }
    }
  }
)

const drawOrganicRing = (
  ctx: CanvasRenderingContext2D,
  baseR: number,
  ampScale: number,
  t: number,
  phaseOffset: number,
  strokeStyle: string,
  lineWidth: number,
  ptrAngle: number,
  ptrStrength: number
): void => {
  const steps = 128
  ctx.beginPath()
  for (let i = 0; i <= steps; i++) {
    const theta = (i / steps) * Math.PI * 2
    const wave1 = Math.sin(theta * 3 + t * 1.35 + phaseOffset) * 2.1
    const wave2 = Math.cos(theta * 5 - t * 0.95 + phaseOffset * 1.4) * 1.15
    const wave3 = Math.sin(theta * 2 - t * 0.65) * 0.95

    // Subtle pointer attraction bulge along angular proximity
    let angleDelta = theta - ptrAngle
    while (angleDelta > Math.PI) angleDelta -= Math.PI * 2
    while (angleDelta < -Math.PI) angleDelta += Math.PI * 2
    const ptrBulge = Math.exp(-(angleDelta * angleDelta) * 3.2) * 3.8 * ptrStrength

    const r = baseR + (wave1 + wave2 + wave3) * ampScale + ptrBulge
    const x = CENTER + Math.cos(theta) * r
    const y = CENTER + Math.sin(theta) * r
    if (i === 0) {
      ctx.moveTo(x, y)
    } else {
      ctx.lineTo(x, y)
    }
  }
  ctx.closePath()
  ctx.strokeStyle = strokeStyle
  ctx.lineWidth = lineWidth
  ctx.stroke()
}

const renderFrame = (now: number): void => {
  const canvas = canvasRef.value
  if (!canvas) return
  const ctx = canvas.getContext('2d')
  if (!ctx) return

  const dt = lastFrameTime > 0 ? Math.min(0.05, (now - lastFrameTime) / 1000) : 0.016
  lastFrameTime = now

  const targetEnergy = props.active ? 1 : 0
  const targetHover = pointerInside ? 1 : 0
  energy += (targetEnergy - energy) * Math.min(1, dt * 4.5)
  hoverEnergy += (targetHover - hoverEnergy) * Math.min(1, dt * 6.0)
  pulseEnergy = Math.max(0, pulseEnergy - dt * 1.65)

  const speedMultiplier = reducedMotion
    ? 0.15
    : 1 + energy * 0.55 + hoverEnergy * 0.35 + pulseEnergy * 0.85
  simTime += dt * speedMultiplier

  const isDark = themeStore.resolvedTheme === 'dark'
  // Monochrome silver-white (dark mode) vs soft charcoal ink (light mode)
  const rgb = isDark ? '244, 244, 245' : '24, 24, 27'
  const softRgb = isDark ? '212, 212, 216' : '82, 82, 91'

  ctx.clearRect(0, 0, LOGICAL_SIZE, LOGICAL_SIZE)

  // 1. Subtle ambient inner mist glow
  const glowRadius = CORE_RADIUS + 26 + energy * 6 + pulseEnergy * 4
  const glowGrad = ctx.createRadialGradient(CENTER, CENTER, 6, CENTER, CENTER, glowRadius)
  const coreGlowAlpha = (isDark ? 0.09 : 0.055) + energy * 0.04 + pulseEnergy * 0.03
  glowGrad.addColorStop(0, `rgba(${rgb}, ${coreGlowAlpha.toFixed(3)})`)
  glowGrad.addColorStop(0.58, `rgba(${softRgb}, ${(coreGlowAlpha * 0.42).toFixed(3)})`)
  glowGrad.addColorStop(1, `rgba(${rgb}, 0)`)
  ctx.fillStyle = glowGrad
  ctx.beginPath()
  ctx.arc(CENTER, CENTER, glowRadius, 0, Math.PI * 2)
  ctx.fill()

  // 2. Concentric breathing outward ripples (3 staggered rings)
  const rippleCount = 3
  for (let i = 0; i < rippleCount; i++) {
    const progress = (simTime * 0.22 + i / rippleCount) % 1
    const rippleRadius = CORE_RADIUS - 2 + progress * (LOGICAL_SIZE / 2 - CORE_RADIUS - 4)
    const fade = Math.sin(progress * Math.PI)
    const alpha = fade * ((isDark ? 0.17 : 0.13) + energy * 0.08 + hoverEnergy * 0.05)
    ctx.beginPath()
    ctx.arc(CENTER, CENTER, rippleRadius, 0, Math.PI * 2)
    ctx.strokeStyle = `rgba(${rgb}, ${alpha.toFixed(3)})`
    ctx.lineWidth = 0.9
    ctx.stroke()
  }

  // Interactive click / typing impulse shockwaves
  for (let i = clickWaves.length - 1; i >= 0; i--) {
    const wave = clickWaves[i]
    if (!wave) continue
    wave.radius += dt * 78
    wave.alpha -= dt * 0.48
    if (wave.alpha <= 0.005 || wave.radius >= wave.maxRadius) {
      clickWaves.splice(i, 1)
      continue
    }
    ctx.beginPath()
    ctx.arc(CENTER, CENTER, wave.radius, 0, Math.PI * 2)
    ctx.strokeStyle = `rgba(${rgb}, ${wave.alpha.toFixed(3)})`
    ctx.lineWidth = 1.1
    ctx.stroke()
  }

  // Pointer polar projection for organic ring & particle micro-interaction
  const dxPtr = pointerX - CENTER
  const dyPtr = pointerY - CENTER
  const ptrAngle = Math.atan2(dyPtr, dxPtr)
  const ptrDist = Math.hypot(dxPtr, dyPtr)
  const ptrStrength = hoverEnergy * Math.max(0.25, 1 - ptrDist / (LOGICAL_SIZE * 0.65))

  // 3. Dual organic fluid boundary waves
  const ampScale = 0.72 + energy * 0.42 + hoverEnergy * 0.28 + pulseEnergy * 0.55
  const breatheOffset = Math.sin(simTime * 1.4) * 1.6
  drawOrganicRing(
    ctx,
    CORE_RADIUS + breatheOffset,
    ampScale,
    simTime,
    0,
    `rgba(${rgb}, ${(isDark ? 0.36 : 0.28) + energy * 0.14 + pulseEnergy * 0.1})`,
    1.25,
    ptrAngle,
    ptrStrength
  )
  drawOrganicRing(
    ctx,
    CORE_RADIUS + 5.5 - breatheOffset * 0.7,
    ampScale * 1.15,
    simTime * 0.85,
    2.1,
    `rgba(${softRgb}, ${(isDark ? 0.2 : 0.15) + energy * 0.09})`,
    0.9,
    ptrAngle,
    ptrStrength * 0.75
  )

  // 4. Inner circular particle constellation clipped softly inside the orb
  ctx.save()
  ctx.beginPath()
  ctx.arc(CENTER, CENTER, CORE_RADIUS + 4, 0, Math.PI * 2)
  ctx.clip()

  const particleRate = reducedMotion ? 0.1 : 1 + energy * 0.75 + hoverEnergy * 0.4 + pulseEnergy * 0.9
  for (let i = 0; i < particles.length; i++) {
    const p = particles[i]
    if (!p) continue
    p.angle += p.angularSpeed * dt * particleRate
    const radialWave = Math.sin(simTime * p.driftSpeed + p.phase) * p.radiusDrift
    const curRadius = Math.min(CORE_RADIUS - 3, Math.max(15, p.baseRadius + radialWave + pulseEnergy * 2.4))
    let tx = CENTER + Math.cos(p.angle) * curRadius
    let ty = CENTER + Math.sin(p.angle) * curRadius

    // Gentle magnetic pull / swirl toward cursor when hovering the orb
    if (hoverEnergy > 0.01) {
      const mx = pointerX - tx
      const my = pointerY - ty
      const dist = Math.hypot(mx, my)
      if (dist > 4 && dist < 68) {
        const pull = (1 - dist / 68) * 9.5 * hoverEnergy
        tx += (mx / dist) * pull
        ty += (my / dist) * pull
      }
    }

    p.x += (tx - p.x) * Math.min(1, dt * 10)
    p.y += (ty - p.y) * Math.min(1, dt * 10)
  }

  // Whisper-thin constellation filaments between close particles
  const maxLinkDist = 23
  ctx.lineWidth = 0.6
  for (let i = 0; i < particles.length; i++) {
    const a = particles[i]
    if (!a) continue
    for (let j = i + 1; j < particles.length; j++) {
      const b = particles[j]
      if (!b) continue
      const dx = a.x - b.x
      const dy = a.y - b.y
      const distSq = dx * dx + dy * dy
      if (distSq < maxLinkDist * maxLinkDist) {
        const ratio = 1 - Math.sqrt(distSq) / maxLinkDist
        const linkAlpha = ratio * ((isDark ? 0.14 : 0.11) + energy * 0.06 + hoverEnergy * 0.05)
        ctx.beginPath()
        ctx.moveTo(a.x, a.y)
        ctx.lineTo(b.x, b.y)
        ctx.strokeStyle = `rgba(${rgb}, ${linkAlpha.toFixed(3)})`
        ctx.stroke()
      }
    }
  }

  // Draw crisp luminous particles
  for (let i = 0; i < particles.length; i++) {
    const p = particles[i]
    if (!p) continue
    const twinkle = 0.72 + 0.28 * Math.sin(simTime * 2.2 + p.phase)
    const alpha = Math.min(0.95, p.alpha * twinkle * (1 + energy * 0.28 + pulseEnergy * 0.25))
    ctx.beginPath()
    ctx.arc(p.x, p.y, p.size, 0, Math.PI * 2)
    ctx.fillStyle = `rgba(${rgb}, ${alpha.toFixed(3)})`
    ctx.fill()
  }

  ctx.restore()

  rafId = window.requestAnimationFrame(renderFrame)
}

const setupCanvas = (): void => {
  const canvas = canvasRef.value
  if (!canvas) return
  const dpr = Math.min(window.devicePixelRatio || 1, 2.5)
  canvas.width = Math.round(LOGICAL_SIZE * dpr)
  canvas.height = Math.round(LOGICAL_SIZE * dpr)
  const ctx = canvas.getContext('2d')
  if (ctx) {
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  }
}

onMounted(() => {
  reducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false
  initParticles()
  setupCanvas()
  lastFrameTime = 0
  rafId = window.requestAnimationFrame(renderFrame)
})

onUnmounted(() => {
  if (rafId !== null) {
    window.cancelAnimationFrame(rafId)
    rafId = null
  }
})
</script>

<template>
  <div
    class="group relative flex h-[224px] w-[224px] cursor-pointer select-none items-center justify-center"
    @mousemove="handlePointerMove"
    @mouseleave="handlePointerLeave"
    @click="handleOrbClick"
  >
    <canvas
      ref="canvasRef"
      class="h-[224px] w-[224px]"
      aria-hidden="true"
    />

    <!-- Centered Minimalist Capital Y Core Emblem -->
    <div
      :class="[
        'pointer-events-none absolute inset-0 flex items-center justify-center transition-transform duration-500 ease-out',
        hovered || active ? 'scale-[1.05]' : 'scale-100',
      ]"
    >
      <svg
        class="h-11 w-11 text-neutral-900 drop-shadow-[0_0_12px_rgba(24,24,27,0.14)] transition-opacity duration-300 dark:text-neutral-50 dark:drop-shadow-[0_0_16px_rgba(255,255,255,0.28)]"
        viewBox="0 0 48 48"
        fill="none"
        aria-label="YuuEv"
      >
        <path
          d="M12.5 10.5L24 25.2L35.5 10.5"
          stroke="currentColor"
          stroke-width="2.6"
          stroke-linecap="round"
          stroke-linejoin="round"
        />
        <line
          x1="24"
          y1="25.2"
          x2="24"
          y2="38.5"
          stroke="currentColor"
          stroke-width="2.6"
          stroke-linecap="round"
        />
      </svg>
    </div>
  </div>
</template>
