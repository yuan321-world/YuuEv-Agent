import json

import httpx
import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.schemas.chat import ProviderConfig
from app.schemas.map import MapExploreRequest, MapPlaceInput, MapWeatherInput
from app.services.map_agent import parse_structured_explore_markdown, stream_map_explore
from app.services.web_search import clear_reputation_cache, search_place_reputation


def test_parse_structured_explore_markdown_extracts_four_sections():
    md = """
### AI 推荐理由
- 南京历史最厚重的博物院，一院六馆展陈丰富
- 民国馆沉浸式街景非常适合拍照打卡

### 必看亮点与玩法
- 历史馆镇馆之宝金缕玉衣
- 民国馆怀旧街区与邮政局盖章

### 真实避坑提醒
- 周一闭馆，务必提前在官方小程序免费预约
- 节假日中午入园排队较长

### 最佳时段与顺路贴士
- 建议 09:00 第一批入馆，下午顺路逛明故宫或老门东
"""
    nearby = [
        MapPlaceInput(
            poi_id="B00190B8F2",
            name="明故宫遗址公园",
            place_type="SPOT",
            distance_meters=900,
            lng=118.818,
            lat=32.041,
        )
    ]
    sources = [{"label": "高德地图 POI 实况", "url": ""}]
    card = parse_structured_explore_markdown(md, nearby, sources)

    assert len(card["recommendReasons"]) == 2
    assert len(card["mustItems"]) == 2
    assert len(card["pitfalls"]) == 2
    assert len(card["tips"]) == 1
    assert card["nearbyPairs"][0]["poiId"] == "B00190B8F2"
    assert card["sources"] == sources


def test_parse_structured_explore_markdown_preserves_leading_times_and_numbers():
    md = """
### AI 推荐理由
- 2小时轻松逛完核心地标
1. 3号线直达景区入口

### 必看亮点与玩法
- **17:30-19:00** 晚霞与亮灯交替最出片
2、3.5公里沿江步道适合漫步

### 真实避坑提醒
- 10点前入园可避开旅行团高峰
3.5小时全线较累建议选精华段

### 最佳时段与顺路贴士
- 18:00后光线佳，夜景效果更佳
- 9:30开门前15分钟排队最省时
"""
    card = parse_structured_explore_markdown(md, [], [])
    assert card["recommendReasons"] == ["2小时轻松逛完核心地标", "3号线直达景区入口"]
    assert card["mustItems"] == ["17:30-19:00 晚霞与亮灯交替最出片", "3.5公里沿江步道适合漫步"]
    assert card["pitfalls"] == ["10点前入园可避开旅行团高峰", "3.5小时全线较累建议选精华段"]
    assert card["tips"] == ["18:00后光线佳，夜景效果更佳", "9:30开门前15分钟排队最省时"]


@pytest.mark.asyncio
async def test_stream_map_explore_emits_status_sources_tokens_card_and_done():
    llm_sse = (
        'data: {"choices":[{"delta":{"content":"### AI 推荐理由\\n- 评分高、味道正\\n### 必点菜品与特色\\n- 牛肉锅贴\\n### 真实避坑提醒\\n- 饭点排队久\\n### 最佳时段与顺路贴士\\n- 错峰下午茶时段去"}}]}\n\n'
        'data: {"choices":[],"usage":{"prompt_tokens":120,"completion_tokens":45}}\n\n'
        "data: [DONE]\n\n"
    )

    async def handler(request: httpx.Request) -> httpx.Response:
        if "bing.com" in str(request.url):
            return httpx.Response(200, text="<html></html>")
        return httpx.Response(
            200,
            headers={"Content-Type": "text/event-stream"},
            content=llm_sse.encode("utf-8"),
        )

    req = MapExploreRequest(
        request_id="map_req_1",
        provider_cfg=ProviderConfig(
            base_url="https://open.bigmodel.cn/api/paas/v4",
            api_key="test-key",
        ),
        model_id="glm-4.5-flash",
        poi_detail=MapPlaceInput(
            poi_id="B0FFG82K1P",
            city_code="nanjing",
            city_name="南京",
            place_type="FOOD",
            name="李记清真馆",
            rating=4.8,
            avg_cost="人均 ¥36",
        ),
        weather=MapWeatherInput(city="南京市", weather="晴", temperature="8"),
        nearby_pois=[
            MapPlaceInput(poi_id="B001", name="夫子庙", place_type="SPOT", distance_meters=650)
        ],
    )

    events: list[tuple[str, object]] = []
    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        async for frame in stream_map_explore(client, req, direct_http_client=client):
            ev = ""
            data = ""
            for line in frame.strip().splitlines():
                if line.startswith("event:"):
                    ev = line[6:].strip()
                elif line.startswith("data:"):
                    data = line[5:].strip()
            events.append((ev, json.loads(data)))

    names = [e for e, _ in events]
    assert "status" in names
    assert "sources" in names
    assert "token" in names
    assert "place_card" in names
    assert names[-1] == "done"

    card = [p for e, p in events if e == "place_card"][0]
    assert isinstance(card, dict)
    assert card["mustItems"] == ["牛肉锅贴"]
    assert card["nearbyPairs"][0]["name"] == "夫子庙"
    assert card["modelId"] == "glm-4.5-flash"
    assert card["cacheHit"] is False


@pytest.mark.asyncio
async def test_web_search_reputation_caches_results_in_memory():
    clear_reputation_cache()
    calls = 0

    async def handler(request: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        if "news.google.com" in request.url.host:
            rss_body = (
                '<?xml version="1.0" encoding="UTF-8"?><rss><channel>'
                "<item><title>南普陀寺避坑攻略</title>"
                "<link>https://example.com/guide</link>"
                "<description>建议提前小程序预约，免费入园。</description>"
                "<source>旅行攻略</source></item>"
                "</channel></rss>"
            )
            return httpx.Response(200, text=rss_body)
        return httpx.Response(200, json={"query": {"search": []}})

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        first = await search_place_reputation(client, "厦门", "南普陀寺", "SPOT", direct_http_client=client)
        second = await search_place_reputation(client, "厦门", "南普陀寺", "SPOT", direct_http_client=client)

    assert calls == 2  # 1 Google News + 1 Wikipedia on miss; 0 on cache hit
    assert len(first) == 1
    assert len(second) == 1
    assert second[0].title == "南普陀寺避坑攻略"


def test_map_internal_endpoints_require_internal_token():
    with TestClient(app) as client:
        assert client.post("/internal/v1/map/explore/stream", json={}).status_code == 403
        assert client.post("/internal/v1/map/ask/stream", json={}).status_code == 403
