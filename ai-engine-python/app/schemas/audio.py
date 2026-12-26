from pydantic import BaseModel, Field


class AudioTranscribeResponse(BaseModel):
    text: str = Field(..., description="Transcribed text with punctuation")
    language: str = Field(default="auto", description="Requested or detected language code")
    duration_ms: int = Field(default=0, ge=0, description="Audio duration in milliseconds")
    elapsed_ms: int = Field(default=0, ge=0, description="ASR inference elapsed time in milliseconds")
    engine: str = Field(default="sense-voice-int8", description="Local offline ASR engine name")
