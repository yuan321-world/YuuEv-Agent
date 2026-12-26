import io
import wave
from unittest.mock import patch

from fastapi.testclient import TestClient

from app.core.config import get_settings
from app.main import app
from app.services.audio_transcriber import clean_sense_voice_text, decode_audio_to_samples_16k


def _build_wav_bytes(samples_int16: list[int], sample_rate: int = 16000) -> bytes:
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        raw = b"".join(int(s).to_bytes(2, byteorder="little", signed=True) for s in samples_int16)
        wf.writeframes(raw)
    return buf.getvalue()


def test_clean_sense_voice_text_strips_tags() -> None:
    raw = "<|zh|><|NEUTRAL|><|Speech|><|withitn|>你好，今天想去南京博物院玩。"
    assert clean_sense_voice_text(raw) == "你好，今天想去南京博物院玩。"


def test_audio_transcribe_requires_internal_token() -> None:
    client = TestClient(app)
    wav = _build_wav_bytes([1200, -1200] * 2000)
    resp = client.post(
        "/internal/v1/audio/transcribe",
        files={"file": ("voice.wav", wav, "audio/wav")},
        data={"language": "auto"},
    )
    assert resp.status_code == 403


def test_audio_transcribe_rejects_empty_file() -> None:
    token = get_settings().internal_service_token
    client = TestClient(app)
    resp = client.post(
        "/internal/v1/audio/transcribe",
        headers={"X-Internal-Token": token},
        files={"file": ("empty.wav", b"", "audio/wav")},
        data={"language": "auto"},
    )
    assert resp.status_code == 400


def test_audio_transcribe_silent_wav_returns_empty_text() -> None:
    token = get_settings().internal_service_token
    client = TestClient(app)
    silent_wav = _build_wav_bytes([0] * 8000)
    resp = client.post(
        "/internal/v1/audio/transcribe",
        headers={"X-Internal-Token": token},
        files={"file": ("silent.wav", silent_wav, "audio/wav")},
        data={"language": "auto"},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["text"] == ""
    assert body["duration_ms"] == 500
    assert body["engine"] == "sense-voice-int8"


def test_audio_transcribe_audible_wav_invokes_recognizer() -> None:
    token = get_settings().internal_service_token
    client = TestClient(app)
    tone_wav = _build_wav_bytes([5000, -5000] * 4000)
    with patch(
        "app.services.audio_transcriber._run_offline_inference",
        return_value="帮我规划一下南京两日游。",
    ) as mock_infer:
        resp = client.post(
            "/internal/v1/audio/transcribe",
            headers={"X-Internal-Token": token},
            files={"file": ("voice.wav", tone_wav, "audio/wav")},
            data={"language": "zh"},
        )
    assert resp.status_code == 200
    body = resp.json()
    assert body["text"] == "帮我规划一下南京两日游。"
    assert body["language"] == "zh"
    assert body["duration_ms"] == 500
    mock_infer.assert_called_once()
