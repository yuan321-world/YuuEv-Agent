from contextlib import asynccontextmanager
from typing import AsyncIterator

import httpx
from fastapi import FastAPI

from app.core.config import get_settings
from app.routers.audio import router as audio_router
from app.routers.chat import router as chat_router
from app.routers.extensions import router as extensions_router
from app.routers.health import router as health_router
from app.routers.images import router as images_router
from app.routers.map import router as map_router
from app.routers.memory import router as memory_router
from app.routers.models import router as models_router
from app.routers.pet import router as pet_router


@asynccontextmanager
async def lifespan(app: FastAPI) -> AsyncIterator[None]:
    settings = get_settings()
    timeout = httpx.Timeout(settings.http_timeout_seconds)
    app.state.http_client = httpx.AsyncClient(
        timeout=timeout,
        follow_redirects=True,
        trust_env=True,
    )
    app.state.direct_http_client = httpx.AsyncClient(
        timeout=timeout,
        follow_redirects=True,
        trust_env=False,
    )
    try:
        yield
    finally:
        await app.state.http_client.aclose()
        await app.state.direct_http_client.aclose()


def create_app() -> FastAPI:
    settings = get_settings()
    app = FastAPI(
        title=settings.app_name,
        version=settings.app_version,
        lifespan=lifespan,
    )
    app.include_router(health_router)
    app.include_router(audio_router)
    app.include_router(models_router)
    app.include_router(chat_router)
    app.include_router(extensions_router)
    app.include_router(map_router)
    app.include_router(images_router)
    app.include_router(memory_router)
    app.include_router(pet_router)
    return app


app = create_app()
