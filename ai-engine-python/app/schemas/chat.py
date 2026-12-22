from typing import Literal

from pydantic import BaseModel, Field

from app.schemas.models import ReasoningEffort


class ProviderConfig(BaseModel):
    base_url: str = Field(..., min_length=1, max_length=255)
    api_key: str = Field(..., min_length=1, max_length=512)


class ChatMessageInput(BaseModel):
    role: Literal["system", "user", "assistant"]
    content: str = Field(default="")


class AttachmentInput(BaseModel):
    file_id: str | None = None
    name: str = Field(..., min_length=1, max_length=255)
    mime_type: str | None = None
    text_content: str | None = None
    image_data_url: str | None = None


class ChatStreamRequest(BaseModel):
    request_id: str = Field(..., min_length=1, max_length=128)
    provider_cfg: ProviderConfig
    model_id: str = Field(..., min_length=1, max_length=128)
    reasoning_effort: ReasoningEffort = "high"
    messages: list[ChatMessageInput] = Field(..., min_length=1)
    preference_text: str | None = None
    attachments: list[AttachmentInput] = Field(default_factory=list)
    enabled_plugins: list[str] = Field(default_factory=list)
    active_skills: list[str] = Field(default_factory=list)
    enable_web_search: bool = False
    enable_image_gen: bool = False


class StopStreamResponse(BaseModel):
    request_id: str
    cancelled: bool
