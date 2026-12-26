import httpx
import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.schemas.chat import ProviderConfig
from app.schemas.pet import PetChatRequest
from app.services.pet_chat import generate_pet_chat_reply, parse_pet_reply


def test_pet_chat_internal_endpoint_requires_token():
    with TestClient(app) as client:
        assert client.post("/internal/v1/pet/chat", json={}).status_code == 403


def test_parse_pet_reply_json_and_fallback():
    res = parse_pet_reply('```json\n{"reply": "嘿嘿，被夸得都有点害羞啦！", "mood": "shy"}\n```')
    assert res.mood == "shy"
    assert "害羞" in res.reply

    fallback = parse_pet_reply("啊哈！我想到一个超棒的点子！")
    assert fallback.mood == "eureka"
    assert "点子" in fallback.reply


@pytest.mark.asyncio
async def test_generate_pet_chat_reply_calls_upstream_and_parses_mood():
    async def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "message": {
                            "content": '{"reply": "晚上好呀！今天辛苦了，要不要一起摸会儿鱼？", "mood": "curtsy"}'
                        }
                    }
                ]
            },
        )

    req = PetChatRequest(
        provider_cfg=ProviderConfig(base_url="https://open.bigmodel.cn/api/paas/v4", api_key="sk-test"),
        model_id="glm-4-flash-250414",
        message="晚上好 Yuu 酱",
        user_nickname="admin",
    )
    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        out = await generate_pet_chat_reply(client, req, direct_http_client=client)
    assert out.mood == "curtsy"
    assert "晚上好" in out.reply


@pytest.mark.asyncio
async def test_generate_pet_chat_reply_injects_selected_persona():
    captured: dict = {}

    async def handler(request: httpx.Request) -> httpx.Response:
        import json

        captured["body"] = json.loads(request.content.decode("utf-8"))
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "message": {
                            "content": '{"reply": "又打算半夜重构？上次那个TODO还没清呢。", "mood": "thinking"}'
                        }
                    }
                ]
            },
        )

    req = PetChatRequest(
        provider_cfg=ProviderConfig(base_url="https://open.bigmodel.cn/api/paas/v4", api_key="sk-test"),
        model_id="glm-4-flash-250414",
        message="我今晚准备重构一下前端",
        persona="roast",
    )
    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        out = await generate_pet_chat_reply(client, req, direct_http_client=client)
    assert out.mood == "thinking"
    sys_msg = captured["body"]["messages"][0]["content"]
    assert "毒舌吐槽役" in sys_msg
