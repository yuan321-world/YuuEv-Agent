from datetime import datetime

from pydantic import BaseModel, Field


class EngineHealthResponse(BaseModel):
    status: str = Field(default="UP", description="Service health status")
    service: str = Field(default="ai-engine-python", description="Service identifier")
    version: str = Field(..., description="Engine version")
    timestamp: datetime = Field(..., description="UTC timestamp")
