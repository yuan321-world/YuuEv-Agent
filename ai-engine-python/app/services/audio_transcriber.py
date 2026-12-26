import array
import asyncio
import io
import re
import threading
import time
import wave
from pathlib import Path
from typing import Any

from fastapi import HTTPException

from app.core.config import PROJECT_ROOT, get_settings
from app.schemas.audio import AudioTranscribeResponse

MAX_AUDIO_BYTES = 10 * 1024 * 1024  # 10 MB
MAX_AUDIO_SECONDS = 120
TARGET_SAMPLE_RATE = 16000
MIN_AUDIO_SAMPLES = int(TARGET_SAMPLE_RATE * 0.15)

_SPECIAL_TAG_RE = re.compile(r"<\|[^|]+\|>")
_MULTISPACE_RE = re.compile(r"[ \t]{2,}")

_recognizer_lock = threading.Lock()
_recognizer_instance: Any | None = None


def resolve_asr_model_dir() -> Path:
    settings = get_settings()
    custom = (settings.asr_model_dir or "").strip()
    if custom:
        return Path(custom)
    return PROJECT_ROOT / "storage" / "models" / "asr" / "sense-voice-int8"


def clean_sense_voice_text(raw: str) -> str:
    cleaned = _SPECIAL_TAG_RE.sub("", raw or "")
    cleaned = _MULTISPACE_RE.sub(" ", cleaned).strip()
    return cleaned


def _try_decode_pcm16_wav(audio_bytes: bytes) -> list[float] | None:
    """Fast-path pure stdlib decoder for standard 16kHz mono 16-bit PCM WAV."""
    if len(audio_bytes) < 44 or audio_bytes[:4] != b"RIFF":
        return None
    try:
        with wave.open(io.BytesIO(audio_bytes), "rb") as wf:
            if wf.getnchannels() != 1 or wf.getsampwidth() != 2 or wf.getframerate() != TARGET_SAMPLE_RATE:
                return None
            frames = wf.readframes(wf.getnframes())
            return _pcm16_bytes_to_floats(frames)
    except Exception:
        return None


def _pcm16_bytes_to_floats(pcm_bytes: bytes) -> list[float]:
    if not pcm_bytes:
        return []
    usable = len(pcm_bytes) - (len(pcm_bytes) % 2)
    samples = array.array("h")
    samples.frombytes(pcm_bytes[:usable])
    max_samples = MAX_AUDIO_SECONDS * TARGET_SAMPLE_RATE
    if len(samples) > max_samples:
        samples = samples[:max_samples]
    return [s / 32768.0 for s in samples]


async def decode_audio_to_samples_16k(audio_bytes: bytes) -> list[float]:
    """Decode any browser-recorded audio (WebM/Opus, Ogg, MP4/M4A, WAV, MP3) into 16kHz mono float32."""
    fast_wav = _try_decode_pcm16_wav(audio_bytes)
    if fast_wav is not None:
        return fast_wav

    try:
        proc = await asyncio.create_subprocess_exec(
            "ffmpeg",
            "-hide_banner",
            "-loglevel",
            "error",
            "-i",
            "pipe:0",
            "-vn",
            "-ac",
            "1",
            "-ar",
            str(TARGET_SAMPLE_RATE),
            "-f",
            "s16le",
            "pipe:1",
            stdin=asyncio.subprocess.PIPE,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
        )
    except FileNotFoundError as exc:
        raise HTTPException(
            status_code=503,
            detail={"message": "本机未找到 ffmpeg，无法解码浏览器录音音频"},
        ) from exc

    try:
        stdout, stderr = await asyncio.wait_for(proc.communicate(input=audio_bytes), timeout=15.0)
    except asyncio.TimeoutError as exc:
        proc.kill()
        await proc.communicate()
        raise HTTPException(
            status_code=400,
            detail={"message": "音频解码超时，请缩短录音时长后重试"},
        ) from exc

    if proc.returncode != 0 or not stdout:
        err_hint = stderr.decode("utf-8", errors="ignore").strip()[:160]
        raise HTTPException(
            status_code=400,
            detail={"message": f"无法解析该音频文件，请重新录制后再试{f' ({err_hint})' if err_hint else ''}"},
        )

    return _pcm16_bytes_to_floats(stdout)


def _get_or_create_recognizer() -> Any:
    global _recognizer_instance
    if _recognizer_instance is not None:
        return _recognizer_instance

    with _recognizer_lock:
        if _recognizer_instance is not None:
            return _recognizer_instance

        model_dir = resolve_asr_model_dir()
        model_path = model_dir / "model.int8.onnx"
        tokens_path = model_dir / "tokens.txt"
        if not model_path.is_file() or not tokens_path.is_file():
            raise HTTPException(
                status_code=503,
                detail={"message": "离线语音识别模型尚未就绪，请联系管理员初始化 SenseVoice 模型权重"},
            )

        try:
            import sherpa_onnx  # type: ignore[import-not-found]
        except ImportError as exc:
            raise HTTPException(
                status_code=503,
                detail={"message": "离线语音引擎依赖 sherpa-onnx 未安装"},
            ) from exc

        _recognizer_instance = sherpa_onnx.OfflineRecognizer.from_sense_voice(
            model=str(model_path),
            tokens=str(tokens_path),
            num_threads=4,
            use_itn=True,
            language="auto",
            provider="cpu",
            debug=False,
        )
        return _recognizer_instance


def _run_offline_inference(samples: list[float]) -> str:
    recognizer = _get_or_create_recognizer()
    stream = recognizer.create_stream()
    stream.accept_waveform(TARGET_SAMPLE_RATE, samples)
    recognizer.decode_stream(stream)
    return clean_sense_voice_text(getattr(stream.result, "text", "") or "")


def _has_audible_signal(samples: list[float]) -> bool:
    if len(samples) < MIN_AUDIO_SAMPLES:
        return False
    # Fast peak check across strided samples to reject completely silent buffers
    peak = max(abs(samples[i]) for i in range(0, len(samples), 8))
    return peak >= 0.0025


async def transcribe_audio_bytes(
    audio_bytes: bytes,
    language: str = "auto",
) -> AudioTranscribeResponse:
    if not audio_bytes:
        raise HTTPException(status_code=400, detail={"message": "录音数据为空，请重新录制"})
    if len(audio_bytes) > MAX_AUDIO_BYTES:
        raise HTTPException(status_code=400, detail={"message": "音频文件超过 10MB 上限，请缩短单次录音时长"})

    started = time.perf_counter()
    samples = await decode_audio_to_samples_16k(audio_bytes)
    duration_ms = int(round((len(samples) / TARGET_SAMPLE_RATE) * 1000))

    if len(samples) < MIN_AUDIO_SAMPLES:
        return AudioTranscribeResponse(
            text="",
            language=language or "auto",
            duration_ms=duration_ms,
            elapsed_ms=int((time.perf_counter() - started) * 1000),
            engine="sense-voice-int8",
        )

    if not _has_audible_signal(samples):
        return AudioTranscribeResponse(
            text="",
            language=language or "auto",
            duration_ms=duration_ms,
            elapsed_ms=int((time.perf_counter() - started) * 1000),
            engine="sense-voice-int8",
        )

    text = await asyncio.to_thread(_run_offline_inference, samples)
    elapsed_ms = int((time.perf_counter() - started) * 1000)

    return AudioTranscribeResponse(
        text=text,
        language=language or "auto",
        duration_ms=duration_ms,
        elapsed_ms=elapsed_ms,
        engine="sense-voice-int8",
    )
