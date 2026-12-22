from fastapi import APIRouter, Depends, Request

from app.core.security import verify_internal_token
from app.schemas.models import DiscoverModelsRequest, DiscoverModelsResponse
from app.services.model_discovery import discover_models

router = APIRouter(
    prefix="/internal/v1/models",
    tags=["internal-models"],
    dependencies=[Depends(verify_internal_token)],
)


@router.post("/discover", response_model=DiscoverModelsResponse)
async def discover_provider_models(
    payload: DiscoverModelsRequest,
    request: Request,
) -> DiscoverModelsResponse:
    return await discover_models(
        http_client=request.app.state.http_client,
        base_url=payload.base_url,
        api_key=payload.api_key,
        direct_http_client=getattr(request.app.state, "direct_http_client", None),
    )
