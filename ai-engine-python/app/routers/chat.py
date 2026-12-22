from fastapi import APIRouter, Depends, Request
from fastapi.responses import StreamingResponse

from app.core.security import verify_internal_token
from app.schemas.chat import ChatStreamRequest, StopStreamResponse
from app.services.chat_streamer import stream_chat_completion, stream_registry

router = APIRouter(
    prefix="/internal/v1/chat",
    tags=["chat"],
    dependencies=[Depends(verify_internal_token)],
)


@router.post("/stream")
async def chat_stream_endpoint(
    payload: ChatStreamRequest,
    request: Request,
) -> StreamingResponse:
    generator = stream_chat_completion(
        http_client=request.app.state.http_client,
        request=payload,
        direct_http_client=getattr(request.app.state, "direct_http_client", None),
    )
    return StreamingResponse(
        generator,
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
        },
    )


@router.post("/stop/{request_id}", response_model=StopStreamResponse)
async def stop_chat_stream_endpoint(request_id: str) -> StopStreamResponse:
    cancelled = stream_registry.cancel(request_id)
    return StopStreamResponse(request_id=request_id, cancelled=cancelled)
