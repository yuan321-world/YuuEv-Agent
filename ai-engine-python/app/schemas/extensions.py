from pydantic import BaseModel, Field


class McpProbeRequest(BaseModel):
    endpoint_url: str = Field(..., min_length=1, max_length=512)
    headers: dict[str, str] = Field(default_factory=dict)


class McpToolInfo(BaseModel):
    name: str
    description: str = ""


class McpProbeResponse(BaseModel):
    reachable: bool
    server_name: str = ""
    tools: list[McpToolInfo] = Field(default_factory=list)
    error: str | None = None
