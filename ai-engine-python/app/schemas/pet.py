from typing import Literal

from pydantic import BaseModel, Field

from app.schemas.chat import ProviderConfig

PetMood = Literal["idle", "happy", "shy", "thinking", "eureka", "curtsy", "yawn", "error"]
PetPersona = Literal["maid", "tsundere", "cute", "roast"]


class PetChatMessageInput(BaseModel):
    role: Literal["user", "assistant"]
    content: str = Field(..., min_length=1, max_length=1000)


class PetChatRequest(BaseModel):
    provider_cfg: ProviderConfig
    model_id: str = Field(..., min_length=1, max_length=128)
    message: str = Field(..., min_length=1, max_length=1000)
    history: list[PetChatMessageInput] = Field(default_factory=list)
    user_nickname: str | None = Field(default=None, max_length=64)
    preference_text: str | None = Field(default=None, max_length=2000)
    current_time_label: str | None = Field(default=None, max_length=64)
    persona: PetPersona = "maid"


class PetChatResponse(BaseModel):
    reply: str
    mood: PetMood = "idle"
