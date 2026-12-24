from fastapi import APIRouter, Depends, Request
from fastapi.responses import StreamingResponse

from app.core.security import verify_internal_token
from app.schemas.map import (
    MapAskRequest,
    MapExploreRequest,
    MapPlanRouteRequest,
    MapPlanRouteResponse,
)
from app.services.map_agent import stream_map_ask, stream_map_explore
from app.services.route_planner import plan_route_draft

router = APIRouter(
    prefix="/internal/v1/map",
    tags=["map"],
    dependencies=[Depends(verify_internal_token)],
)


@router.post("/explore/stream")
async def map_explore_stream_endpoint(
    payload: MapExploreRequest,
    request: Request,
) -> StreamingResponse:
    generator = stream_map_explore(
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


@router.post("/ask/stream")
async def map_ask_stream_endpoint(
    payload: MapAskRequest,
    request: Request,
) -> StreamingResponse:
    generator = stream_map_ask(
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


@router.post("/plan-route", response_model=MapPlanRouteResponse)
async def map_plan_route_endpoint(
    payload: MapPlanRouteRequest,
    request: Request,
) -> MapPlanRouteResponse:
    return await plan_route_draft(
        http_client=request.app.state.http_client,
        request=payload,
        direct_http_client=getattr(request.app.state, "direct_http_client", None),
    )
