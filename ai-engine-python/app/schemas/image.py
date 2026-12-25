from typing import Literal

from pydantic import BaseModel, Field

from app.schemas.chat import ProviderConfig


class ImageGenerateRequest(BaseModel):
    provider_cfg: ProviderConfig
    model_id: str = Field(..., min_length=1, max_length=128)
    prompt: str = Field(..., min_length=1, max_length=2000)
    aspect_ratio: Literal["1:1", "16:9", "3:4"] = "1:1"


class ImageGenerateResponse(BaseModel):
    image_base64: str
    mime_type: str = "image/png"
    revised_prompt: str = ""
    size: str = "1024x1024"
    elapsed_ms: int = 0
