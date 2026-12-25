import json
import re
from collections.abc import AsyncIterator
from typing import Any

import httpx

from app.schemas.map import MapAskRequest, MapExploreRequest, MapPlaceInput
from app.services.chat_streamer import _build_chat_url, _extract_upstream_error, format_sse
from app.services.model_discovery import is_direct_cn_host
from app.services.web_search import WebSnippet, search_place_reputation


def _select_clients(
    url: str,
    http_client: httpx.AsyncClient,
    direct_http_client: httpx.AsyncClient | None,
) -> list[httpx.AsyncClient]:
    if direct_http_client is not None and is_direct_cn_host(url):
        return [direct_http_client, http_client]
    if direct_http_client is not None:
        return [http_client, direct_http_client]
    return [http_client]


def _format_place_facts(place: MapPlaceInput, weather_text: str) -> str:
    kind = "餐厅/美食" if place.place_type == "FOOD" else "景点/地标"
    lines = [
        f"名称：{place.name}（{kind} · {place.category or '未细分'}）",
        f"城市/区域：{place.city_name or place.city_code} {place.district}".strip(),
        f"地址：{place.address or '高德暂无详细门牌'}",
        f"高德评分：{place.rating if place.rating is not None else '暂无'}",
        f"参考人均/门票：{place.avg_cost or '高德未标注'}",
        f"营业时间：{place.open_hours or '高德未标注（需提醒用户出行前确认闭馆/预约）'}",
    ]
    if weather_text:
        lines.append(f"当前城市天气：{weather_text}")
    return "\n".join(lines)


def _format_nearby_lines(nearby: list[MapPlaceInput]) -> str:
    if not nearby:
        return "（暂无周边检索结果）"
    rows = []
    for idx, p in enumerate(nearby[:5], start=1):
        kind = "餐厅" if p.place_type == "FOOD" else "景点"
        dist = f"约{p.distance_meters}米" if p.distance_meters else "附近"
        rating = f"评分{p.rating}" if p.rating is not None else ""
        cost = p.avg_cost or ""
        rows.append(f"{idx}. [{kind}] {p.name}（{dist}，{rating} {cost}，poiId={p.poi_id}）".strip())
    return "\n".join(rows)


def _format_web_snippets(snippets: list[WebSnippet]) -> str:
    if not snippets:
        return "（未抓到额外网页口碑摘要，请严格依据高德真实字段与通用常识客观作答，切勿编造具体价格或闭馆日）"
    return "\n".join(
        f"- {s.title}：{s.snippet}" for s in snippets
    )


def parse_structured_explore_markdown(
    markdown: str,
    nearby_pois: list[MapPlaceInput],
    sources: list[dict[str, str]],
    model_id: str = "",
) -> dict[str, Any]:
    """Parse streamed structured sections into a clean UI place_card object."""
    sections: dict[str, list[str]] = {
        "recommend": [],
        "must": [],
        "pitfalls": [],
        "tips": [],
    }
    current = "recommend"
    for raw_line in markdown.splitlines():
        line = raw_line.strip()
        if not line:
            continue
        if line.startswith("#"):
            heading = line.lstrip("#").strip()
            if "必点" in heading or "必看" in heading or "招牌" in heading or "玩法" in heading:
                current = "must"
            elif "避坑" in heading or "注意" in heading or "提醒" in heading:
                current = "pitfalls"
            elif "贴士" in heading or "时段" in heading or "顺路" in heading:
                current = "tips"
            elif "推荐" in heading or "理由" in heading or "亮点" in heading:
                current = "recommend"
            continue
        cleaned = re.sub(r"^(?:[-*•·]+\s*|\d+(?:\.(?!\d)|[)）、])\s*)", "", line).strip()
        cleaned = cleaned.replace("**", "").strip()
        if cleaned:
            sections[current].append(cleaned)

    nearby_pairs = [
        {
            "poiId": p.poi_id,
            "name": p.name,
            "placeType": p.place_type,
            "category": p.category,
            "distanceMeters": p.distance_meters,
            "rating": p.rating,
            "avgCost": p.avg_cost,
            "lng": p.lng,
            "lat": p.lat,
            "address": p.address,
            "district": p.district,
            "openHours": p.open_hours,
        }
        for p in nearby_pois[:5]
    ]

    return {
        "recommendReasons": sections["recommend"][:4],
        "mustItems": sections["must"][:5],
        "pitfalls": sections["pitfalls"][:4],
        "tips": sections["tips"][:3],
        "nearbyPairs": nearby_pairs,
        "sources": sources,
        "rawMarkdown": markdown.strip(),
        "modelId": model_id,
        "cacheHit": False,
    }


async def _stream_llm_text(
    url: str,
    api_key: str,
    model_id: str,
    messages: list[dict[str, str]],
    http_client: httpx.AsyncClient,
    direct_http_client: httpx.AsyncClient | None,
    disable_thinking: bool = True,
    max_tokens: int = 700,
) -> AsyncIterator[tuple[str, Any]]:
    headers = {
        "Authorization": f"Bearer {api_key.strip()}",
        "Content-Type": "application/json",
        "Accept": "text/event-stream",
    }
    clients = _select_clients(url, http_client, direct_http_client)
    prompt_tokens = 0
    completion_tokens = 0
    last_err = "模型服务调用失败"

    for c_idx, active_client in enumerate(clients):
        can_fallback_client = False
        for attempt_idx, use_extras in enumerate((disable_thinking, False)):
            body: dict[str, Any] = {
                "model": model_id,
                "messages": messages,
                "stream": True,
                "max_tokens": max_tokens,
            }
            if use_extras:
                lower_url = url.lower()
                if "bigmodel" in lower_url and ("4.5" in model_id or "z1" in model_id or "thinking" in model_id):
                    body["thinking"] = {"type": "disabled"}
                elif "siliconflow" in lower_url or "dashscope" in lower_url or "aliyuncs" in lower_url:
                    body["enable_thinking"] = False

            try:
                async with active_client.stream(
                    "POST",
                    url,
                    headers=headers,
                    json=body,
                    timeout=httpx.Timeout(connect=8.0, read=45.0, write=15.0, pool=8.0),
                ) as resp:
                    if resp.status_code in (400, 422) and attempt_idx == 0 and use_extras:
                        continue
                    if resp.status_code >= 400:
                        raw = await resp.aread()
                        yield ("error", _extract_upstream_error(raw, resp.status_code))
                        return

                    async for raw_line in resp.aiter_lines():
                        line = raw_line.strip()
                        if not line or not line.startswith("data:"):
                            continue
                        data_str = line[5:].strip()
                        if data_str == "[DONE]":
                            break
                        try:
                            chunk = json.loads(data_str)
                        except ValueError:
                            continue
                        usage = chunk.get("usage")
                        if isinstance(usage, dict):
                            prompt_tokens = int(usage.get("prompt_tokens") or prompt_tokens)
                            completion_tokens = int(usage.get("completion_tokens") or completion_tokens)
                        choices = chunk.get("choices") or []
                        if not choices:
                            continue
                        delta = choices[0].get("delta") or {}
                        piece = delta.get("content") or ""
                        if isinstance(piece, str) and piece:
                            yield ("token", piece)

                    yield ("done", {"promptTokens": prompt_tokens, "completionTokens": completion_tokens})
                    return
            except httpx.ConnectError as exc:
                last_err = f"无法连接上游模型服务：{exc}"
                if c_idx + 1 < len(clients):
                    can_fallback_client = True
                    break
                yield ("error", last_err)
                return
            except httpx.HTTPError as exc:
                yield ("error", f"模型请求异常：{exc}")
                return

        if not can_fallback_client:
            break

    yield ("error", last_err)


async def stream_map_explore(
    http_client: httpx.AsyncClient,
    request: MapExploreRequest,
    direct_http_client: httpx.AsyncClient | None = None,
) -> AsyncIterator[str]:
    place = request.poi_detail
    weather = request.weather
    weather_text = ""
    if weather and weather.weather:
        weather_text = f"{weather.weather} {weather.temperature}°C {weather.wind_direction}{weather.wind_power}".strip()

    yield format_sse(
        "status",
        {
            "requestId": request.request_id,
            "stage": "collecting",
            "model": request.model_id,
            "text": (
                f"正在核对「{place.name}」高德真实 POI、实况天气与多源口碑..."
                if request.enable_web_search
                else f"正在核对「{place.name}」高德真实 POI 与实况天气（联网口碑插件已停用）..."
            ),
        },
    )

    snippets = (
        await search_place_reputation(
            http_client=http_client,
            city_name=place.city_name or place.city_code,
            place_name=place.name,
            place_type=place.place_type,
            direct_http_client=direct_http_client,
        )
        if request.enable_web_search
        else []
    )

    sources: list[dict[str, str]] = [{"label": "高德地图 POI 实况", "url": ""}]
    if weather_text:
        sources.append({"label": f"实时天气（{weather.weather} {weather.temperature}°C）", "url": ""})
    if request.nearby_pois:
        sources.append({"label": f"周边 2.5km 实测点位（{len(request.nearby_pois)}处）", "url": ""})
    for snip in snippets[:3]:
        sources.append({"label": snip.title[:22], "url": snip.url})

    yield format_sse("sources", sources)
    yield format_sse(
        "status",
        {
            "requestId": request.request_id,
            "stage": "analyzing",
            "model": request.model_id,
            "text": f"已聚合 {len(sources)} 路信息，正在快速生成探索卡片...",
        },
    )

    must_heading = "### 必点菜品与特色" if place.place_type == "FOOD" else "### 必看亮点与玩法"
    pref_line = (
        f"\n用户个人偏好参考：{request.preference_text.strip()}"
        if request.preference_text and request.preference_text.strip()
        else ""
    )

    system_prompt = (
        "你是 YuuEv 地图探索与旅行避坑 Agent。请严格依据高德真实字段、实况天气与公开口碑摘要，"
        "用极简干货中文输出探索要点。严禁编造高德数据里不存在的门票价格或营业时间；"
        "若未标注营业时间，在避坑提醒中提示出行前核实开放时段或预约。\n"
        "严格按以下 4 个小节标题输出（每节固定 2 条精炼短句，用 `- ` 列表，每条不超过 28 字）：\n"
        "### AI 推荐理由\n"
        f"{must_heading}\n"
        "### 真实避坑提醒\n"
        "### 最佳时段与顺路贴士"
    )
    user_prompt = (
        f"【高德 POI 真实数据】\n{_format_place_facts(place, weather_text)}\n\n"
        f"【周边真实顺路点位】\n{_format_nearby_lines(request.nearby_pois)}\n\n"
        f"【多源公开口碑摘要】\n{_format_web_snippets(snippets)}"
        f"{pref_line}\n\n"
        "请直接输出 4 个小节，总字数控制在 220~260 字以内，不要开场白。"
    )

    url = _build_chat_url(request.provider_cfg.base_url)
    full_chunks: list[str] = []
    usage = {"promptTokens": 0, "completionTokens": 0}

    async for evt, payload in _stream_llm_text(
        url=url,
        api_key=request.provider_cfg.api_key,
        model_id=request.model_id,
        messages=[
            {"role": "system", "content": system_prompt},
            {"role": "user", "content": user_prompt},
        ],
        http_client=http_client,
        direct_http_client=direct_http_client,
        disable_thinking=True,
        max_tokens=650,
    ):
        if evt == "token":
            full_chunks.append(str(payload))
            yield format_sse("token", {"delta": str(payload)})
        elif evt == "error":
            yield format_sse("error", {"code": 50201, "message": str(payload)})
            return
        elif evt == "done":
            usage = payload

    full_md = "".join(full_chunks)
    card = parse_structured_explore_markdown(
        full_md,
        request.nearby_pois,
        sources,
        model_id=request.model_id,
    )
    yield format_sse("place_card", card)
    yield format_sse("done", {"usage": usage, "stopped": False})


async def stream_map_ask(
    http_client: httpx.AsyncClient,
    request: MapAskRequest,
    direct_http_client: httpx.AsyncClient | None = None,
) -> AsyncIterator[str]:
    place = request.poi_detail
    weather = request.weather
    weather_text = ""
    if weather and weather.weather:
        weather_text = f"{weather.weather} {weather.temperature}°C"

    yield format_sse(
        "status",
        {
            "requestId": request.request_id,
            "stage": "generating",
            "model": request.model_id,
            "text": f"正在结合「{place.name}」实况信息回答...",
        },
    )

    summary_text = ""
    if request.ai_summary and request.ai_summary.get("rawMarkdown"):
        summary_text = f"\n【此前已生成的探索要点】\n{str(request.ai_summary['rawMarkdown'])[:1200]}"

    pref_line = (
        f"\n【用户偏好】{request.preference_text.strip()}"
        if request.preference_text and request.preference_text.strip()
        else ""
    )

    system_prompt = (
        "你是 YuuEv 地图探索助手，正在地图右侧面板就用户当前查看的地点回答追问。"
        "回答要简洁务实、基于以下高德真实数据与周边点位，不编造不存在的设施或价格。\n\n"
        f"【当前地点真实数据】\n{_format_place_facts(place, weather_text)}\n\n"
        f"【周边顺路点位】\n{_format_nearby_lines(request.nearby_pois)}"
        f"{summary_text}{pref_line}"
    )

    messages: list[dict[str, str]] = [{"role": "system", "content": system_prompt}]
    for item in request.history[-10:]:
        messages.append({"role": item.role, "content": item.content})
    messages.append({"role": "user", "content": request.question.strip()})

    url = _build_chat_url(request.provider_cfg.base_url)
    usage = {"promptTokens": 0, "completionTokens": 0}

    async for evt, payload in _stream_llm_text(
        url=url,
        api_key=request.provider_cfg.api_key,
        model_id=request.model_id,
        messages=messages,
        http_client=http_client,
        direct_http_client=direct_http_client,
        disable_thinking=True,
        max_tokens=550,
    ):
        if evt == "token":
            yield format_sse("token", {"delta": str(payload)})
        elif evt == "error":
            yield format_sse("error", {"code": 50201, "message": str(payload)})
            return
        elif evt == "done":
            usage = payload

    yield format_sse("done", {"usage": usage, "stopped": False})
