from fastapi import APIRouter, Depends, Request

from app.core.security import verify_internal_token
from app.schemas.extensions import McpProbeRequest, McpProbeResponse
from app.services.extension_runtime import probe_mcp_server

router = APIRouter(
    prefix="/internal/v1/extensions",
    tags=["extensions"],
    dependencies=[Depends(verify_internal_token)],
)


@router.post("/mcp/probe", response_model=McpProbeResponse)
async def probe_mcp_endpoint(
    payload: McpProbeRequest,
    request: Request,
) -> McpProbeResponse:
    return await probe_mcp_server(
        http_client=request.app.state.http_client,
        endpoint_url=payload.endpoint_url,
        headers=payload.headers,
        direct_http_client=getattr(request.app.state, "direct_http_client", None),
    )
