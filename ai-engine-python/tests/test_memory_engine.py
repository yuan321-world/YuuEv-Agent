import json

import httpx
import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.schemas.chat import (
    ChatMessageInput,
    ChatStreamRequest,
    HistoryRecallInput,
    LongTermMemoryInput,
    ProviderConfig,
)
from app.schemas.memory import (
    CompressContextRequest,
    ExistingMemoryItem,
    MemoryExtractRequest,
)
from app.services.chat_streamer import _build_messages
from app.services.memory_engine import compress_conversation_context, extract_user_memories


def test_memory_internal_endpoints_require_token():
    with TestClient(app) as client:
        assert client.post("/internal/v1/memory/extract", json={}).status_code == 403
        assert client.post("/internal/v1/memory/compress-context", json={}).status_code == 403


@pytest.mark.asyncio
async def test_extract_user_memories_parses_add_update_and_deduplicates():
    llm_reply = """```json
    {
      "operations": [
        {"action": "add", "category": "PROFILE", "content": "用户常驻南京", "target_id": null},
        {"action": "update", "category": "PROJECT", "content": "正在开发 YuuEv 多智能体地图与对话系统", "target_id": 12},
        {"action": "add", "category": "PREFERENCE", "content": "饮食偏清淡不吃辣", "target_id": null}
      ]
    }
    ```"""

    async def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"choices": [{"message": {"content": llm_reply}}]})

    req = MemoryExtractRequest(
        provider_cfg=ProviderConfig(base_url="https://api.example.com/v1", api_key="sk-test"),
        model_id="glm-4-flash-250414",
        user_message="我在南京，饮食清淡不吃辣，最近在完善 YuuEv 的记忆库",
        assistant_message="好的，我会帮你设计记忆库方案。",
        existing_memories=[
            ExistingMemoryItem(id=10, category="PREFERENCE", content="饮食偏清淡不吃辣"),
            ExistingMemoryItem(id=12, category="PROJECT", content="正在开发 YuuEv"),
        ],
    )

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        res = await extract_user_memories(client, req, direct_http_client=client)

    # Duplicate PREFERENCE item filtered out; PROFILE add + PROJECT update retained
    assert len(res.operations) == 2
    assert res.operations[0].action == "add"
    assert res.operations[0].category == "PROFILE"
    assert res.operations[1].action == "update"
    assert res.operations[1].target_id == 12


@pytest.mark.asyncio
async def test_compress_context_uses_llm_and_falls_back_gracefully():
    captured_prompts: list[str] = []

    async def ok_handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content.decode("utf-8"))
        captured_prompts.append(body["messages"][1]["content"])
        return httpx.Response(
            200,
            json={"choices": [{"message": {"content": "<think>整理要点</think>- 核心目标：实现三层记忆库\n- 已定方案：MySQL 存 user_memory 与滚动摘要"}}]},
        )

    async def err_handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(502, text="bad gateway")

    req = CompressContextRequest(
        provider_cfg=ProviderConfig(base_url="https://api.example.com/v1", api_key="sk-test"),
        model_id="glm-4-flash-250414",
        existing_summary="前期已完成 V1~V3 基础功能。",
        focus_instruction="重点保留数据库表字段与接口契约",
        messages=[
            ChatMessageInput(role="user", content="请帮我实现跨会话记忆库与上下文压缩"),
            ChatMessageInput(role="assistant", content="我们采用 user_memory 表和滚动摘要方案。"),
        ],
    )

    async with httpx.AsyncClient(transport=httpx.MockTransport(ok_handler)) as client:
        res_ok = await compress_conversation_context(client, req, direct_http_client=client)
    assert res_ok.used_fallback is False
    assert "<think>" not in res_ok.summary
    assert "三层记忆库" in res_ok.summary
    assert captured_prompts and "重点保留数据库表字段与接口契约" in captured_prompts[0]

    async with httpx.AsyncClient(transport=httpx.MockTransport(err_handler)) as client:
        res_fb = await compress_conversation_context(client, req, direct_http_client=client)
    assert res_fb.used_fallback is True
    assert "跨会话记忆库" in res_fb.summary


def test_chat_messages_builder_injects_three_memory_tiers():
    req = ChatStreamRequest(
        request_id="req_mem_1",
        provider_cfg=ProviderConfig(base_url="https://api.example.com/v1", api_key="sk-test"),
        model_id="glm-4.5-flash",
        messages=[ChatMessageInput(role="user", content="延续上次那个方案继续写")],
        preference_text="回答简洁",
        context_summary="前 12 轮已确定 Spring Boot 3 + Vue 3 架构。",
        long_term_memories=[LongTermMemoryInput(category="PROJECT", content="开发 YuuEv 项目")],
        history_recalls=[
            HistoryRecallInput(
                session_id=5,
                session_title="记忆库设计",
                date_label="12-24",
                snippet="用户：做跨会话记忆库\n助手：新增 user_memory 表",
            )
        ],
    )
    msgs = _build_messages(req)
    sys_content = msgs[0]["content"]
    assert "开发 YuuEv 项目" in sys_content
    assert "记忆库设计" in sys_content
    assert "前 12 轮已确定 Spring Boot 3 + Vue 3 架构" in sys_content
