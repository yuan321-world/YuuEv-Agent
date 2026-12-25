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


class SkillInput(BaseModel):
    code: str = Field(..., min_length=1, max_length=64)
    name: str = Field(default="", max_length=128)
    markdown: str = Field(default="", max_length=16000)


class McpServerInput(BaseModel):
    code: str = Field(..., min_length=1, max_length=64)
    name: str = Field(default="", max_length=128)
    endpoint_url: str = Field(..., min_length=1, max_length=512)
    headers: dict[str, str] = Field(default_factory=dict)


class LongTermMemoryInput(BaseModel):
    category: str = Field(default="FACT", max_length=32)
    content: str = Field(..., min_length=1, max_length=500)


class HistoryRecallInput(BaseModel):
    session_id: int
    session_title: str = Field(default="", max_length=128)
    date_label: str = Field(default="", max_length=32)
    snippet: str = Field(..., min_length=1, max_length=1200)


class ChatStreamRequest(BaseModel):
    request_id: str = Field(..., min_length=1, max_length=128)
    provider_cfg: ProviderConfig
    model_id: str = Field(..., min_length=1, max_length=128)
    reasoning_effort: ReasoningEffort = "high"
    messages: list[ChatMessageInput] = Field(..., min_length=1)
    preference_text: str | None = None
    context_summary: str | None = None
    long_term_memories: list[LongTermMemoryInput] = Field(default_factory=list)
    history_recalls: list[HistoryRecallInput] = Field(default_factory=list)
    attachments: list[AttachmentInput] = Field(default_factory=list)
    enabled_plugins: list[str] = Field(default_factory=list)
    active_skills: list[SkillInput | str] = Field(default_factory=list)
    mcp_servers: list[McpServerInput] = Field(default_factory=list)
    enable_web_search: bool = False
    enable_image_gen: bool = False
    enable_browser_use: bool = False
    browser_max_steps: int = Field(default=12, ge=1, le=12)


class StopStreamResponse(BaseModel):
    request_id: str
    cancelled: bool
