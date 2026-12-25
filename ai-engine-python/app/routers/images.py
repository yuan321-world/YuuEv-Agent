from fastapi import APIRouter, Depends, Request

from app.core.security import verify_internal_token
from app.schemas.image import ImageGenerateRequest, ImageGenerateResponse
from app.services.image_generator import generate_image

router = APIRouter(
    prefix="/internal/v1/images",
    tags=["images"],
    dependencies=[Depends(verify_internal_token)],
)


@router.post("/generate", response_model=ImageGenerateResponse)
async def generate_image_endpoint(
    payload: ImageGenerateRequest,
    request: Request,
) -> ImageGenerateResponse:
    return await generate_image(
        http_client=request.app.state.http_client,
        request=payload,
        direct_http_client=getattr(request.app.state, "direct_http_client", None),
    )
