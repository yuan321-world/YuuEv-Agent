<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { transcribeChatAudio } from '@/api/chat'

export type VoiceRecorderState = 'idle' | 'recording' | 'flushing'

const TARGET_SAMPLE_RATE = 16000
const PRE_ROLL_SAMPLES = Math.round(TARGET_SAMPLE_RATE * 0.35)
const LIVE_POLL_INTERVAL_MS = 680
const MIN_NEW_SAMPLES_FOR_LIVE = Math.round(TARGET_SAMPLE_RATE * 0.22)
const MIN_UTTERANCE_SAMPLES = Math.round(TARGET_SAMPLE_RATE * 0.28)
const PAUSE_COMMIT_MS = 1150
const MAX_UTTERANCE_SECONDS = 18
const SPEECH_RMS_THRESHOLD = 0.011
const BAR_COUNT = 42

const emit = defineEmits<{
  (e: 'stateChange', state: VoiceRecorderState): void
  (e: 'liveUpdate', text: string): void
  (e: 'commit', text: string): void
  (e: 'error', message: string): void
}>()

const state = ref<VoiceRecorderState>('idle')
const elapsedSec = ref(0)
const recognizingPulse = ref(false)
const speechDetected = ref(false)
const waveCanvasRef = ref<HTMLCanvasElement | null>(null)

let mediaStream: MediaStream | null = null
let audioContext: AudioContext | null = null
let analyser: AnalyserNode | null = null
let processorNode: ScriptProcessorNode | null = null
let silentGainNode: GainNode | null = null
let timeDomainData: Uint8Array<ArrayBuffer> | null = null

let recordStartedAt = 0
let timerInterval: number | null = null
let livePollInterval: number | null = null
let rafId: number | null = null
let sampleTick = 0
const barLevels: number[] = new Array(BAR_COUNT).fill(0.08)

// Real-time 16kHz PCM utterance & pre-roll buffers
let preRollChunks: Int16Array[] = []
let preRollTotal = 0
let utteranceChunks: Int16Array[] = []
let utteranceTotal = 0
let utteranceHasSpeech = false
let lastVoiceAt = 0
let samplesSinceLastInfer = 0
let utteranceSeq = 0
let inferInFlight = false
let stopRequested = false

const formattedTime = computed(() => {
  const mins = Math.floor(elapsedSec.value / 60)
  const secs = elapsedSec.value % 60
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`
})

const setState = (next: VoiceRecorderState): void => {
  state.value = next
  emit('stateChange', next)
}

const downsampleToInt16 = (input: Float32Array, inputRate: number): Int16Array => {
  if (inputRate <= TARGET_SAMPLE_RATE) {
    const out = new Int16Array(input.length)
    for (let i = 0; i < input.length; i++) {
      const clamped = Math.max(-1, Math.min(1, input[i] ?? 0))
      out[i] = clamped < 0 ? Math.round(clamped * 32768) : Math.round(clamped * 32767)
    }
    return out
  }

  const ratio = inputRate / TARGET_SAMPLE_RATE
  const outLen = Math.max(1, Math.floor(input.length / ratio))
  const out = new Int16Array(outLen)
  for (let i = 0; i < outLen; i++) {
    const pos = i * ratio
    const idx = Math.floor(pos)
    const frac = pos - idx
    const s0 = input[idx] ?? 0
    const s1 = input[Math.min(idx + 1, input.length - 1)] ?? s0
    const val = Math.max(-1, Math.min(1, s0 + (s1 - s0) * frac))
    out[i] = val < 0 ? Math.round(val * 32768) : Math.round(val * 32767)
  }
  return out
}

const concatInt16Chunks = (chunks: Int16Array[], totalLen: number): Int16Array => {
  const merged = new Int16Array(totalLen)
  let offset = 0
  for (const ch of chunks) {
    merged.set(ch, offset)
    offset += ch.length
  }
  return merged
}

const encodePcm16Wav = (pcm: Int16Array, sampleRate = TARGET_SAMPLE_RATE): Blob => {
  const dataBytes = pcm.length * 2
  const buffer = new ArrayBuffer(44 + dataBytes)
  const view = new DataView(buffer)

  const writeAscii = (offset: number, str: string): void => {
    for (let i = 0; i < str.length; i++) {
      view.setUint8(offset + i, str.charCodeAt(i))
    }
  }

  writeAscii(0, 'RIFF')
  view.setUint32(4, 36 + dataBytes, true)
  writeAscii(8, 'WAVE')
  writeAscii(12, 'fmt ')
  view.setUint32(16, 16, true) // PCM chunk size
  view.setUint16(20, 1, true) // PCM format
  view.setUint16(22, 1, true) // mono
  view.setUint32(24, sampleRate, true)
  view.setUint32(28, sampleRate * 2, true) // byte rate
  view.setUint16(32, 2, true) // block align
  view.setUint16(34, 16, true) // bits per sample
  writeAscii(36, 'data')
  view.setUint32(40, dataBytes, true)

  const outBytes = new Uint8Array(buffer, 44)
  outBytes.set(new Uint8Array(pcm.buffer, pcm.byteOffset, pcm.byteLength))
  return new Blob([buffer], { type: 'audio/wav' })
}

const resetUtteranceBuffer = (): void => {
  utteranceChunks = []
  utteranceTotal = 0
  utteranceHasSpeech = false
  samplesSinceLastInfer = 0
  speechDetected.value = false
}

const pushPreRoll = (chunk: Int16Array): void => {
  preRollChunks.push(chunk)
  preRollTotal += chunk.length
  while (preRollTotal > PRE_ROLL_SAMPLES && preRollChunks.length > 1) {
    const dropped = preRollChunks.shift()!
    preRollTotal -= dropped.length
  }
}

const cleanupAudioPipeline = (): void => {
  if (timerInterval !== null) {
    window.clearInterval(timerInterval)
    timerInterval = null
  }
  if (livePollInterval !== null) {
    window.clearInterval(livePollInterval)
    livePollInterval = null
  }
  if (rafId !== null) {
    window.cancelAnimationFrame(rafId)
    rafId = null
  }
  if (processorNode) {
    processorNode.onaudioprocess = null
    try {
      processorNode.disconnect()
    } catch {
      // ignore
    }
    processorNode = null
  }
  if (silentGainNode) {
    try {
      silentGainNode.disconnect()
    } catch {
      // ignore
    }
    silentGainNode = null
  }
  if (mediaStream) {
    mediaStream.getTracks().forEach((track) => track.stop())
    mediaStream = null
  }
  if (audioContext) {
    void audioContext.close().catch(() => {})
    audioContext = null
  }
  analyser = null
  timeDomainData = null
  preRollChunks = []
  preRollTotal = 0
}

const drawWaveform = (): void => {
  const canvas = waveCanvasRef.value
  if (!canvas || state.value !== 'recording') return

  const rect = canvas.getBoundingClientRect()
  const cssW = Math.max(100, Math.round(rect.width))
  const cssH = Math.max(24, Math.round(rect.height))
  const dpr = Math.min(window.devicePixelRatio || 1, 2)
  const targetW = Math.round(cssW * dpr)
  const targetH = Math.round(cssH * dpr)
  if (canvas.width !== targetW || canvas.height !== targetH) {
    canvas.width = targetW
    canvas.height = targetH
  }

  const ctx = canvas.getContext('2d')
  if (!ctx) return
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  ctx.clearRect(0, 0, cssW, cssH)

  sampleTick += 1
  if (analyser && timeDomainData && sampleTick % 3 === 0) {
    analyser.getByteTimeDomainData(timeDomainData)
    let sumSq = 0
    for (let i = 0; i < timeDomainData.length; i++) {
      const norm = (timeDomainData[i]! - 128) / 128
      sumSq += norm * norm
    }
    const rms = Math.sqrt(sumSq / timeDomainData.length)
    const level = Math.min(1, Math.max(0.08, Math.pow(rms * 5.2, 0.72)))
    barLevels.shift()
    barLevels.push(level)
  }

  const isDark = document.documentElement.classList.contains('dark')
  const gap = cssW / BAR_COUNT
  const barW = Math.max(2, Math.min(3, gap * 0.52))
  const maxBarH = cssH - 4
  const midY = cssH / 2

  for (let i = 0; i < BAR_COUNT; i++) {
    const lv = barLevels[i] ?? 0.08
    const h = Math.max(3, lv * maxBarH)
    const x = i * gap + (gap - barW) * 0.5
    const y = midY - h * 0.5
    const edgeAlpha = i < 6 ? 0.28 + (i / 6) * 0.55 : 0.85
    ctx.fillStyle = isDark
      ? `rgba(245, 245, 245, ${(edgeAlpha * (0.45 + lv * 0.55)).toFixed(2)})`
      : `rgba(23, 23, 23, ${(edgeAlpha * (0.42 + lv * 0.58)).toFixed(2)})`

    ctx.beginPath()
    ctx.roundRect(x, y, barW, h, barW * 0.5)
    ctx.fill()
  }

  rafId = window.requestAnimationFrame(drawWaveform)
}

const mapMicError = (err: unknown): string => {
  const name = err instanceof DOMException ? err.name : ''
  if (name === 'NotAllowedError' || name === 'PermissionDeniedError' || name === 'SecurityError') {
    return '未获得麦克风权限，请在浏览器地址栏左侧允许访问麦克风'
  }
  if (name === 'NotFoundError' || name === 'DevicesNotFoundError') {
    return '未检测到可用麦克风设备，请检查系统录音输入设置'
  }
  if (name === 'NotReadableError' || name === 'TrackStartError') {
    return '麦克风正被其他程序占用，请关闭占用后重试'
  }
  if (err instanceof Error && err.message) {
    return `无法启动麦克风：${err.message}`
  }
  return '无法启动麦克风，请检查浏览器录音权限'
}

const runSliceTranscription = async (
  pcm: Int16Array,
  isCommit: boolean,
  seqAtStart: number
): Promise<void> => {
  if (pcm.length < MIN_UTTERANCE_SAMPLES) return
  inferInFlight = true
  recognizingPulse.value = true
  try {
    const wavBlob = encodePcm16Wav(pcm)
    const res = await transcribeChatAudio(wavBlob, 'live.wav', 'auto')
    const text = (res.text || '').trim()
    if (isCommit) {
      if (text) {
        emit('commit', text)
      } else {
        emit('liveUpdate', '')
      }
    } else if (seqAtStart === utteranceSeq && !stopRequested && state.value === 'recording') {
      if (text) {
        emit('liveUpdate', text)
      }
    }
  } catch (err: unknown) {
    const msg = err instanceof Error ? err.message : '离线语音识别异常'
    emit('error', msg)
    // On rate limit or server unreachable, stop live polling cleanly
    if (msg.includes('上限') || msg.includes('超时') || msg.includes('失败')) {
      void stopRecording(false)
    }
  } finally {
    inferInFlight = false
    recognizingPulse.value = false
  }
}

const tickLiveTranscription = (): void => {
  if (state.value !== 'recording' || inferInFlight || !utteranceHasSpeech) return
  if (utteranceTotal < MIN_UTTERANCE_SAMPLES) return

  const now = performance.now()
  const silenceMs = now - lastVoiceAt
  const shouldCommit =
    silenceMs >= PAUSE_COMMIT_MS || utteranceTotal >= MAX_UTTERANCE_SECONDS * TARGET_SAMPLE_RATE

  if (shouldCommit) {
    const seq = utteranceSeq
    utteranceSeq += 1
    const snapshot = concatInt16Chunks(utteranceChunks, utteranceTotal)
    resetUtteranceBuffer()
    void runSliceTranscription(snapshot, true, seq)
    return
  }

  if (samplesSinceLastInfer >= MIN_NEW_SAMPLES_FOR_LIVE) {
    const seq = utteranceSeq
    const snapshot = concatInt16Chunks(utteranceChunks, utteranceTotal)
    samplesSinceLastInfer = 0
    void runSliceTranscription(snapshot, false, seq)
  }
}

const startRecording = async (): Promise<void> => {
  if (state.value !== 'idle') return

  if (typeof navigator === 'undefined' || !navigator.mediaDevices?.getUserMedia) {
    emit('error', '当前浏览器环境不支持麦克风录音，请使用 Chrome / Edge 并通过 localhost 或 HTTPS 访问')
    return
  }

  stopRequested = false
  inferInFlight = false
  utteranceSeq += 1
  resetUtteranceBuffer()
  preRollChunks = []
  preRollTotal = 0
  barLevels.fill(0.08)
  sampleTick = 0
  elapsedSec.value = 0

  try {
    const stream = await navigator.mediaDevices.getUserMedia({
      audio: {
        echoCancellation: true,
        noiseSuppression: true,
        autoGainControl: true,
      },
    })
    mediaStream = stream

    const AudioCtx =
      window.AudioContext ||
      (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext
    if (!AudioCtx) {
      cleanupAudioPipeline()
      emit('error', '当前浏览器不支持 Web Audio 实时采集')
      return
    }

    const ctx = new AudioCtx()
    if (ctx.state === 'suspended') {
      await ctx.resume()
    }
    audioContext = ctx

    const source = ctx.createMediaStreamSource(stream)
    analyser = ctx.createAnalyser()
    analyser.fftSize = 128
    analyser.smoothingTimeConstant = 0.72
    timeDomainData = new Uint8Array(new ArrayBuffer(analyser.frequencyBinCount))

    // Direct 16kHz PCM capture via ScriptProcessorNode muted into zero-gain sink (zero echo)
    processorNode = ctx.createScriptProcessor(4096, 1, 1)
    silentGainNode = ctx.createGain()
    silentGainNode.gain.value = 0

    processorNode.onaudioprocess = (ev: AudioProcessingEvent) => {
      if (state.value !== 'recording' || stopRequested) return
      const channelData = ev.inputBuffer.getChannelData(0)
      let sumSq = 0
      for (let i = 0; i < channelData.length; i++) {
        const s = channelData[i] ?? 0
        sumSq += s * s
      }
      const rms = Math.sqrt(sumSq / channelData.length)
      const pcm16 = downsampleToInt16(channelData, ctx.sampleRate)
      const now = performance.now()

      if (rms >= SPEECH_RMS_THRESHOLD) {
        lastVoiceAt = now
        if (!utteranceHasSpeech) {
          utteranceHasSpeech = true
          speechDetected.value = true
          // Prepend 0.35s pre-roll so the first syllable is never clipped
          for (const pre of preRollChunks) {
            utteranceChunks.push(pre)
            utteranceTotal += pre.length
          }
          preRollChunks = []
          preRollTotal = 0
        }
        utteranceChunks.push(pcm16)
        utteranceTotal += pcm16.length
        samplesSinceLastInfer += pcm16.length
      } else if (utteranceHasSpeech) {
        utteranceChunks.push(pcm16)
        utteranceTotal += pcm16.length
        samplesSinceLastInfer += pcm16.length
      } else {
        pushPreRoll(pcm16)
      }
    }

    source.connect(analyser)
    source.connect(processorNode)
    processorNode.connect(silentGainNode)
    silentGainNode.connect(ctx.destination)

    recordStartedAt = Date.now()
    setState('recording')

    timerInterval = window.setInterval(() => {
      elapsedSec.value = Math.floor((Date.now() - recordStartedAt) / 1000)
    }, 250)

    livePollInterval = window.setInterval(() => {
      tickLiveTranscription()
    }, LIVE_POLL_INTERVAL_MS)

    void nextTick(() => {
      rafId = window.requestAnimationFrame(drawWaveform)
    })
  } catch (err: unknown) {
    cleanupAudioPipeline()
    setState('idle')
    emit('error', mapMicError(err))
  }
}

const stopRecording = async (flushTail = true): Promise<void> => {
  if (state.value !== 'recording') return
  stopRequested = true

  const tailSnapshot =
    flushTail && utteranceHasSpeech && utteranceTotal >= MIN_UTTERANCE_SAMPLES
      ? concatInt16Chunks(utteranceChunks, utteranceTotal)
      : null
  const seq = utteranceSeq
  utteranceSeq += 1
  resetUtteranceBuffer()
  cleanupAudioPipeline()

  if (tailSnapshot) {
    setState('flushing')
    await runSliceTranscription(tailSnapshot, true, seq)
  } else {
    emit('liveUpdate', '')
  }

  setState('idle')
}

const handleKeydown = (ev: KeyboardEvent): void => {
  if (state.value !== 'recording') return
  if (ev.key === 'Escape') {
    ev.preventDefault()
    void stopRecording(true)
  }
}

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleKeydown)
  stopRequested = true
  cleanupAudioPipeline()
})

defineExpose({
  state,
  startRecording,
  stopRecording,
})
</script>

<template>
  <div
    v-if="state !== 'idle'"
    data-voice-recorder-bar
    class="mt-2 flex items-center justify-between gap-3 rounded-2xl border border-neutral-200/90 bg-neutral-50/90 px-3 py-2 dark:border-neutral-700/90 dark:bg-surface-dark/80"
  >
    <template v-if="state === 'recording'">
      <!-- Left: Live open-mic indicator & timer -->
      <div class="flex shrink-0 items-center gap-2">
        <span class="relative flex h-2.5 w-2.5">
          <span class="absolute inline-flex h-full w-full animate-ping rounded-full bg-neutral-900 opacity-50 dark:bg-white" />
          <span class="relative inline-flex h-2.5 w-2.5 rounded-full bg-neutral-900 dark:bg-white" />
        </span>
        <span class="font-mono text-xs tabular-nums text-neutral-700 dark:text-neutral-200">
          {{ formattedTime }}
        </span>
      </div>

      <!-- Center: Live 60fps microphone audio waveform -->
      <div class="min-w-0 flex-1 px-1">
        <canvas
          ref="waveCanvasRef"
          class="block h-7 w-full"
          aria-label="实时麦克风声波"
        />
      </div>

      <!-- Right: Subtle live status & Stop mic button -->
      <div class="flex shrink-0 items-center gap-2">
        <span class="hidden text-[11px] text-neutral-400 dark:text-neutral-500 sm:inline">
          {{ recognizingPulse ? '实时识别中…' : speechDetected ? '正在收音…' : '请说话，边说边出字' }}
        </span>
        <button
          type="button"
          data-voice-stop
          class="inline-flex h-7 items-center gap-1 rounded-full border border-neutral-300 bg-white px-2.5 text-xs font-medium text-neutral-800 transition-colors hover:bg-neutral-100 dark:border-neutral-600 dark:bg-neutral-800 dark:text-neutral-100 dark:hover:bg-neutral-700"
          title="关闭麦克风 (Esc)"
          @click="stopRecording(true)"
        >
          <span class="h-2 w-2 rounded-[2px] bg-current" />
          <span>停麦</span>
        </button>
      </div>
    </template>

    <!-- Flushing final tail on stop -->
    <template v-else>
      <div class="flex flex-1 items-center justify-center gap-2 py-1 text-xs text-neutral-600 dark:text-neutral-300">
        <svg class="h-3.5 w-3.5 animate-spin text-neutral-900 dark:text-white" viewBox="0 0 24 24" fill="none">
          <circle class="opacity-20" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="3" />
          <path class="opacity-90" fill="currentColor" d="M4 12a8 8 0 0 1 8-8v3a5 5 0 0 0-5 5H4z" />
        </svg>
        <span>正在收尾最后一句…</span>
      </div>
    </template>
  </div>
</template>
