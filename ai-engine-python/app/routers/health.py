from datetime import datetime, timezone

from fastapi import APIRouter, Depends

from app.core.config import Settings, get_settings
from app.core.security import verify_internal_token
from app.schemas.health import EngineHealthResponse

router = APIRouter(
    prefix="/internal/v1",
    tags=["internal-health"],
    dependencies=[Depends(verify_internal_token)],
)


@router.get("/health", response_model=EngineHealthResponse)
async def internal_health(settings: Settings = Depends(get_settings)) -> EngineHealthResponse:
    return EngineHealthResponse(
        status="UP",
        service="ai-engine-python",
        version=settings.app_version,
        timestamp=datetime.now(timezone.utc),
    )
