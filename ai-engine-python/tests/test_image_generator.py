import base64

import httpx
import pytest
from fastapi import HTTPException
from fastapi.testclient import TestClient

from app.main import app
from app.schemas.chat import ProviderConfig
from app.schemas.image import ImageGenerateRequest
from app.services.image_generator import generate_image, map_aspect_ratio_to_size

SAMPLE_PNG = b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDRfake-png-payload"
SAMPLE_JPG = b"\xff\xd8\xff\xe0\x00\x10JFIFfake-jpg-payload"


def test_aspect_ratio_size_mapping():
    assert map_aspect_ratio_to_size("1:1", "https://open.bigmodel.cn/api/paas/v4", "cogview-3-flash") == "1024x1024"
    assert map_aspect_ratio_to_size("16:9", "https://open.bigmodel.cn/api/paas/v4", "cogview-3-flash") == "1344x768"
    assert map_aspect_ratio_to_size("3:4", "https://open.bigmodel.cn/api/paas/v4", "cogview-3-flash") == "864x1152"
    assert map_aspect_ratio_to_size("16:9", "https://api-inference.modelscope.cn/v1", "Qwen/Qwen-Image") == "1280x720"
    assert map_aspect_ratio_to_size("16:9", "https://api.openai.com/v1", "gpt-image-1") == "1536x1024"
    assert map_aspect_ratio_to_size("16:9", "https://api.openai.com/v1", "dall-e-3") == "1792x1024"


@pytest.mark.asyncio
async def test_generate_image_downloads_upstream_url_to_base64():
    async def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/images/generations"):
            return httpx.Response(
                200,
                json={"data": [{"url": "https://cdn.bigmodel.cn/mock/generated.png", "revised_prompt": "A calm river"}]},
            )
        return httpx.Response(200, headers={"Content-Type": "image/png"}, content=SAMPLE_PNG)

    req = ImageGenerateRequest(
        provider_cfg=ProviderConfig(
            base_url="https://open.bigmodel.cn/api/paas/v4",
            api_key="test-key",
        ),
        model_id="cogview-3-flash",
        prompt="极简水墨江南小桥",
        aspect_ratio="16:9",
    )
    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        res = await generate_image(client, req, direct_http_client=client)

    assert res.mime_type == "image/png"
    assert res.size == "1344x768"
    assert res.revised_prompt == "A calm river"
    assert base64.b64decode(res.image_base64) == SAMPLE_PNG


@pytest.mark.asyncio
async def test_generate_image_accepts_b64_json_directly():
    b64_str = base64.b64encode(SAMPLE_PNG).decode("ascii")

    async def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"data": [{"b64_json": b64_str}]})

    req = ImageGenerateRequest(
        provider_cfg=ProviderConfig(base_url="https://api.openai.com/v1", api_key="sk-test"),
        model_id="dall-e-3",
        prompt="minimalist line art",
        aspect_ratio="1:1",
    )
    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        res = await generate_image(client, req, direct_http_client=client)

    assert res.mime_type == "image/png"
    assert base64.b64decode(res.image_base64) == SAMPLE_PNG


@pytest.mark.asyncio
async def test_generate_pollinations_image_success_and_rate_limit():
    async def ok_handler(request: httpx.Request) -> httpx.Response:
        assert request.url.path.startswith("/prompt/")
        assert request.url.params.get("width") == "768"
        assert request.url.params.get("height") == "1024"
        assert request.url.params.get("model") == "sana"
        return httpx.Response(200, headers={"Content-Type": "image/jpeg"}, content=SAMPLE_JPG)

    req = ImageGenerateRequest(
        provider_cfg=ProviderConfig(base_url="https://image.pollinations.ai", api_key="no-key-required"),
        model_id="pollinations/sana",
        prompt="minimalist snow mountain ink painting",
        aspect_ratio="3:4",
    )
    async with httpx.AsyncClient(transport=httpx.MockTransport(ok_handler)) as client:
        res = await generate_image(client, req, direct_http_client=client)

    assert res.mime_type == "image/jpeg"
    assert res.size == "768x1024"
    assert base64.b64decode(res.image_base64) == SAMPLE_JPG

    async def limit_handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            402,
            json={"error": {"code": "FREE_LIMIT", "message": "Free limit reached. Retry after 18s."}},
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(limit_handler)) as client:
        with pytest.raises(HTTPException) as exc_info:
            await generate_image(client, req, direct_http_client=client)
    assert exc_info.value.status_code == 429
    assert "18 秒" in exc_info.value.detail["message"]


def test_images_internal_endpoint_requires_internal_token():
    with TestClient(app) as client:
        assert client.post("/internal/v1/images/generate", json={}).status_code == 403
