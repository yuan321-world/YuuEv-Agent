from typing import Literal

from pydantic import BaseModel, Field

from app.schemas.chat import ChatMessageInput, ProviderConfig

MemoryCategory = Literal["PROFILE", "PREFERENCE", "PROJECT", "FACT"]


class ExistingMemoryItem(BaseModel):
    id: int
    category: str = "FACT"
    content: str = Field(default="", max_length=500)


class MemoryExtractRequest(BaseModel):
    provider_cfg: ProviderConfig
    model_id: str = Field(..., min_length=1, max_length=128)
    user_message: str = Field(..., min_length=1, max_length=8000)
    assistant_message: str = Field(default="", max_length=8000)
    existing_memories: list[ExistingMemoryItem] = Field(default_factory=list)


class MemoryOperation(BaseModel):
    action: Literal["add", "update"]
    category: MemoryCategory = "FACT"
    content: str = Field(..., min_length=2, max_length=300)
    target_id: int | None = None


class MemoryExtractResponse(BaseModel):
    operations: list[MemoryOperation] = Field(default_factory=list)


class CompressContextRequest(BaseModel):
    provider_cfg: ProviderConfig
    model_id: str = Field(..., min_length=1, max_length=128)
    existing_summary: str | None = None
    focus_instruction: str | None = Field(default=None, max_length=300)
    messages: list[ChatMessageInput] = Field(..., min_length=1)


class CompressContextResponse(BaseModel):
    summary: str
    used_fallback: bool = False
