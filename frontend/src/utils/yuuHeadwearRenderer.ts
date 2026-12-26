import type { YuuHeadwearId, YuuOutfitId, YuuSpriteKey } from '@/utils/yuuPetCatalog'

/**
 * High-craft 60fps Canvas dual-layer headwear & hairstyle accessory renderer.
 * Coordinates are authored in normalized 512x512 sprite space (anchored to Yuu-chan's head geometry)
 * so accessories follow her breathing, bobbing, tilting, and bounce physics seamlessly.
 */

interface HeadAnchor {
  dx: number
  dy: number
  scale: number
  tiltDeg: number
  visible: boolean
}

const POSE_HEAD_ANCHORS: Partial<Record<YuuSpriteKey, HeadAnchor>> = {
  idle: { dx: 0, dy: 0, scale: 1, tiltDeg: 0, visible: true },
  happy: { dx: 0, dy: -6, scale: 1, tiltDeg: -3, visible: true },
  shy: { dx: 2, dy: 4, scale: 1, tiltDeg: 4, visible: true },
  thinking: { dx: -2, dy: 2, scale: 1, tiltDeg: 6, visible: true },
  searching: { dx: -4, dy: 6, scale: 0.98, tiltDeg: -4, visible: true },
  working: { dx: 0, dy: 6, scale: 0.98, tiltDeg: 0, visible: true },
  error: { dx: 0, dy: 8, scale: 0.98, tiltDeg: -3, visible: true },
  yawn: { dx: 0, dy: 4, scale: 1, tiltDeg: -5, visible: true },
  stretch: { dx: 0, dy: -4, scale: 1, tiltDeg: 2, visible: true },
  eureka: { dx: 0, dy: -5, scale: 1, tiltDeg: -3, visible: true },
  curtsy: { dx: 0, dy: 4, scale: 1, tiltDeg: 3, visible: true },
  sleep: { dx: 0, dy: 0, scale: 1, tiltDeg: 0, visible: false },
}

function getHeadAnchor(pose: YuuSpriteKey): HeadAnchor {
  return POSE_HEAD_ANCHORS[pose] ?? { dx: 0, dy: 0, scale: 1, tiltDeg: 0, visible: true }
}

function withHeadSpace(
  ctx: CanvasRenderingContext2D,
  canvasSize: number,
  localScale: number,
  pose: YuuSpriteKey,
  alpha: number,
  drawFn: () => void
): void {
  const anchor = getHeadAnchor(pose)
  if (!anchor.visible || alpha <= 0.01) return

  const dstW = canvasSize * localScale
  const originX = (canvasSize - dstW) * 0.5
  const originY = canvasSize * 0.92 - dstW * 0.92
  const unit = dstW / 512

  ctx.save()
  ctx.globalAlpha = alpha
  ctx.translate(originX, originY)
  ctx.scale(unit, unit)
  ctx.translate(256 + anchor.dx, 178 + anchor.dy)
  if (anchor.tiltDeg !== 0) {
    ctx.rotate((anchor.tiltDeg * Math.PI) / 180)
  }
  ctx.scale(anchor.scale, anchor.scale)
  ctx.translate(-256, -178)
  drawFn()
  ctx.restore()
}

/** Draw accessories that belong BEHIND the character's head/hair (e.g. high twin-tail hair cascades) */
export function drawHeadwearBack(
  ctx: CanvasRenderingContext2D,
  headwear: YuuHeadwearId,
  pose: YuuSpriteKey,
  canvasSize: number,
  alpha: number,
  localScale: number,
  time: number,
  wind: number,
  outfitId: YuuOutfitId = 'silver_maid'
): void {
  // Academy sailor outfit already features native high twin-tails baked into the sprite
  if (headwear !== 'twintails' || outfitId === 'academy_sailor') return
  withHeadSpace(ctx, canvasSize, localScale, pose, alpha, () => {
    const swayL = Math.sin(time * 2.1) * 5.5 + wind * 4.5
    const swayR = Math.sin(time * 2.1 + 0.6) * 5.5 + wind * 4.5

    const drawTail = (side: -1 | 1, sway: number): void => {
      ctx.save()
      const rootX = side < 0 ? 176 : 336
      const rootY = 122
      ctx.translate(rootX, rootY)
      ctx.rotate(((side * 10 + sway * 0.65) * Math.PI) / 180)

      // Outer flowing silver anime twin-tail strand (crisp S-wave + tapered split tips matching Yuu's hair)
      const grad = ctx.createLinearGradient(0, -14, side * 52, 225)
      grad.addColorStop(0, '#ffffff')
      grad.addColorStop(0.32, '#f1f5f9')
      grad.addColorStop(0.75, '#dbe4f0')
      grad.addColorStop(1, '#b8c5d6')

      // Secondary inner back lock for fluffy anime volume
      ctx.beginPath()
      ctx.moveTo(side * 4, 8)
      ctx.bezierCurveTo(side * 46, 18, side * 74, 86, side * 66 + sway * 0.8, 154)
      ctx.bezierCurveTo(side * 60 + sway, 188, side * 44 + sway * 1.1, 212, side * 26 + sway * 1.1, 226)
      ctx.bezierCurveTo(side * 34 + sway * 0.8, 194, side * 34 + sway * 0.5, 160, side * 20, 126)
      ctx.bezierCurveTo(side * 12, 84, side * 4, 46, 0, 14)
      ctx.closePath()
      ctx.fillStyle = '#cbd5e1'
      ctx.fill()
      ctx.strokeStyle = '#526071'
      ctx.lineWidth = 2.6
      ctx.lineJoin = 'round'
      ctx.stroke()

      // Primary lush wavy S-curve twin-tail silhouette with 2 sharp tapered tips
      ctx.beginPath()
      ctx.moveTo(0, -4)
      // Upper flare rising slightly from ribbon tie
      ctx.bezierCurveTo(side * 24, -22, side * 58, -4, side * 66, 42)
      // S-wave outer sweep down to tapered outer curl tip
      ctx.bezierCurveTo(side * 76, 94, side * 96 + sway * 0.8, 134, side * 80 + sway * 1.25, 184)
      ctx.bezierCurveTo(side * 74 + sway * 1.35, 200, side * 62 + sway * 1.4, 212, side * 50 + sway * 1.45, 222)
      // Inner notch between outer tip & lower main tip
      ctx.bezierCurveTo(side * 58 + sway * 1.1, 198, side * 62 + sway * 0.85, 174, side * 50 + sway * 0.7, 152)
      // Second lower tapered anime curl tip
      ctx.bezierCurveTo(side * 52 + sway * 0.9, 184, side * 38 + sway * 1.2, 218, side * 14 + sway * 1.3, 236)
      ctx.bezierCurveTo(side * 24 + sway * 0.95, 202, side * 28 + sway * 0.5, 166, side * 18, 124)
      // Inner contour sweeping cleanly back into ribbon tie
      ctx.bezierCurveTo(side * 10, 82, side * 12, 38, side * 2, 12)
      ctx.closePath()

      ctx.fillStyle = grad
      ctx.fill()
      ctx.strokeStyle = '#475569'
      ctx.lineWidth = 2.8
      ctx.lineJoin = 'round'
      ctx.stroke()

      // Delicate anime interior hair-strand crease lines
      ctx.beginPath()
      ctx.moveTo(side * 14, 4)
      ctx.bezierCurveTo(side * 42, 14, side * 58, 72, side * 50 + sway * 0.7, 146)
      ctx.strokeStyle = 'rgba(100, 116, 139, 0.36)'
      ctx.lineWidth = 1.8
      ctx.lineCap = 'round'
      ctx.stroke()

      // Soft cel-shaded silver sheen arc along upper wave
      ctx.beginPath()
      ctx.moveTo(side * 12, -2)
      ctx.bezierCurveTo(side * 36, -6, side * 56, 30, side * 56 + sway * 0.4, 86)
      ctx.strokeStyle = 'rgba(255, 255, 255, 0.88)'
      ctx.lineWidth = 3.4
      ctx.lineCap = 'round'
      ctx.stroke()

      ctx.restore()
    }

    drawTail(-1, swayL)
    drawTail(1, swayR)
  })
}

/** Draw accessories that sit IN FRONT of the character's hair/face */
export function drawHeadwearFront(
  ctx: CanvasRenderingContext2D,
  headwear: YuuHeadwearId,
  pose: YuuSpriteKey,
  canvasSize: number,
  alpha: number,
  localScale: number,
  time: number,
  wind: number
): void {
  if (headwear === 'none') return

  withHeadSpace(ctx, canvasSize, localScale, pose, alpha, () => {
    switch (headwear) {
      case 'twintails':
        drawTwinTailRibbons(ctx, time, wind)
        break
      case 'cat_ears':
        drawCatEars(ctx, time)
        break
      case 'ice_crown':
        drawIceCrown(ctx, time)
        break
      case 'winter_beret':
        drawWinterBeret(ctx)
        break
      case 'bunny_ears':
        drawBunnyEars(ctx, time, wind)
        break
      case 'round_glasses':
        drawRoundGlasses(ctx)
        break
    }
  })
}

function drawTwinTailRibbons(ctx: CanvasRenderingContext2D, time: number, wind: number): void {
  const drawBow = (cx: number, cy: number, side: -1 | 1): void => {
    const sway = Math.sin(time * 2.4 + side) * 2 + wind * 2
    ctx.save()
    ctx.translate(cx, cy)
    ctx.rotate(((side * 22 + sway * 0.5) * Math.PI) / 180)

    // Ribbon trailing tails
    ctx.fillStyle = '#1e293b'
    ctx.strokeStyle = '#0f172a'
    ctx.lineWidth = 2.4
    ctx.beginPath()
    ctx.moveTo(-4, 6)
    ctx.lineTo(-16, 36)
    ctx.lineTo(-4, 30)
    ctx.lineTo(2, 6)
    ctx.closePath()
    ctx.fill()
    ctx.stroke()

    ctx.beginPath()
    ctx.moveTo(4, 6)
    ctx.lineTo(18, 34)
    ctx.lineTo(8, 29)
    ctx.lineTo(-2, 6)
    ctx.closePath()
    ctx.fill()
    ctx.stroke()

    // Left & right ribbon bow loops
    ctx.fillStyle = '#273043'
    ctx.beginPath()
    ctx.ellipse(-15, -2, 16, 10, -0.25, 0, Math.PI * 2)
    ctx.ellipse(15, -2, 16, 10, 0.25, 0, Math.PI * 2)
    ctx.fill()
    ctx.stroke()

    // Silver-ice center star knot
    ctx.beginPath()
    ctx.arc(0, 0, 6.5, 0, Math.PI * 2)
    ctx.fillStyle = '#e0f2fe'
    ctx.fill()
    ctx.stroke()

    ctx.restore()
  }

  drawBow(178, 124, -1)
  drawBow(334, 124, 1)
}

function drawCatEars(ctx: CanvasRenderingContext2D, time: number): void {
  // Subtle spontaneous ear twitch every ~4.5 seconds
  const twitchCycle = time % 4.6
  const twitchR = twitchCycle < 0.18 ? Math.sin((twitchCycle / 0.18) * Math.PI) * 11 : 0

  const drawEar = (cx: number, cy: number, side: -1 | 1, twitchDeg: number): void => {
    ctx.save()
    ctx.translate(cx, cy)
    ctx.rotate(((side * 24 + twitchDeg) * Math.PI) / 180)

    // Outer plush midnight-navy/black cat ear
    const grad = ctx.createLinearGradient(0, -56, 0, 10)
    grad.addColorStop(0, '#334155')
    grad.addColorStop(0.55, '#1e293b')
    grad.addColorStop(1, '#0f172a')

    ctx.beginPath()
    ctx.moveTo(-26, 10)
    ctx.quadraticCurveTo(-22, -32, 0, -56)
    ctx.quadraticCurveTo(22, -32, 26, 10)
    ctx.quadraticCurveTo(0, 18, -26, 10)
    ctx.closePath()
    ctx.fillStyle = grad
    ctx.fill()
    ctx.strokeStyle = '#0f172a'
    ctx.lineWidth = 3.2
    ctx.lineJoin = 'round'
    ctx.stroke()

    // Soft rosy blush inner ear
    const innerGrad = ctx.createLinearGradient(0, -38, 0, 8)
    innerGrad.addColorStop(0, '#fbcfe8')
    innerGrad.addColorStop(1, '#f9a8d4')
    ctx.beginPath()
    ctx.moveTo(-14, 6)
    ctx.quadraticCurveTo(-11, -20, 0, -37)
    ctx.quadraticCurveTo(11, -20, 14, 6)
    ctx.closePath()
    ctx.fillStyle = innerGrad
    ctx.fill()

    // Dainty white lace scallops along ear base
    ctx.fillStyle = '#f8fafc'
    for (let i = -2; i <= 2; i++) {
      ctx.beginPath()
      ctx.arc(i * 9.5, 11, 5.2, 0, Math.PI * 2)
      ctx.fill()
    }
    ctx.restore()
  }

  drawEar(186, 102, -1, 0)
  drawEar(326, 102, 1, twitchR)
}

function drawIceCrown(ctx: CanvasRenderingContext2D, time: number): void {
  ctx.save()
  ctx.translate(256, 82)

  // Sculpted silver-platinum 5-peak astral tiara echoing Yuu-Sparklence
  const metalGrad = ctx.createLinearGradient(-46, -42, 46, 12)
  metalGrad.addColorStop(0, '#ffffff')
  metalGrad.addColorStop(0.45, '#e2e8f0')
  metalGrad.addColorStop(0.75, '#94a3b8')
  metalGrad.addColorStop(1, '#f8fafc')

  ctx.beginPath()
  ctx.moveTo(-42, 8)
  ctx.lineTo(-48, -20)
  ctx.lineTo(-24, -6)
  ctx.lineTo(-14, -30)
  ctx.lineTo(0, -48)
  ctx.lineTo(14, -30)
  ctx.lineTo(24, -6)
  ctx.lineTo(48, -20)
  ctx.lineTo(42, 8)
  ctx.quadraticCurveTo(0, 16, -42, 8)
  ctx.closePath()

  ctx.fillStyle = metalGrad
  ctx.fill()
  ctx.strokeStyle = '#475569'
  ctx.lineWidth = 2.6
  ctx.lineJoin = 'round'
  ctx.stroke()

  // Central faceted starlight ice-crystal gem
  ctx.beginPath()
  ctx.moveTo(0, -34)
  ctx.lineTo(9, -18)
  ctx.lineTo(0, -2)
  ctx.lineTo(-9, -18)
  ctx.closePath()
  const gemGrad = ctx.createLinearGradient(0, -34, 0, -2)
  gemGrad.addColorStop(0, '#ffffff')
  gemGrad.addColorStop(0.5, '#bae6fd')
  gemGrad.addColorStop(1, '#38bdf8')
  ctx.fillStyle = gemGrad
  ctx.fill()
  ctx.strokeStyle = '#ffffff'
  ctx.lineWidth = 1.4
  ctx.stroke()

  // Side pearl droplets
  for (const sx of [-26, 26]) {
    ctx.beginPath()
    ctx.arc(sx, -2, 4.2, 0, Math.PI * 2)
    ctx.fillStyle = '#e0f2fe'
    ctx.fill()
  }

  // Subtle twinkling star glint on crown peak
  const glint = 0.55 + 0.45 * Math.sin(time * 3.1)
  ctx.strokeStyle = `rgba(255, 255, 255, ${glint.toFixed(2)})`
  ctx.lineWidth = 2.2
  ctx.lineCap = 'round'
  ctx.beginPath()
  ctx.moveTo(0, -56)
  ctx.lineTo(0, -40)
  ctx.moveTo(-8, -48)
  ctx.lineTo(8, -48)
  ctx.stroke()

  ctx.restore()
}

function drawWinterBeret(ctx: CanvasRenderingContext2D): void {
  ctx.save()
  ctx.translate(226, 85)
  ctx.rotate((-15 * Math.PI) / 180)

  // Plush midnight-navy velvet beret body
  const beretGrad = ctx.createLinearGradient(-72, -48, 62, 22)
  beretGrad.addColorStop(0, '#334155')
  beretGrad.addColorStop(0.5, '#1e293b')
  beretGrad.addColorStop(1, '#0f172a')

  ctx.beginPath()
  ctx.moveTo(-66, 12)
  ctx.bezierCurveTo(-82, -26, -34, -52, 16, -46)
  ctx.bezierCurveTo(66, -40, 80, -8, 66, 14)
  ctx.quadraticCurveTo(0, 26, -66, 12)
  ctx.closePath()
  ctx.fillStyle = beretGrad
  ctx.fill()
  ctx.strokeStyle = '#0f172a'
  ctx.lineWidth = 3.2
  ctx.stroke()

  // Soft velvet highlight crest
  ctx.beginPath()
  ctx.moveTo(-42, -24)
  ctx.quadraticCurveTo(4, -40, 42, -22)
  ctx.strokeStyle = 'rgba(226, 232, 240, 0.25)'
  ctx.lineWidth = 4
  ctx.lineCap = 'round'
  ctx.stroke()

  // Fluffy snow-white pom-pom on top
  ctx.beginPath()
  ctx.arc(4, -49, 11, 0, Math.PI * 2)
  ctx.fillStyle = '#f8fafc'
  ctx.fill()
  ctx.strokeStyle = '#64748b'
  ctx.lineWidth = 2.2
  ctx.stroke()

  // Silver 4-point star emblem pin on beret brim
  ctx.save()
  ctx.translate(-26, -4)
  ctx.fillStyle = '#e0f2fe'
  ctx.beginPath()
  ctx.moveTo(0, -10)
  ctx.lineTo(2.8, -2.8)
  ctx.lineTo(10, 0)
  ctx.lineTo(2.8, 2.8)
  ctx.lineTo(0, 10)
  ctx.lineTo(-2.8, 2.8)
  ctx.lineTo(-10, 0)
  ctx.lineTo(-2.8, -2.8)
  ctx.closePath()
  ctx.fill()
  ctx.restore()

  ctx.restore()
}

function drawBunnyEars(ctx: CanvasRenderingContext2D, time: number, wind: number): void {
  const bob = Math.sin(time * 2.6) * 4 + wind * 3

  // Left tall perked plush bunny ear
  ctx.save()
  ctx.translate(198, 98)
  ctx.rotate(((-14 + bob * 0.6) * Math.PI) / 180)
  ctx.beginPath()
  ctx.ellipse(0, -48, 17, 50, 0, 0, Math.PI * 2)
  ctx.fillStyle = '#f8fafc'
  ctx.fill()
  ctx.strokeStyle = '#475569'
  ctx.lineWidth = 3
  ctx.stroke()

  ctx.beginPath()
  ctx.ellipse(0, -46, 9, 34, 0, 0, Math.PI * 2)
  ctx.fillStyle = '#fbcfe8'
  ctx.fill()
  ctx.restore()

  // Right adorable half-flopped bunny ear
  ctx.save()
  ctx.translate(314, 98)
  ctx.rotate(((20 - bob * 0.8) * Math.PI) / 180)
  ctx.beginPath()
  ctx.moveTo(-14, 4)
  ctx.bezierCurveTo(-18, -36, -6, -66, 14, -56)
  ctx.bezierCurveTo(36, -44, 44, -8, 30, 26)
  ctx.bezierCurveTo(18, 28, 8, 8, 8, -16)
  ctx.bezierCurveTo(4, -6, -2, 6, -14, 4)
  ctx.closePath()
  ctx.fillStyle = '#f8fafc'
  ctx.fill()
  ctx.strokeStyle = '#475569'
  ctx.lineWidth = 3
  ctx.lineJoin = 'round'
  ctx.stroke()

  ctx.beginPath()
  ctx.ellipse(18, -18, 7.5, 22, 0.35, 0, Math.PI * 2)
  ctx.fillStyle = '#fbcfe8'
  ctx.fill()

  // Cute tiny black satin ribbon bow at right ear base
  ctx.fillStyle = '#1e293b'
  ctx.beginPath()
  ctx.ellipse(-10, -2, 9, 6, -0.2, 0, Math.PI * 2)
  ctx.ellipse(8, -2, 9, 6, 0.2, 0, Math.PI * 2)
  ctx.fill()
  ctx.restore()
}

function drawRoundGlasses(ctx: CanvasRenderingContext2D): void {
  ctx.save()
  const leftX = 211
  const rightX = 301
  const eyeY = 193
  const r = 32

  // Soft translucent ice-tint glass lens fill
  for (const cx of [leftX, rightX]) {
    ctx.beginPath()
    ctx.arc(cx, eyeY, r, 0, Math.PI * 2)
    ctx.fillStyle = 'rgba(224, 242, 254, 0.16)'
    ctx.fill()

    // Crisp diagonal anime lens sheen
    ctx.beginPath()
    ctx.moveTo(cx - 17, eyeY - 19)
    ctx.lineTo(cx - 5, eyeY - 26)
    ctx.strokeStyle = 'rgba(255, 255, 255, 0.72)'
    ctx.lineWidth = 3.2
    ctx.lineCap = 'round'
    ctx.stroke()

    // Brushed metallic silver fine-line rim
    ctx.beginPath()
    ctx.arc(cx, eyeY, r, 0, Math.PI * 2)
    ctx.strokeStyle = '#334155'
    ctx.lineWidth = 4.2
    ctx.stroke()

    ctx.beginPath()
    ctx.arc(cx, eyeY, r, 0, Math.PI * 2)
    ctx.strokeStyle = '#e2e8f0'
    ctx.lineWidth = 2.0
    ctx.stroke()
  }

  // Curved bridge across nose & subtle temple arms
  ctx.strokeStyle = '#475569'
  ctx.lineWidth = 3.6
  ctx.lineCap = 'round'
  ctx.beginPath()
  ctx.moveTo(leftX + r, eyeY - 2)
  ctx.quadraticCurveTo(256, eyeY - 12, rightX - r, eyeY - 2)
  ctx.moveTo(leftX - r, eyeY - 4)
  ctx.lineTo(leftX - r - 18, eyeY - 10)
  ctx.moveTo(rightX + r, eyeY - 4)
  ctx.lineTo(rightX + r + 18, eyeY - 10)
  ctx.stroke()

  ctx.restore()
}
