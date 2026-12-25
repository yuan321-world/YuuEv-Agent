import json

import httpx
import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.schemas.chat import ChatMessageInput, ChatStreamRequest, McpServerInput, ProviderConfig, SkillInput
from app.services.chat_streamer import stream_chat_completion
from app.services.extension_runtime import probe_mcp_server, select_dynamic_routes
from app.services.web_search import clear_reputation_cache, search_web_general


def test_dynamic_route_skips_tools_for_ordinary_chitchat():
    mcp = McpServerInput(code="weather", name="Weather MCP", endpoint_url="https://mcp.example.com/rpc")
    decision = select_dynamic_routes(
        user_text="你好",
        enable_web_search=False,
        enabled_plugins=["web_search", "amap_poi"],
        active_skills=[],
        mcp_servers=[mcp],
    )
    assert decision.use_web_search is False
    assert decision.active_skills == []
    assert decision.use_mcp_servers == []


def test_dynamic_route_blocks_web_search_when_plugin_disabled():
    decision = select_dynamic_routes(
        user_text="2026 年南京博物院最新展览",
        enable_web_search=True,
        enabled_plugins=["amap_poi", "image_gen"],
        active_skills=[SkillInput(code="travel_concierge", name="出行顾问", markdown="# 规则\n核对闭馆日")],
        mcp_servers=[],
    )
    assert decision.use_web_search is False
    assert len(decision.active_skills) == 1
    assert decision.active_skills[0].code == "travel_concierge"


@pytest.mark.asyncio
async def test_general_web_search_parses_google_news_rss_and_filters_poison():
    clear_reputation_cache()
    calls = {"news": 0}
    sample_rss = """<?xml version="1.0" encoding="UTF-8"?>
    <rss><channel>
      <item>
        <title>这（汉语文字）_百度百科</title>
        <link>https://baike.baidu.com/item/%E8%BF%99</link>
        <description>汉字解释</description>
      </item>
      <item>
        <title>南京博物院 2026 最新预约与周一闭馆公告</title>
        <link>https://example.org/nanjing-museum</link>
        <description>周一闭馆（法定节假日除外），每日 9:00-17:00 开放。</description>
        <source>南京发布</source>
      </item>
    </channel></rss>
    """

    async def handler(request: httpx.Request) -> httpx.Response:
        if "news.google.com" in request.url.host:
            calls["news"] += 1
            return httpx.Response(200, text=sample_rss)
        return httpx.Response(200, json={"query": {"search": []}})

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        first = await search_web_general(client, "南京博物院 开放时间", direct_http_client=client)
        second = await search_web_general(client, "南京博物院 开放时间", direct_http_client=client)

    assert len(first) == 1
    assert first[0].title == "南京博物院 2026 最新预约与周一闭馆公告"
    assert first[0].url == "https://example.org/nanjing-museum"
    assert len(second) == 1
    assert calls["news"] == 1


@pytest.mark.asyncio
async def test_general_web_search_routes_github_trending_accurately():
    clear_reputation_cache()
    trending_html = """
    <html><body>
      <article class="Box-row">
        <h2><a href="/deepseek-ai/3FS">deepseek-ai / 3FS</a></h2>
        <p class="col-9">A high-performance distributed file system.</p>
        <span itemprop="programmingLanguage">C++</span>
        <a href="/deepseek-ai/3FS/stargazers">12,700</a>
        <span>2,094 stars this week</span>
      </article>
      <article class="Box-row">
        <h2><a href="/fastrepl/anarlog">fastrepl / anarlog</a></h2>
        <p class="col-9">Open-source, local-first AI notepad.</p>
        <span itemprop="programmingLanguage">Rust</span>
        <a href="/fastrepl/anarlog/stargazers">14,181</a>
        <span>3,757 stars this week</span>
      </article>
    </body></html>
    """

    async def handler(request: httpx.Request) -> httpx.Response:
        assert request.url.host == "github.com"
        assert request.url.path == "/trending"
        assert request.url.params.get("since") == "weekly"
        return httpx.Response(200, text=trending_html)

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        items = await search_web_general(client, "这周GitHub上前十热度的项目", direct_http_client=client, max_results=10)

    assert len(items) == 2
    assert items[0].url == "https://github.com/deepseek-ai/3FS"
    assert "2,094 stars this week" in items[0].snippet
    assert items[1].url == "https://github.com/fastrepl/anarlog"


@pytest.mark.asyncio
async def test_chat_stream_injects_web_sources_and_skills():
    clear_reputation_cache()
    captured_payload: dict = {}

    rss_xml = """<?xml version="1.0" encoding="UTF-8"?>
    <rss><channel>
      <item>
        <title>Vue 3.5 官方发布说明</title>
        <link>https://docs.example.com/vue3</link>
        <description>Reactive Props Destructure 正式稳定。</description>
        <source>Vue Blog</source>
      </item>
    </channel></rss>
    """

    async def handler(request: httpx.Request) -> httpx.Response:
        if "news.google.com" in request.url.host:
            return httpx.Response(200, text=rss_xml)
        if "wikipedia.org" in request.url.host or "algolia.com" in request.url.host:
            return httpx.Response(200, json={"hits": [], "query": {"search": []}})
        captured_payload.update(json.loads(request.content.decode("utf-8")))
        sse = (
            'data: {"choices":[{"delta":{"content":"根据 [1]，Vue 3.5 稳定了 Props 解构。"}}]}\n\n'
            'data: {"choices":[],"usage":{"prompt_tokens":30,"completion_tokens":15}}\n\n'
            "data: [DONE]\n\n"
        )
        return httpx.Response(200, headers={"Content-Type": "text/event-stream"}, content=sse.encode("utf-8"))

    req = ChatStreamRequest(
        request_id="req_v32_test",
        provider_cfg=ProviderConfig(base_url="https://api.example.com/v1", api_key="sk-test"),
        model_id="deepseek-chat",
        reasoning_effort="none",
        messages=[ChatMessageInput(role="user", content="Vue 3.5 有什么新特性？")],
        preference_text="回答简洁，给出代码示例",
        enabled_plugins=["web_search"],
        active_skills=[SkillInput(code="concise_coder", name="精炼代码助手", markdown="- 仅保留最小可运行代码")],
        enable_web_search=True,
    )

    events: list[tuple[str, object]] = []
    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        async for chunk in stream_chat_completion(client, req, direct_http_client=client):
            ev_name = ""
            ev_data = ""
            for line in chunk.strip().splitlines():
                if line.startswith("event:"):
                    ev_name = line[6:].strip()
                elif line.startswith("data:"):
                    ev_data = line[5:].strip()
            events.append((ev_name, json.loads(ev_data)))

    event_names = [e[0] for e in events]
    assert "sources" in event_names
    assert "token" in event_names
    assert "done" in event_names

    sys_msg = captured_payload["messages"][0]["content"]
    assert "精炼代码助手" in sys_msg
    assert "Vue 3.5 官方发布说明" in sys_msg
    assert "回答简洁，给出代码示例" in sys_msg


@pytest.mark.asyncio
async def test_probe_mcp_server_discovers_tools_over_jsonrpc():
    async def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content.decode("utf-8"))
        method = body.get("method")
        if method == "initialize":
            return httpx.Response(
                200,
                headers={"Mcp-Session-Id": "sess-1"},
                json={"jsonrpc": "2.0", "id": 1, "result": {"serverInfo": {"name": "DemoMCP"}}},
            )
        if method == "tools/list":
            assert request.headers.get("Mcp-Session-Id") == "sess-1"
            return httpx.Response(
                200,
                json={
                    "jsonrpc": "2.0",
                    "id": 2,
                    "result": {
                        "tools": [
                            {"name": "get_weather", "description": "Fetch live weather"},
                            {"name": "search_docs", "description": "Search internal docs"},
                        ]
                    },
                },
            )
        return httpx.Response(404)

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        res = await probe_mcp_server(client, "https://mcp.example.com/rpc", {}, direct_http_client=client)

    assert res.reachable is True
    assert res.server_name == "DemoMCP"
    assert [t.name for t in res.tools] == ["get_weather", "search_docs"]


def test_mcp_probe_endpoint_requires_internal_token():
    with TestClient(app) as client:
        assert client.post("/internal/v1/extensions/mcp/probe", json={"endpoint_url": "https://mcp.example.com"}).status_code == 403
