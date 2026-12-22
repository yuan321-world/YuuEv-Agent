from typing import Literal

from pydantic import BaseModel, Field

ReasoningEffort = Literal["none", "low", "high", "xhigh"]


class DiscoverModelsRequest(BaseModel):
    base_url: str = Field(..., min_length=1, max_length=255, description="OpenAI-compatible base URL")
    api_key: str = Field(..., min_length=1, max_length=512, description="Upstream API key")


class DiscoveredModel(BaseModel):
    id: str = Field(..., description="Upstream model ID")
    caps: list[str] = Field(default_factory=list, description="Capability tags: 推理/视觉/生图/对话")
    supports_reasoning: bool = Field(default=False)
    supports_vision: bool = Field(default=False)
    supports_image: bool = Field(default=False)


class DiscoverModelsResponse(BaseModel):
    provider_hint: str = Field(..., description="Inferred provider display name")
    models: list[DiscoveredModel] = Field(default_factory=list)
    suggested_chat_model: str | None = Field(default=None)
    suggested_image_model: str | None = Field(default=None)


class ReasoningAdapterResult(BaseModel):
    requested_effort: ReasoningEffort
    effective_effort: ReasoningEffort
    applied: bool = Field(description="Whether reasoning parameters were injected")
    downgraded: bool = Field(description="Whether unsupported model was auto-downgraded")
    request_kwargs: dict[str, object] = Field(default_factory=dict)
    extra_body: dict[str, object] = Field(default_factory=dict)
    reason: str = Field(default="")
