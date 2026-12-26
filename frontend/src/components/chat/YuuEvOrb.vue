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
  accent: boolean
  sparkle: boolean
  x: number
  y: number
}

interface ClickWave {
  radius: number
  maxRadius: number
  alpha: number
}

const LOGICAL_SIZE = 248
const CENTER = LOGICAL_SIZE / 2
const CORE_RADIUS = 58
const PARTICLE_COUNT = 58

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
    // Calm inner clearance around the central "Y" emblem
    const baseRadius = 20 + Math.sqrt(ratio) * (CORE_RADIUS - 22)
    const angle = (i * 2.399963229728653) % (Math.PI * 2)
    const dir = i % 3 === 0 ? -1 : 1
    particles.push({
      angle,
      baseRadius,
      radiusDrift: 1.8 + (i % 5) * 0.9,
      angularSpeed: dir * (0.14 + (i % 7) * 0.042),
      driftSpeed: 0.72 + (i % 4) * 0.3,
      phase: i * 1.17,
      size: 0.85 + (i % 4) * 0.38,
      alpha: 0.24 + ((i * 19) % 10) * 0.056,
      accent: i % 3 === 0,
      sparkle: i % 9 === 2,
      x: CENTER + Math.cos(angle) * baseRadius,
      y: CENTER + Math.sin(angle) * baseRadius,
    })
  }
}

const spawnClickWave = (initialAlpha = 0.38): void => {
  if (clickWaves.length > 5) {
    clickWaves.shift()
  }
  clickWaves.push({
    radius: CORE_RADIUS - 3,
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
  pulseEnergy = Math.min(1.4, pulseEnergy + 0.95)
  spawnClickWave(0.46)
}

watch(
  () => props.typingPulse,
  (next, prev) => {
    if (next !== prev) {
      pulseEnergy = Math.min(1.25, pulseEnergy + 0.44)
      if (next % 4 === 1) {
        spawnClickWave(0.26)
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
  strokeStyle: string | CanvasGradient,
  lineWidth: number,
  ptrAngle: number,
  ptrStrength: number,
  glowColor?: string,
  glowBlur = 0
): void => {
  const steps = 128
  ctx.save()
  ctx.beginPath()
  for (let i = 0; i <= steps; i++) {
    const theta = (i / steps) * Math.PI * 2
    const wave1 = Math.sin(theta * 3 + t * 1.35 + phaseOffset) * 2.15
    const wave2 = Math.cos(theta * 5 - t * 0.95 + phaseOffset * 1.4) * 1.15
    const wave3 = Math.sin(theta * 2 - t * 0.65) * 0.95

    let angleDelta = theta - ptrAngle
    while (angleDelta > Math.PI) angleDelta -= Math.PI * 2
    while (angleDelta < -Math.PI) angleDelta += Math.PI * 2
    const ptrBulge = Math.exp(-(angleDelta * angleDelta) * 3.2) * 4.0 * ptrStrength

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
  if (glowColor && glowBlur > 0) {
    ctx.shadowColor = glowColor
    ctx.shadowBlur = glowBlur
  }
  ctx.strokeStyle = strokeStyle
  ctx.lineWidth = lineWidth
  ctx.stroke()
  ctx.restore()
}

const drawSatelliteOrbit = (
  ctx: CanvasRenderingContext2D,
  rx: number,
  ry: number,
  tiltRad: number,
  orbitAngle: number,
  trackStroke: string,
  dotColor: string,
  glowColor: string,
  dotRadius: number
): void => {
  ctx.save()
  ctx.translate(CENTER, CENTER)
  ctx.rotate(tiltRad)

  // Hairline tilted astral ellipse
  ctx.beginPath()
  ctx.ellipse(0, 0, rx, ry, 0, 0, Math.PI * 2)
  ctx.strokeStyle = trackStroke
  ctx.lineWidth = 0.7
  ctx.stroke()

  // Orbiting starlight mote + subtle trailing arc
  const sx = Math.cos(orbitAngle) * rx
  const sy = Math.sin(orbitAngle) * ry

  // Short luminous wake behind satellite
  ctx.beginPath()
  ctx.ellipse(0, 0, rx, ry, 0, orbitAngle - 0.34, orbitAngle)
  ctx.strokeStyle = dotColor
  ctx.lineWidth = 1.25
  ctx.stroke()

  ctx.shadowColor = glowColor
  ctx.shadowBlur = 8
  ctx.beginPath()
  ctx.arc(sx, sy, dotRadius, 0, Math.PI * 2)
  ctx.fillStyle = dotColor
  ctx.fill()

  ctx.restore()
}

const renderFrame = (now: number): void => {
  const canvas = canvasRef.value
  if (!canvas) return
  const ctx = canvas.getContext('2d')
  if (!ctx) return

  // Self-healing DPR & transform sync every frame (prevents drift on zoom, HMR, or GPU context reset)
  const dpr = Math.min(window.devicePixelRatio || 1, 2.5)
  const targetPx = Math.round(LOGICAL_SIZE * dpr)
  if (canvas.width !== targetPx || canvas.height !== targetPx) {
    canvas.width = targetPx
    canvas.height = targetPx
  }
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0)

  const dt = lastFrameTime > 0 ? Math.min(0.05, (now - lastFrameTime) / 1000) : 0.016
  lastFrameTime = now

  const targetEnergy = props.active ? 1 : 0
  const targetHover = pointerInside ? 1 : 0
  energy += (targetEnergy - energy) * Math.min(1, dt * 4.5)
  hoverEnergy += (targetHover - hoverEnergy) * Math.min(1, dt * 6.0)
  pulseEnergy = Math.max(0, pulseEnergy - dt * 1.6)

  const speedMultiplier = reducedMotion
    ? 0.15
    : 1 + energy * 0.55 + hoverEnergy * 0.35 + pulseEnergy * 0.85
  simTime += dt * speedMultiplier

  const isDark = themeStore.resolvedTheme === 'dark'
  // Restrained Cool Silver-White + Starlight Ice-Blue (matching Yuu-Sparklence)
  const primaryRgb = isDark ? '241, 245, 249' : '30, 41, 59'
  const iceRgb = isDark ? '186, 230, 253' : '56, 130, 190'
  const deepAccentRgb = isDark ? '125, 211, 252' : '71, 85, 105'

  ctx.clearRect(0, 0, LOGICAL_SIZE, LOGICAL_SIZE)

  // 1. Volumetric Starlight Nebula Halo & Drifting Inner Cloud
  const outerGlowR = CORE_RADIUS + 46 + energy * 8 + pulseEnergy * 6
  const outerGrad = ctx.createRadialGradient(CENTER, CENTER, 4, CENTER, CENTER, outerGlowR)
  const baseGlow = (isDark ? 0.14 : 0.095) + energy * 0.055 + hoverEnergy * 0.035 + pulseEnergy * 0.045
  outerGrad.addColorStop(0, `rgba(${iceRgb}, ${baseGlow.toFixed(3)})`)
  outerGrad.addColorStop(0.45, `rgba(${primaryRgb}, ${(baseGlow * 0.42).toFixed(3)})`)
  outerGrad.addColorStop(0.75, `rgba(${deepAccentRgb}, ${(baseGlow * 0.16).toFixed(3)})`)
  outerGrad.addColorStop(1, `rgba(${iceRgb}, 0)`)
  ctx.fillStyle = outerGrad
  ctx.beginPath()
  ctx.arc(CENTER, CENTER, outerGlowR, 0, Math.PI * 2)
  ctx.fill()

  // Subtle off-center drifting ice-silver volumetric highlight inside the orb
  const driftX = CENTER + Math.cos(simTime * 0.42) * 14
  const driftY = CENTER + Math.sin(simTime * 0.36) * 12
  const driftGrad = ctx.createRadialGradient(driftX, driftY, 2, driftX, driftY, CORE_RADIUS * 0.92)
  const driftAlpha = (isDark ? 0.13 : 0.08) + energy * 0.05 + pulseEnergy * 0.04
  driftGrad.addColorStop(0, `rgba(${iceRgb}, ${driftAlpha.toFixed(3)})`)
  driftGrad.addColorStop(0.65, `rgba(${deepAccentRgb}, ${(driftAlpha * 0.25).toFixed(3)})`)
  driftGrad.addColorStop(1, `rgba(${iceRgb}, 0)`)
  ctx.fillStyle = driftGrad
  ctx.beginPath()
  ctx.arc(CENTER, CENTER, CORE_RADIUS, 0, Math.PI * 2)
  ctx.fill()

  // 2. Concentric Breathing Outward Ripples (3 staggered starlight rings)
  const rippleCount = 3
  for (let i = 0; i < rippleCount; i++) {
    const progress = (simTime * 0.21 + i / rippleCount) % 1
    const rippleRadius = CORE_RADIUS - 1 + progress * (LOGICAL_SIZE / 2 - CORE_RADIUS - 5)
    const fade = Math.sin(progress * Math.PI)
    const alpha = fade * ((isDark ? 0.21 : 0.14) + energy * 0.09 + hoverEnergy * 0.06)
    ctx.beginPath()
    ctx.arc(CENTER, CENTER, rippleRadius, 0, Math.PI * 2)
    ctx.strokeStyle = i % 2 === 0
      ? `rgba(${iceRgb}, ${alpha.toFixed(3)})`
      : `rgba(${primaryRgb}, ${(alpha * 0.82).toFixed(3)})`
    ctx.lineWidth = 0.85
    ctx.stroke()
  }

  // Interactive click / typing impulse shockwaves
  for (let i = clickWaves.length - 1; i >= 0; i--) {
    const wave = clickWaves[i]
    if (!wave) continue
    wave.radius += dt * 84
    wave.alpha -= dt * 0.5
    if (wave.alpha <= 0.005 || wave.radius >= wave.maxRadius) {
      clickWaves.splice(i, 1)
      continue
    }
    ctx.beginPath()
    ctx.arc(CENTER, CENTER, wave.radius, 0, Math.PI * 2)
    ctx.strokeStyle = `rgba(${iceRgb}, ${wave.alpha.toFixed(3)})`
    ctx.lineWidth = 1.15
    ctx.stroke()
  }

  // 3. Delicate Tilted Astral Satellite Orbits (Back-to-front subtle depth)
  const orbitAlpha = (isDark ? 0.14 : 0.11) + energy * 0.07 + hoverEnergy * 0.05
  drawSatelliteOrbit(
    ctx,
    CORE_RADIUS + 23,
    CORE_RADIUS * 0.52,
    -0.44,
    simTime * 0.52,
    `rgba(${iceRgb}, ${orbitAlpha.toFixed(3)})`,
    `rgba(${isDark ? '224, 242, 254' : '56, 130, 190'}, ${(0.72 + energy * 0.24).toFixed(3)})`,
    `rgba(${iceRgb}, 0.85)`,
    2.1
  )
  drawSatelliteOrbit(
    ctx,
    CORE_RADIUS + 18,
    CORE_RADIUS * 0.44,
    0.56,
    -simTime * 0.41 + 2.2,
    `rgba(${primaryRgb}, ${(orbitAlpha * 0.78).toFixed(3)})`,
    `rgba(${primaryRgb}, ${(0.64 + energy * 0.24).toFixed(3)})`,
    `rgba(${primaryRgb}, 0.7)`,
    1.65
  )

  // Pointer polar projection for organic ring & particle micro-interaction
  const dxPtr = pointerX - CENTER
  const dyPtr = pointerY - CENTER
  const ptrAngle = Math.atan2(dyPtr, dxPtr)
  const ptrDist = Math.hypot(dxPtr, dyPtr)
  const ptrStrength = hoverEnergy * Math.max(0.25, 1 - ptrDist / (LOGICAL_SIZE * 0.65))

  // 4. Dual Organic Fluid Boundary Waves with Rotating Silver-Ice Gradient
  const ampScale = 0.74 + energy * 0.44 + hoverEnergy * 0.3 + pulseEnergy * 0.56
  const breatheOffset = Math.sin(simTime * 1.4) * 1.65

  const gAngle = simTime * 0.5
  const gx1 = CENTER + Math.cos(gAngle) * (CORE_RADIUS + 8)
  const gy1 = CENTER + Math.sin(gAngle) * (CORE_RADIUS + 8)
  const gx2 = CENTER - Math.cos(gAngle) * (CORE_RADIUS + 8)
  const gy2 = CENTER - Math.sin(gAngle) * (CORE_RADIUS + 8)

  const ringGrad1 = ctx.createLinearGradient(gx1, gy1, gx2, gy2)
  const ring1Alpha = (isDark ? 0.52 : 0.36) + energy * 0.18 + pulseEnergy * 0.14
  ringGrad1.addColorStop(0, `rgba(${primaryRgb}, ${Math.min(0.95, ring1Alpha).toFixed(3)})`)
  ringGrad1.addColorStop(0.5, `rgba(${iceRgb}, ${Math.min(0.95, ring1Alpha * 0.92).toFixed(3)})`)
  ringGrad1.addColorStop(1, `rgba(${primaryRgb}, ${(ring1Alpha * 0.42).toFixed(3)})`)

  drawOrganicRing(
    ctx,
    CORE_RADIUS + breatheOffset,
    ampScale,
    simTime,
    0,
    ringGrad1,
    1.35,
    ptrAngle,
    ptrStrength,
    `rgba(${iceRgb}, ${isDark ? 0.42 : 0.22})`,
    isDark ? 8 + energy * 5 + pulseEnergy * 6 : 4
  )

  drawOrganicRing(
    ctx,
    CORE_RADIUS + 5.8 - breatheOffset * 0.7,
    ampScale * 1.16,
    simTime * 0.85,
    2.1,
    `rgba(${iceRgb}, ${((isDark ? 0.26 : 0.19) + energy * 0.12).toFixed(3)})`,
    0.95,
    ptrAngle,
    ptrStrength * 0.75
  )

  // 5. Inner Circular Starlight Constellation Clipped Softly Inside the Orb
  ctx.save()
  ctx.beginPath()
  ctx.arc(CENTER, CENTER, CORE_RADIUS + 3, 0, Math.PI * 2)
  ctx.clip()

  const particleRate = reducedMotion ? 0.1 : 1 + energy * 0.75 + hoverEnergy * 0.42 + pulseEnergy * 0.9
  for (let i = 0; i < particles.length; i++) {
    const p = particles[i]
    if (!p) continue
    p.angle += p.angularSpeed * dt * particleRate
    const radialWave = Math.sin(simTime * p.driftSpeed + p.phase) * p.radiusDrift
    const curRadius = Math.min(CORE_RADIUS - 3, Math.max(16, p.baseRadius + radialWave + pulseEnergy * 2.4))
    let tx = CENTER + Math.cos(p.angle) * curRadius
    let ty = CENTER + Math.sin(p.angle) * curRadius

    if (hoverEnergy > 0.01) {
      const mx = pointerX - tx
      const my = pointerY - ty
      const dist = Math.hypot(mx, my)
      if (dist > 4 && dist < 72) {
        const pull = (1 - dist / 72) * 10.5 * hoverEnergy
        tx += (mx / dist) * pull
        ty += (my / dist) * pull
      }
    }

    p.x += (tx - p.x) * Math.min(1, dt * 10)
    p.y += (ty - p.y) * Math.min(1, dt * 10)
  }

  // Constellation Filaments (Silver-Ice Gradient)
  const maxLinkDist = 25
  ctx.lineWidth = 0.65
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
        const linkAlpha = ratio * ((isDark ? 0.18 : 0.13) + energy * 0.07 + hoverEnergy * 0.06)
        const lineRgb = a.accent || b.accent ? iceRgb : primaryRgb
        ctx.beginPath()
        ctx.moveTo(a.x, a.y)
        ctx.lineTo(b.x, b.y)
        ctx.strokeStyle = `rgba(${lineRgb}, ${linkAlpha.toFixed(3)})`
        ctx.stroke()
      }
    }
  }

  // Crisp Luminous Star Particles (With Soft Glow on Accent Stars)
  for (let i = 0; i < particles.length; i++) {
    const p = particles[i]
    if (!p) continue
    const twinkle = 0.7 + 0.3 * Math.sin(simTime * 2.3 + p.phase)
    const alpha = Math.min(0.98, p.alpha * twinkle * (1 + energy * 0.3 + pulseEnergy * 0.28))
    const pRgb = p.accent ? iceRgb : primaryRgb

    if (p.sparkle) {
      ctx.beginPath()
      ctx.arc(p.x, p.y, p.size * 2.4, 0, Math.PI * 2)
      ctx.fillStyle = `rgba(${iceRgb}, ${(alpha * 0.22).toFixed(3)})`
      ctx.fill()
    }

    ctx.beginPath()
    ctx.arc(p.x, p.y, p.size, 0, Math.PI * 2)
    ctx.fillStyle = `rgba(${pRgb}, ${alpha.toFixed(3)})`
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
  window.addEventListener('resize', setupCanvas)
  lastFrameTime = 0
  rafId = window.requestAnimationFrame(renderFrame)
})

onUnmounted(() => {
  window.removeEventListener('resize', setupCanvas)
  if (rafId !== null) {
    window.cancelAnimationFrame(rafId)
    rafId = null
  }
})
</script>

<template>
  <div
    class="group relative flex shrink-0 cursor-pointer select-none items-center justify-center"
    :style="{ width: `${LOGICAL_SIZE}px`, height: `${LOGICAL_SIZE}px` }"
    @mousemove="handlePointerMove"
    @mouseleave="handlePointerLeave"
    @click="handleOrbClick"
  >
    <canvas
      ref="canvasRef"
      class="block"
      :style="{ width: `${LOGICAL_SIZE}px`, height: `${LOGICAL_SIZE}px` }"
      aria-hidden="true"
    />

    <!-- Centered Metallic Silver-Ice Capital Y Core Emblem -->
    <div
      :class="[
        'pointer-events-none absolute inset-0 flex items-center justify-center transition-transform duration-500 ease-out',
        hovered || active ? 'scale-[1.06]' : 'scale-100',
      ]"
    >
      <svg
        class="h-12 w-12 transition-all duration-300 drop-shadow-[0_0_12px_rgba(56,130,190,0.2)] dark:drop-shadow-[0_0_18px_rgba(186,230,253,0.42)]"
        viewBox="0 0 48 48"
        fill="none"
        aria-label="YuuEv"
      >
        <defs>
          <linearGradient id="orbYDark" x1="12" y1="9" x2="36" y2="40" gradientUnits="userSpaceOnUse">
            <stop offset="0%" stop-color="#ffffff" />
            <stop offset="48%" stop-color="#e0f2fe" />
            <stop offset="100%" stop-color="#94a3b8" />
          </linearGradient>
          <linearGradient id="orbYLight" x1="12" y1="9" x2="36" y2="40" gradientUnits="userSpaceOnUse">
            <stop offset="0%" stop-color="#0f172a" />
            <stop offset="55%" stop-color="#1e293b" />
            <stop offset="100%" stop-color="#3b6e9c" />
          </linearGradient>
        </defs>
        <path
          d="M12.5 10.5L24 25.2L35.5 10.5"
          :stroke="themeStore.resolvedTheme === 'dark' ? 'url(#orbYDark)' : 'url(#orbYLight)'"
          stroke-width="2.75"
          stroke-linecap="round"
          stroke-linejoin="round"
        />
        <line
          x1="24"
          y1="25.2"
          x2="24"
          y2="38.5"
          :stroke="themeStore.resolvedTheme === 'dark' ? 'url(#orbYDark)' : 'url(#orbYLight)'"
          stroke-width="2.75"
          stroke-linecap="round"
        />
      </svg>
    </div>
  </div>
</template>
