from fastapi import APIRouter, Depends, File, Form, HTTPException, UploadFile

from app.core.security import verify_internal_token
from app.schemas.audio import AudioTranscribeResponse
from app.services.audio_transcriber import MAX_AUDIO_BYTES, transcribe_audio_bytes

router = APIRouter(
    prefix="/internal/v1/audio",
    tags=["audio"],
    dependencies=[Depends(verify_internal_token)],
)


@router.post("/transcribe", response_model=AudioTranscribeResponse)
async def transcribe_audio(
    file: UploadFile = File(...),
    language: str = Form("auto"),
) -> AudioTranscribeResponse:
    audio_bytes = await file.read(MAX_AUDIO_BYTES + 1)
    if len(audio_bytes) > MAX_AUDIO_BYTES:
        raise HTTPException(
            status_code=400,
            detail={"message": "音频文件超过 10MB 上限，请缩短单次录音时长"},
        )
    return await transcribe_audio_bytes(audio_bytes=audio_bytes, language=language)
