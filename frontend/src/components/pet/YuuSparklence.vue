<script setup lang="ts">
import { computed, ref } from 'vue'

const props = withDefaults(
  defineProps<{
    phase?: 'closed' | 'summoning' | 'sealing'
    x?: number
    y?: number
  }>(),
  {
    phase: 'closed',
    x: 0,
    y: 0,
  }
)

const emit = defineEmits<{
  (e: 'summon'): void
  (e: 'move', x: number, y: number): void
  (e: 'dragEnd'): void
}>()

const WAND_W = 84
const WAND_H = 112

const hovered = ref(false)
const isDragging = ref(false)
const dragTiltDeg = ref(0)

let startClientX = 0
let startClientY = 0
let startPosX = 0
let startPosY = 0
let lastClientX = 0
let moved = false
let suppressClick = false

const isSummoning = computed(() => props.phase === 'summoning')
const isSealing = computed(() => props.phase === 'sealing')
const tooltipBelow = computed(() => props.y < 52)

const clamp = (v: number, lo: number, hi: number): number => Math.min(hi, Math.max(lo, v))

const handlePointerDown = (event: PointerEvent): void => {
  if (event.button !== 0 || props.phase !== 'closed') return
  isDragging.value = true
  moved = false
  suppressClick = false
  startClientX = event.clientX
  startClientY = event.clientY
  lastClientX = event.clientX
  startPosX = props.x
  startPosY = props.y
  ;(event.currentTarget as HTMLElement | null)?.setPointerCapture(event.pointerId)
}

const handlePointerMove = (event: PointerEvent): void => {
  if (!isDragging.value) return
  const dx = event.clientX - startClientX
  const dy = event.clientY - startClientY
  const stepDx = event.clientX - lastClientX
  lastClientX = event.clientX

  if (Math.hypot(dx, dy) > 5) {
    moved = true
  }
  if (!moved) return

  const maxX = Math.max(8, window.innerWidth - WAND_W - 8)
  const maxY = Math.max(8, window.innerHeight - WAND_H - 8)
  const nextX = clamp(startPosX + dx, 8, maxX)
  const nextY = clamp(startPosY + dy, 8, maxY)
  dragTiltDeg.value = clamp(stepDx * 1.1, -16, 16)
  emit('move', nextX, nextY)
}

const handlePointerUp = (): void => {
  if (!isDragging.value) return
  isDragging.value = false
  dragTiltDeg.value = 0
  if (moved) {
    suppressClick = true
    emit('dragEnd')
    window.setTimeout(() => {
      suppressClick = false
    }, 60)
  }
}

const handleClick = (): void => {
  if (suppressClick || moved || props.phase !== 'closed') return
  emit('summon')
}
</script>

<template>
  <div
    class="fixed z-40 select-none"
    :style="{
      left: `${x}px`,
      top: `${y}px`,
      width: `${WAND_W}px`,
      height: `${WAND_H}px`,
    }"
    @mouseenter="hovered = true"
    @mouseleave="hovered = false"
  >
    <!-- Minimal Hover Label (Auto-Flips Below Near Top Edge) -->
    <Transition
      enter-active-class="transition duration-150 ease-out"
      enter-from-class="translate-y-1 opacity-0"
      enter-to-class="translate-y-0 opacity-100"
      leave-active-class="transition duration-100 ease-in"
      leave-from-class="opacity-100"
      leave-to-class="translate-y-1 opacity-0"
    >
      <div
        v-if="hovered && !isDragging && phase === 'closed'"
        :class="[
          'pointer-events-none absolute left-1/2 -translate-x-1/2 whitespace-nowrap rounded-full border border-neutral-200/90 bg-white/95 px-2.5 py-1 text-[11px] font-medium tracking-wide text-neutral-700 shadow-md backdrop-blur-md dark:border-neutral-700/90 dark:bg-surface-elevatedDark/95 dark:text-neutral-200',
          tooltipBelow ? 'top-full mt-1.5' : 'bottom-full mb-1.5',
        ]"
      >
        点击召唤 · 可拖动
      </div>
    </Transition>

    <!-- Sculpted Silver-Wing Yuu-Sparklence Interactive Stage -->
    <button
      type="button"
      :class="[
        'sparklence-btn group relative flex h-[112px] w-[84px] touch-none items-center justify-center rounded-full focus:outline-none',
        isSummoning
          ? 'is-summoning cursor-default'
          : isSealing
            ? 'is-sealing cursor-default'
            : isDragging
              ? 'is-dragging cursor-grabbing'
              : 'is-closed cursor-grab',
      ]"
      title="点击展开 Y 字星翼变身器召唤 Yuu 酱 · 按住拖动位置"
      aria-label="展开 Y 字变身器，召唤 Yuu 酱"
      @pointerdown="handlePointerDown"
      @pointermove="handlePointerMove"
      @pointerup="handlePointerUp"
      @pointercancel="handlePointerUp"
      @click="handleClick"
    >
      <!-- Volumetric Moonlight Back-Aura -->
      <span
        class="sparklence-aura pointer-events-none absolute top-4 h-16 w-16 rounded-full"
        aria-hidden="true"
      />

      <!-- Ultra-Delicate Hairline Optical Ripple During Seal -->
      <span
        v-if="isSealing"
        class="sparklence-ripple-seal pointer-events-none absolute top-[42%] rounded-full"
        aria-hidden="true"
      />

      <!-- Soft Cinematic Anamorphic Lens Flare + Hairline Non-Scaling Optical Ripple -->
      <svg
        v-if="isSummoning"
        class="sparklence-flare pointer-events-none absolute -top-4 h-36 w-36 overflow-visible"
        viewBox="0 0 140 140"
        aria-hidden="true"
      >
        <defs>
          <radialGradient id="yuuSoftBloom" cx="50%" cy="50%" r="50%">
            <stop offset="0%" stop-color="#ffffff" stop-opacity="0.95" />
            <stop offset="22%" stop-color="#e0f2fe" stop-opacity="0.62" />
            <stop offset="56%" stop-color="#cbd5e1" stop-opacity="0.2" />
            <stop offset="100%" stop-color="#94a3b8" stop-opacity="0" />
          </radialGradient>
          <linearGradient id="yuuBeamH" x1="0%" y1="50%" x2="100%" y2="50%">
            <stop offset="0%" stop-color="#ffffff" stop-opacity="0" />
            <stop offset="32%" stop-color="#e0f2fe" stop-opacity="0.55" />
            <stop offset="50%" stop-color="#ffffff" stop-opacity="0.98" />
            <stop offset="68%" stop-color="#e0f2fe" stop-opacity="0.55" />
            <stop offset="100%" stop-color="#ffffff" stop-opacity="0" />
          </linearGradient>
          <linearGradient id="yuuBeamV" x1="50%" y1="0%" x2="50%" y2="100%">
            <stop offset="0%" stop-color="#ffffff" stop-opacity="0" />
            <stop offset="32%" stop-color="#e0f2fe" stop-opacity="0.5" />
            <stop offset="50%" stop-color="#ffffff" stop-opacity="0.96" />
            <stop offset="68%" stop-color="#e0f2fe" stop-opacity="0.5" />
            <stop offset="100%" stop-color="#ffffff" stop-opacity="0" />
          </linearGradient>
        </defs>
        <circle cx="70" cy="64" r="46" fill="url(#yuuSoftBloom)" />
        <circle
          cx="70"
          cy="64"
          r="20"
          fill="none"
          stroke="#e0f2fe"
          stroke-opacity="0.72"
          stroke-width="1"
          vector-effect="non-scaling-stroke"
          class="sparklence-svg-ripple"
        />
        <!-- Sleek Anamorphic Horizontal & Vertical Light Rays -->
        <ellipse cx="70" cy="64" rx="64" ry="1.9" fill="url(#yuuBeamH)" />
        <ellipse cx="70" cy="64" rx="1.7" ry="52" fill="url(#yuuBeamV)" />
        <ellipse cx="70" cy="64" rx="34" ry="1.0" fill="url(#yuuBeamH)" opacity="0.65" transform="rotate(45 70 64)" />
        <ellipse cx="70" cy="64" rx="34" ry="1.0" fill="url(#yuuBeamH)" opacity="0.65" transform="rotate(-45 70 64)" />
      </svg>

      <!-- Fine Floating Starlight Dust Motes -->
      <span v-if="isSummoning" class="pointer-events-none absolute inset-0" aria-hidden="true">
        <span
          v-for="idx in 10"
          :key="idx"
          class="sparklence-dust absolute left-1/2 top-[38%] rounded-full bg-white shadow-[0_0_6px_rgba(224,242,254,0.95)]"
          :style="{
            width: `${idx % 3 === 0 ? 3.5 : 2.2}px`,
            height: `${idx % 3 === 0 ? 3.5 : 2.2}px`,
            '--angle': `${(idx - 1) * 36 + 12}deg`,
            '--dist': `${32 + (idx % 4) * 11}px`,
            '--delay': `${(idx % 5) * 26}ms`,
          }"
        />
      </span>

      <!-- Sculpted Relic SVG: Slender Tapered Silver-Porcelain Wings + Multi-Facet Ice Core -->
      <svg
        class="sparklence-svg relative h-[106px] w-[78px] overflow-visible drop-shadow-[0_8px_16px_rgba(15,23,42,0.18)] dark:drop-shadow-[0_8px_22px_rgba(226,232,240,0.22)]"
        :style="
          isDragging
            ? { transform: `scale(1.05) rotate(${dragTiltDeg.toFixed(1)}deg)` }
            : undefined
        "
        viewBox="0 0 96 136"
        fill="none"
      >
        <defs>
          <!-- Satin Pearl-Platinum Outer Shell (Left Wing) -->
          <linearGradient id="relicPearlL" x1="8%" y1="0%" x2="96%" y2="88%">
            <stop offset="0%" stop-color="#ffffff" />
            <stop offset="28%" stop-color="#f1f5f9" />
            <stop offset="68%" stop-color="#cbd5e1" />
            <stop offset="100%" stop-color="#7c8798" />
          </linearGradient>
          <!-- Satin Pearl-Platinum Outer Shell (Right Wing) -->
          <linearGradient id="relicPearlR" x1="92%" y1="0%" x2="4%" y2="88%">
            <stop offset="0%" stop-color="#ffffff" />
            <stop offset="28%" stop-color="#f1f5f9" />
            <stop offset="68%" stop-color="#cbd5e1" />
            <stop offset="100%" stop-color="#7c8798" />
          </linearGradient>
          <!-- Machined Titanium Recessed Wing Inlay -->
          <linearGradient id="relicTitanium" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" stop-color="#94a3b8" />
            <stop offset="48%" stop-color="#e2e8f0" />
            <stop offset="100%" stop-color="#64748b" />
          </linearGradient>
          <!-- Sculpted Cylindrical Platinum Handle -->
          <linearGradient id="relicStem" x1="0%" y1="0%" x2="100%" y2="0%">
            <stop offset="0%" stop-color="#6b7688" />
            <stop offset="22%" stop-color="#dce2ec" />
            <stop offset="46%" stop-color="#ffffff" />
            <stop offset="74%" stop-color="#b4bece" />
            <stop offset="100%" stop-color="#556072" />
          </linearGradient>
          <!-- Collar Metallic Bevel -->
          <linearGradient id="relicCollar" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" stop-color="#ffffff" />
            <stop offset="45%" stop-color="#cbd5e1" />
            <stop offset="100%" stop-color="#64748b" />
          </linearGradient>
          <!-- Multi-Facet Ice Crystal Core Shaders -->
          <linearGradient id="crystalFacetTL" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" stop-color="#ffffff" />
            <stop offset="100%" stop-color="#e0f2fe" />
          </linearGradient>
          <linearGradient id="crystalFacetTR" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" stop-color="#f0f9ff" />
            <stop offset="100%" stop-color="#bae6fd" />
          </linearGradient>
          <linearGradient id="crystalFacetBL" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" stop-color="#e2e8f0" />
            <stop offset="100%" stop-color="#94a3b8" />
          </linearGradient>
          <linearGradient id="crystalFacetBR" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" stop-color="#bae6fd" />
            <stop offset="100%" stop-color="#64748b" />
          </linearGradient>
          <!-- Slim Energy Filament Glow -->
          <linearGradient id="relicFilament" x1="0%" y1="0%" x2="0%" y2="100%">
            <stop offset="0%" stop-color="#ffffff" />
            <stop offset="45%" stop-color="#bae6fd" />
            <stop offset="100%" stop-color="#e2e8f0" stop-opacity="0.6" />
          </linearGradient>
          <!-- Soft Crystal Halo Filter -->
          <filter id="relicSoftGlow" x="-45%" y="-45%" width="190%" height="190%">
            <feGaussianBlur stdDeviation="2.6" result="blur" />
            <feMerge>
              <feMergeNode in="blur" />
              <feMergeNode in="SourceGraphic" />
            </feMerge>
          </filter>
        </defs>

        <!-- Multi-Faceted Starlight Ice Crystal Core (Nested Between the Silver Wings) -->
        <g class="sparklence-crystal" filter="url(#relicSoftGlow)">
          <!-- Soft Internal Aura -->
          <ellipse cx="48" cy="40" rx="10" ry="18" fill="#e0f2fe" opacity="0.42" />
          <!-- 4 Cut Pavilions Forming a Sculpted Octahedral Gem -->
          <polygon points="48,16 39,40 48,40" fill="url(#crystalFacetTL)" />
          <polygon points="48,16 57,40 48,40" fill="url(#crystalFacetTR)" />
          <polygon points="48,62 39,40 48,40" fill="url(#crystalFacetBL)" />
          <polygon points="48,62 57,40 48,40" fill="url(#crystalFacetBR)" />
          <!-- Central Table Diamond & Specular Cross -->
          <polygon points="48,25 43.2,40 48,54 52.8,40" fill="#ffffff" opacity="0.72" />
          <path
            d="M48 31 L49.1 38.9 L54.5 40 L49.1 41.1 L48 49 L46.9 41.1 L41.5 40 L46.9 38.9 Z"
            fill="#ffffff"
            class="sparklence-core-star"
          />
          <!-- Ultra-Fine Crisp Crystal Edge Highlight -->
          <polygon
            points="48,16 57,40 48,62 39,40"
            stroke="#ffffff"
            stroke-opacity="0.78"
            stroke-width="0.65"
            fill="none"
          />
        </g>

        <!-- Left Sculpted Tapered Silver Wing (Hinges at 45.5, 63 -> Opens into Left Arm of 'Y') -->
        <g class="sparklence-wing-left">
          <!-- Outer Sculpted Ceramic-Silver Blade -->
          <path
            d="M46.6 64 C41.6 61.5 38.4 56.8 37.2 49.5 L35.4 28.5 C34.8 18.8 38.2 10.8 45.2 6.8 C45.8 6.4 46.6 6.9 46.6 7.7 L46.6 64 Z"
            fill="url(#relicPearlL)"
            stroke="#64748b"
            stroke-opacity="0.48"
            stroke-width="0.75"
            stroke-linejoin="round"
          />
          <!-- Recessed Titanium Inner Bevel Channel -->
          <path
            d="M45.2 11.4 C41.2 15.2 39.2 21.8 39.6 29.8 L40.9 48.8 C41.4 53.8 43.1 57.6 45.4 59.8 L45.4 11.4 Z"
            fill="url(#relicTitanium)"
            opacity="0.62"
          />
          <!-- Sharp Mirror Highlight Ridge Along Outer Curve -->
          <path
            d="M44.4 9.2 C39.1 13.6 36.8 20.6 37.4 29.5 L39.0 49.2 C39.8 54.6 41.8 58.6 45.0 61.2"
            stroke="#ffffff"
            stroke-opacity="0.92"
            stroke-width="1.15"
            stroke-linecap="round"
            fill="none"
          />
          <!-- Delicate Astral Relief Chevron Grooves -->
          <path
            d="M38.2 26.5 L44.4 29.8 M38.8 36.2 L44.6 39.4 M39.8 45.8 L44.8 48.6"
            stroke="#475569"
            stroke-opacity="0.34"
            stroke-width="0.8"
            stroke-linecap="round"
          />
          <path
            d="M38.4 27.4 L44.2 30.6 M39.0 37.1 L44.4 40.2"
            stroke="#ffffff"
            stroke-opacity="0.72"
            stroke-width="0.55"
            stroke-linecap="round"
          />
        </g>

        <!-- Right Sculpted Tapered Silver Wing (Hinges at 50.5, 63 -> Opens into Right Arm of 'Y') -->
        <g class="sparklence-wing-right">
          <!-- Outer Sculpted Ceramic-Silver Blade -->
          <path
            d="M49.4 64 C54.4 61.5 57.6 56.8 58.8 49.5 L60.6 28.5 C61.2 18.8 57.8 10.8 50.8 6.8 C50.2 6.4 49.4 6.9 49.4 7.7 L49.4 64 Z"
            fill="url(#relicPearlR)"
            stroke="#64748b"
            stroke-opacity="0.48"
            stroke-width="0.75"
            stroke-linejoin="round"
          />
          <!-- Recessed Titanium Inner Bevel Channel -->
          <path
            d="M50.8 11.4 C54.8 15.2 56.8 21.8 56.4 29.8 L55.1 48.8 C54.6 53.8 52.9 57.6 50.6 59.8 L50.6 11.4 Z"
            fill="url(#relicTitanium)"
            opacity="0.62"
          />
          <!-- Sharp Mirror Highlight Ridge Along Outer Curve -->
          <path
            d="M51.6 9.2 C56.9 13.6 59.2 20.6 58.6 29.5 L57.0 49.2 C56.2 54.6 54.2 58.6 51.0 61.2"
            stroke="#ffffff"
            stroke-opacity="0.88"
            stroke-width="1.15"
            stroke-linecap="round"
            fill="none"
          />
          <!-- Delicate Astral Relief Chevron Grooves -->
          <path
            d="M57.8 26.5 L51.6 29.8 M57.2 36.2 L51.4 39.4 M56.2 45.8 L51.2 48.6"
            stroke="#475569"
            stroke-opacity="0.34"
            stroke-width="0.8"
            stroke-linecap="round"
          />
          <path
            d="M57.6 27.4 L51.8 30.6 M57.0 37.1 L51.6 40.2"
            stroke="#ffffff"
            stroke-opacity="0.68"
            stroke-width="0.55"
            stroke-linecap="round"
          />
        </g>

        <!-- Sculpted Lower Stem & Faceted Spear Pommel (Forms the Slender Vertical Stem of 'Y') -->
        <g>
          <!-- Main Tapered Platinum Cylinder -->
          <path
            d="M41.8 70.5 L54.2 70.5 L52.0 114.5 C51.7 119.2 49.8 123.5 48 128.5 C46.2 123.5 44.3 119.2 44.0 114.5 Z"
            fill="url(#relicStem)"
            stroke="#64748b"
            stroke-opacity="0.45"
            stroke-width="0.7"
            stroke-linejoin="round"
          />
          <!-- Vertical Left Specular Sheen Line -->
          <path
            d="M44.6 73 L46.0 115.5"
            stroke="#ffffff"
            stroke-opacity="0.82"
            stroke-width="1.1"
            stroke-linecap="round"
          />
          <!-- Recessed Central Energy Channel -->
          <rect
            x="46.4"
            y="77.5"
            width="3.2"
            height="28"
            rx="1.6"
            fill="#475569"
            fill-opacity="0.35"
          />
          <!-- Luminous Ice-White Energy Filament -->
          <rect
            x="47.0"
            y="78.5"
            width="2.0"
            height="26"
            rx="1"
            fill="url(#relicFilament)"
            class="sparklence-slot"
          />
          <!-- Precision Sculpted Grip Ring Accents -->
          <path
            d="M42.8 82.5 Q45.0 83.6 46.0 83.6 M53.2 82.5 Q51.0 83.6 50.0 83.6"
            stroke="#475569"
            stroke-opacity="0.38"
            stroke-width="0.85"
            stroke-linecap="round"
          />
          <path
            d="M43.5 99.5 Q45.2 100.4 46.1 100.4 M52.5 99.5 Q50.8 100.4 49.9 100.4"
            stroke="#475569"
            stroke-opacity="0.38"
            stroke-width="0.85"
            stroke-linecap="round"
          />
          <!-- Lower Collar Ring Above Spear Tip -->
          <path
            d="M43.4 112.5 L48 114.6 L52.6 112.5 L52.1 115.6 L48 117.5 L43.9 115.6 Z"
            fill="url(#relicCollar)"
            stroke="#ffffff"
            stroke-opacity="0.65"
            stroke-width="0.5"
          />
        </g>

        <!-- Stepped Astral Wing Collar & Hinge Crown (Sits Cleanly Over Pivot Joint) -->
        <g>
          <!-- Upper Flared Crest Collar -->
          <path
            d="M38.2 63.2 L48 59.0 L57.8 63.2 L55.4 70.8 L48 73.8 L40.6 70.8 Z"
            fill="url(#relicCollar)"
            stroke="#64748b"
            stroke-opacity="0.48"
            stroke-width="0.7"
            stroke-linejoin="round"
          />
          <!-- Crisp Top Rim Specular -->
          <path
            d="M39.2 63.5 L48 59.8 L56.8 63.5"
            stroke="#ffffff"
            stroke-opacity="0.92"
            stroke-width="1"
            stroke-linecap="round"
            fill="none"
          />
          <!-- Center Faceted Activation Jewel -->
          <polygon
            points="48,62.0 51.6,66.2 48,70.4 44.4,66.2"
            fill="url(#crystalFacetTL)"
            stroke="#64748b"
            stroke-opacity="0.45"
            stroke-width="0.6"
            class="sparklence-jewel"
          />
          <polygon
            points="48,63.5 50.0,66.2 48,68.8 46.0,66.2"
            fill="#ffffff"
            opacity="0.92"
          />
        </g>
      </svg>
    </button>
  </div>
</template>

<style scoped>
/* Idle gentle levitation */
.sparklence-btn.is-closed .sparklence-svg {
  animation: sparklence-float 3.4s ease-in-out infinite;
  transition: transform 0.3s cubic-bezier(0.22, 1, 0.36, 1), filter 0.3s ease;
}

.sparklence-btn.is-closed:hover .sparklence-svg {
  transform: translateY(-4px) scale(1.05);
  filter: drop-shadow(0 0 16px rgba(224, 242, 254, 0.68));
}

.sparklence-btn.is-dragging .sparklence-svg {
  animation: none;
  transition: transform 0.08s linear;
  filter: drop-shadow(0 12px 20px rgba(15, 23, 42, 0.28));
}

/* Soft moonlight volumetric aura */
.sparklence-aura {
  background: radial-gradient(circle, rgba(224, 242, 254, 0.44) 0%, rgba(148, 163, 184, 0.12) 52%, transparent 74%);
  transition: transform 0.32s ease, opacity 0.32s ease;
  opacity: 0.62;
}

.sparklence-btn.is-closed:hover .sparklence-aura,
.sparklence-btn.is-dragging .sparklence-aura {
  transform: scale(1.28);
  opacity: 1;
}

.sparklence-btn.is-summoning .sparklence-aura {
  animation: sparklence-aura-burst 0.72s cubic-bezier(0.16, 1, 0.3, 1) forwards;
}

/* Articulated tapered silver wings (exact hinge pivot inside collar) */
.sparklence-wing-left {
  transform-box: view-box;
  transform-origin: 45.5px 63px;
  transform: rotate(0deg);
  transition: transform 0.32s cubic-bezier(0.22, 1, 0.36, 1);
}

.sparklence-wing-right {
  transform-box: view-box;
  transform-origin: 50.5px 63px;
  transform: rotate(0deg);
  transition: transform 0.32s cubic-bezier(0.22, 1, 0.36, 1);
}

/* Hover preview: graceful slight crack revealing the faceted ice crystal */
.sparklence-btn.is-closed:hover .sparklence-wing-left {
  transform: rotate(-13deg);
}

.sparklence-btn.is-closed:hover .sparklence-wing-right {
  transform: rotate(13deg);
}

/* Multi-facet crystal & energy filament pulse */
.sparklence-crystal {
  transform-box: view-box;
  transform-origin: 48px 40px;
  transition: transform 0.32s ease, opacity 0.32s ease;
}

.sparklence-btn.is-closed:hover .sparklence-crystal {
  transform: scale(1.07);
}

.sparklence-core-star {
  animation: sparklence-pulse 2.4s ease-in-out infinite;
}

.sparklence-slot {
  transition: filter 0.28s ease, opacity 0.28s ease;
  opacity: 0.85;
}

.sparklence-btn.is-closed:hover .sparklence-slot {
  opacity: 1;
  filter: drop-shadow(0 0 6px rgba(224, 242, 254, 0.95));
}

/* === SUMMON TRANSFORMATION: Wings unfold cleanly into radiant sculptural 'Y' === */
.sparklence-btn.is-summoning .sparklence-svg {
  animation: sparklence-summon-body 0.72s cubic-bezier(0.22, 1, 0.36, 1) forwards;
}

.sparklence-btn.is-summoning .sparklence-wing-left {
  animation: sparklence-wing-open-l 0.68s cubic-bezier(0.18, 1.15, 0.32, 1) forwards;
}

.sparklence-btn.is-summoning .sparklence-wing-right {
  animation: sparklence-wing-open-r 0.68s cubic-bezier(0.18, 1.15, 0.32, 1) forwards;
}

.sparklence-btn.is-summoning .sparklence-crystal {
  animation: sparklence-crystal-ignite 0.68s ease-out forwards;
}

/* === SEAL TRANSFORMATION: Smooth inward convergence & wing close === */
.sparklence-btn.is-sealing .sparklence-svg {
  animation: sparklence-seal-body 0.52s cubic-bezier(0.22, 1, 0.36, 1) forwards;
}

.sparklence-btn.is-sealing .sparklence-wing-left {
  animation: sparklence-wing-close-l 0.48s cubic-bezier(0.22, 1, 0.36, 1) forwards;
}

.sparklence-btn.is-sealing .sparklence-wing-right {
  animation: sparklence-wing-close-r 0.48s cubic-bezier(0.22, 1, 0.36, 1) forwards;
}

/* Hairline non-scaling optical ripple & cinema lens flare */
.sparklence-svg-ripple {
  transform-box: view-box;
  transform-origin: 70px 64px;
  opacity: 0;
  animation: sparklence-svg-ripple-expand 0.64s cubic-bezier(0.16, 1, 0.3, 1) 0.12s forwards;
}

.sparklence-ripple-seal {
  width: 96px;
  height: 96px;
  border: 1px solid rgba(226, 232, 240, 0.55);
  animation: sparklence-ripple-contract 0.46s cubic-bezier(0.22, 1, 0.36, 1) forwards;
}

.sparklence-flare {
  opacity: 0;
  animation: sparklence-flare-pop 0.68s cubic-bezier(0.16, 1, 0.3, 1) 0.1s forwards;
}

.sparklence-dust {
  opacity: 0;
  animation: sparklence-dust-fly 0.66s cubic-bezier(0.16, 1, 0.3, 1) var(--delay, 0ms) forwards;
}

@keyframes sparklence-float {
  0%, 100% {
    transform: translateY(0px);
  }
  50% {
    transform: translateY(-4.5px);
  }
}

@keyframes sparklence-pulse {
  0%, 100% {
    opacity: 0.7;
  }
  50% {
    opacity: 1;
  }
}

@keyframes sparklence-summon-body {
  0% {
    transform: translateY(0) scale(1);
    opacity: 1;
  }
  38% {
    transform: translateY(-12px) scale(1.16);
    opacity: 1;
    filter: drop-shadow(0 0 22px rgba(255, 255, 255, 0.92));
  }
  78% {
    transform: translateY(-16px) scale(1.22);
    opacity: 0.9;
    filter: drop-shadow(0 0 28px rgba(224, 242, 254, 0.98));
  }
  100% {
    transform: translateY(-20px) scale(0.92);
    opacity: 0;
  }
}

@keyframes sparklence-wing-open-l {
  0% {
    transform: rotate(-10deg);
  }
  34% {
    transform: rotate(-41deg);
  }
  58% {
    transform: rotate(-35deg);
  }
  100% {
    transform: rotate(-37deg);
  }
}

@keyframes sparklence-wing-open-r {
  0% {
    transform: rotate(10deg);
  }
  34% {
    transform: rotate(41deg);
  }
  58% {
    transform: rotate(35deg);
  }
  100% {
    transform: rotate(37deg);
  }
}

@keyframes sparklence-crystal-ignite {
  0% {
    transform: scale(1);
  }
  42% {
    transform: scale(1.22);
  }
  100% {
    transform: scale(1.3);
  }
}

@keyframes sparklence-aura-burst {
  0% {
    transform: scale(1);
    opacity: 0.85;
  }
  55% {
    transform: scale(2.5);
    opacity: 1;
  }
  100% {
    transform: scale(3.1);
    opacity: 0;
  }
}

@keyframes sparklence-svg-ripple-expand {
  0% {
    transform: scale(0.55);
    opacity: 0.88;
  }
  100% {
    transform: scale(2.8);
    opacity: 0;
  }
}

@keyframes sparklence-flare-pop {
  0% {
    transform: scale(0.32);
    opacity: 0;
  }
  36% {
    transform: scale(1.08);
    opacity: 1;
  }
  100% {
    transform: scale(1.42);
    opacity: 0;
  }
}

@keyframes sparklence-dust-fly {
  0% {
    transform: translate(-50%, -50%) rotate(var(--angle)) translateY(0) scale(0.45);
    opacity: 0;
  }
  26% {
    opacity: 0.95;
  }
  100% {
    transform: translate(-50%, -50%) rotate(var(--angle)) translateY(calc(var(--dist) * -1)) scale(0.12);
    opacity: 0;
  }
}

@keyframes sparklence-seal-body {
  0% {
    transform: translateY(-10px) scale(1.14);
    opacity: 0.35;
    filter: drop-shadow(0 0 18px rgba(224, 242, 254, 0.9));
  }
  55% {
    transform: translateY(2px) scale(0.98);
    opacity: 1;
  }
  100% {
    transform: translateY(0) scale(1);
    opacity: 1;
    filter: none;
  }
}

@keyframes sparklence-wing-close-l {
  0% {
    transform: rotate(-36deg);
  }
  70% {
    transform: rotate(-2deg);
  }
  100% {
    transform: rotate(0deg);
  }
}

@keyframes sparklence-wing-close-r {
  0% {
    transform: rotate(36deg);
  }
  70% {
    transform: rotate(2deg);
  }
  100% {
    transform: rotate(0deg);
  }
}

@keyframes sparklence-ripple-contract {
  0% {
    transform: translateY(-50%) scale(1.25);
    opacity: 0.78;
  }
  100% {
    transform: translateY(-50%) scale(0.2);
    opacity: 0;
  }
}

@media (prefers-reduced-motion: reduce) {
  .sparklence-btn.is-closed .sparklence-svg,
  .sparklence-core-star {
    animation: none;
  }
}
</style>
