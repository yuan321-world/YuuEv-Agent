from fastapi import APIRouter, Depends, Request

from app.schemas.pet import PetChatRequest, PetChatResponse
from app.core.security import verify_internal_token
from app.services.pet_chat import generate_pet_chat_reply

router = APIRouter(
    prefix="/internal/v1/pet",
    tags=["pet"],
    dependencies=[Depends(verify_internal_token)],
)


@router.post("/chat", response_model=PetChatResponse)
async def pet_chat(payload: PetChatRequest, req: Request) -> PetChatResponse:
    return await generate_pet_chat_reply(
        http_client=req.app.state.http_client,
        direct_http_client=req.app.state.direct_http_client,
        request=payload,
    )
