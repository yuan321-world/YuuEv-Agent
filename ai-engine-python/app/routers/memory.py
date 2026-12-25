from fastapi import APIRouter, Depends, Request

from app.core.security import verify_internal_token
from app.schemas.memory import (
    CompressContextRequest,
    CompressContextResponse,
    MemoryExtractRequest,
    MemoryExtractResponse,
)
from app.services.memory_engine import compress_conversation_context, extract_user_memories

router = APIRouter(
    prefix="/internal/v1/memory",
    tags=["memory"],
    dependencies=[Depends(verify_internal_token)],
)


@router.post("/extract", response_model=MemoryExtractResponse)
async def extract_memories_endpoint(
    payload: MemoryExtractRequest,
    request: Request,
) -> MemoryExtractResponse:
    return await extract_user_memories(
        http_client=request.app.state.http_client,
        request=payload,
        direct_http_client=getattr(request.app.state, "direct_http_client", None),
    )


@router.post("/compress-context", response_model=CompressContextResponse)
async def compress_context_endpoint(
    payload: CompressContextRequest,
    request: Request,
) -> CompressContextResponse:
    return await compress_conversation_context(
        http_client=request.app.state.http_client,
        request=payload,
        direct_http_client=getattr(request.app.state, "direct_http_client", None),
    )
