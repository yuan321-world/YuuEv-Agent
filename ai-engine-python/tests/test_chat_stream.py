import json

import httpx
import pytest
from fastapi.testclient import TestClient

from app.core.config import get_settings
from app.main import app
from app.schemas.chat import ChatMessageInput, ChatStreamRequest, ProviderConfig
from app.services.chat_streamer import ThinkTagSplitter, stream_chat_completion, stream_registry
from app.services.reasoning_adapter import adapt_reasoning_params


def test_think_tag_splitter_handles_split_markers():
    splitter = ThinkTagSplitter()
    events = []
    for chunk in ["<thi", "nk>先分析", "步骤1</th", "ink>最终", "回答"]:
        events.extend(splitter.feed(chunk))
    events.extend(splitter.flush())

    cot_text = "".join(text for kind, text in events if kind == "cot")
    ans_text = "".join(text for kind, text in events if kind == "token")
    assert cot_text == "先分析步骤1"
    assert ans_text == "最终回答"


def test_zhipu_reasoning_adapter_and_flash_downgrade():
    flash = adapt_reasoning_params(
        model_id="glm-4-flash",
        reasoning_effort="high",
        base_url="https://open.bigmodel.cn/api/paas/v4",
    )
    assert flash.applied is False
    assert flash.downgraded is True
    assert flash.extra_body == {}

    z1 = adapt_reasoning_params(
        model_id="glm-z1-flash",
        reasoning_effort="high",
        base_url="https://open.bigmodel.cn/api/paas/v4",
    )
    assert z1.applied is True
    assert z1.extra_body == {"thinking": {"type": "enabled"}}


@pytest.mark.asyncio
async def test_stream_chat_completion_emits_cot_token_and_done():
    sse_lines = [
        'data: {"choices":[{"delta":{"reasoning_content":"先推导思路"}}]}\n\n',
        'data: {"choices":[{"delta":{"content":"你好，"}}]}\n\n',
        'data: {"choices":[{"delta":{"content":"YuuEv！"}}]}\n\n',
        'data: {"choices":[],"usage":{"prompt_tokens":18,"completion_tokens":9}}\n\n',
        "data: [DONE]\n\n",
    ]

    async def handler(request: httpx.Request) -> httpx.Response:
        assert str(request.url) == "https://api.siliconflow.cn/v1/chat/completions"
        assert request.headers["Authorization"] == "Bearer sk-test-sf"
        return httpx.Response(
            200,
            headers={"Content-Type": "text/event-stream"},
            content="".join(sse_lines).encode("utf-8"),
        )

    transport = httpx.MockTransport(handler)
    req = ChatStreamRequest(
        request_id="req-unit-1",
        provider_cfg=ProviderConfig(
            base_url="https://api.siliconflow.cn/v1",
            api_key="sk-test-sf",
        ),
        model_id="deepseek-ai/DeepSeek-R1-Distill-Qwen-7B",
        reasoning_effort="low",
        messages=[ChatMessageInput(role="user", content="你好")],
    )

    frames: list[tuple[str, dict]] = []
    async with httpx.AsyncClient(transport=transport) as client:
        async for raw_frame in stream_chat_completion(client, req):
            event_name = ""
            data_str = ""
            for line in raw_frame.strip().splitlines():
                if line.startswith("event:"):
                    event_name = line[6:].strip()
                elif line.startswith("data:"):
                    data_str = line[5:].strip()
            frames.append((event_name, json.loads(data_str)))

    assert frames[0][0] == "status"
    assert [d["delta"] for e, d in frames if e == "cot"] == ["先推导思路"]
    assert "".join(d["delta"] for e, d in frames if e == "token") == "你好，YuuEv！"
    done_payload = [d for e, d in frames if e == "done"][0]
    assert done_payload["usage"] == {"promptTokens": 18, "completionTokens": 9}
    assert done_payload["stopped"] is False


def test_chat_internal_endpoints_require_internal_token():
    with TestClient(app) as client:
        resp_stream = client.post("/internal/v1/chat/stream", json={})
        assert resp_stream.status_code == 403

        resp_stop = client.post("/internal/v1/chat/stop/req-missing")
        assert resp_stop.status_code == 403

        token = get_settings().internal_service_token
        ev = stream_registry.register("req-live-cancel")
        try:
            resp_ok = client.post(
                "/internal/v1/chat/stop/req-live-cancel",
                headers={"X-Internal-Token": token},
            )
            assert resp_ok.status_code == 200
            assert resp_ok.json() == {"request_id": "req-live-cancel", "cancelled": True}
            assert ev.is_set() is True
        finally:
            stream_registry.unregister("req-live-cancel")
