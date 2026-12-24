import itertools
import json
import re
from typing import Any

import httpx

from app.schemas.map import (
    MapPlanRouteRequest,
    MapPlanRouteResponse,
    RouteMatrixEntry,
    RoutePlaceCandidate,
    RouteScheduleStop,
)
from app.services.chat_streamer import _build_chat_url
from app.services.map_agent import _select_clients

_JSON_BLOCK_RE = re.compile(r"```(?:json)?\s*([\s\S]*?)```", re.IGNORECASE)


def _build_transit_lookup(matrix: list[RouteMatrixEntry]) -> dict[tuple[str, str], RouteMatrixEntry]:
    lookup: dict[tuple[str, str], RouteMatrixEntry] = {}
    for entry in matrix:
        lookup[(entry.from_poi_id, entry.to_poi_id)] = entry
        if (entry.to_poi_id, entry.from_poi_id) not in lookup:
            lookup[(entry.to_poi_id, entry.from_poi_id)] = RouteMatrixEntry(
                from_poi_id=entry.to_poi_id,
                to_poi_id=entry.from_poi_id,
                mode=entry.mode,
                distance_meters=entry.distance_meters,
                duration_minutes=entry.duration_minutes,
            )
    return lookup


def _leg_minutes(lookup: dict[tuple[str, str], RouteMatrixEntry], a: str, b: str) -> int:
    leg = lookup.get((a, b))
    return leg.duration_minutes if leg is not None else 20


def compute_optimal_order(
    candidates: list[RoutePlaceCandidate],
    matrix: list[RouteMatrixEntry],
) -> list[str]:
    """Find minimum-transit open path ordering using exact permutation for <= 7 stops or nearest-neighbor."""
    ids = [p.poi_id for p in candidates]
    if len(ids) <= 2:
        return ids
    lookup = _build_transit_lookup(matrix)
    place_by_id = {p.poi_id: p for p in candidates}

    if len(ids) <= 7:
        best_order = ids
        best_score = float("inf")
        for perm in itertools.permutations(ids):
            transit = sum(_leg_minutes(lookup, perm[i], perm[i + 1]) for i in range(len(perm) - 1))
            # Soft preference: avoid putting a FOOD stop at index 0 when SPOT stops exist
            food_penalty = 6 if place_by_id[perm[0]].place_type == "FOOD" and any(
                place_by_id[x].place_type == "SPOT" for x in perm
            ) else 0
            score = transit + food_penalty
            if score < best_score:
                best_score = score
                best_order = list(perm)
        return best_order

    # Nearest-neighbor fallback for 8+ stops
    remaining = list(ids)
    start_id = next((pid for pid in remaining if place_by_id[pid].place_type == "SPOT"), remaining[0])
    ordered = [start_id]
    remaining.remove(start_id)
    while remaining:
        last = ordered[-1]
        nxt = min(remaining, key=lambda pid: _leg_minutes(lookup, last, pid))
        ordered.append(nxt)
        remaining.remove(nxt)
    return ordered


def build_deterministic_fallback_plan(request: MapPlanRouteRequest) -> MapPlanRouteResponse:
    open_places = [p for p in request.places if not p.closed_on_travel_date]
    excluded = [p.poi_id for p in request.places if p.closed_on_travel_date]
    active = open_places if len(open_places) >= 2 else list(request.places)
    if len(open_places) < 2:
        excluded = []

    ordered_ids = compute_optimal_order(active, request.route_matrix)
    place_map = {p.poi_id: p for p in request.places}
    city_label = request.city_name or request.city_code

    stops = [
        RouteScheduleStop(
            poi_id=pid,
            name=place_map[pid].name,
            stay_minutes=place_map[pid].stay_minutes,
            note="按真实高德通勤距离顺路排布，避开绕路"
            + ("；注意该日可能闭馆，请出行前核实" if place_map[pid].closed_on_travel_date else ""),
        )
        for pid in ordered_ids
    ]

    rationale = "已依据高德两两真实通勤矩阵自动选择最短不绕路顺序。"
    if excluded:
        excluded_names = "、".join(place_map[pid].name for pid in excluded)
        rationale += f" 已自动剔除{request.weekday_label or '当日'}闭馆地点：{excluded_names}。"

    return MapPlanRouteResponse(
        title=f"{city_label} {len(ordered_ids)} 点顺路串联行程",
        ordered_poi_ids=ordered_ids,
        excluded_poi_ids=excluded,
        schedule=stops,
        rationale=rationale,
        used_fallback=True,
    )


def _extract_json_object(raw_text: str) -> dict[str, Any] | None:
    if not raw_text:
        return None
    fenced = _JSON_BLOCK_RE.search(raw_text)
    candidate = fenced.group(1).strip() if fenced else raw_text.strip()
    start = candidate.find("{")
    end = candidate.rfind("}")
    if start == -1 or end == -1 or end <= start:
        return None
    try:
        parsed = json.loads(candidate[start : end + 1])
        return parsed if isinstance(parsed, dict) else None
    except ValueError:
        return None


def _build_planner_messages(request: MapPlanRouteRequest) -> list[dict[str, str]]:
    place_lines = []
    for p in request.places:
        kind = "餐厅" if p.place_type == "FOOD" else "景点"
        closed_tag = f"【硬约束：当日闭馆 - {p.closed_reason}】" if p.closed_on_travel_date else "正常开放/未标注闭馆"
        place_lines.append(
            f"- poi_id={p.poi_id} | {p.name}（{kind}）| 营业时间={p.open_hours or '未标注'} | "
            f"预估消费=¥{p.estimated_cost_rmb}（{p.avg_cost or '免费/未标注'}）| 建议停留={p.stay_minutes}分钟 | {closed_tag}"
        )

    matrix_lines = []
    for leg in request.route_matrix:
        mode_zh = "步行" if leg.mode == "walking" else "驾车/打车"
        matrix_lines.append(
            f"- {leg.from_poi_id} <-> {leg.to_poi_id}: {mode_zh} {leg.duration_minutes} 分钟（{leg.distance_meters} 米）"
        )

    feedback_block = ""
    if request.feedback_violations:
        v_lines = "\n".join(f"  {idx}. {v}" for idx, v in enumerate(request.feedback_violations, start=1))
        feedback_block = (
            f"\n\n【上一轮方案未通过 Java 硬约束校验，请务必反思并修正！】\n"
            f"上一轮顺序：{request.previous_ordered_poi_ids}\n"
            f"违规项：\n{v_lines}\n"
            "请针对上述违规项重新排序或剔除闭馆/超预算地点（至少保留 2 个可行地点，若剔除需放入 excluded_poi_ids）。"
        )

    pref_block = (
        f"\n【用户偏好】{request.preference_text.strip()}"
        if request.preference_text and request.preference_text.strip()
        else ""
    )

    budget_line = f"预算上限：¥{request.max_budget_rmb}" if request.max_budget_rmb is not None else "预算上限：不限"
    city_label = request.city_name or request.city_code

    system_prompt = (
        "你是 YuuEv 行程规划与约束反思 Agent。请根据给定的高德真实通勤矩阵、营业时间、闭馆标记与预算约束，"
        "安排不绕路、符合早中晚节奏（如景点优先于上午/下午、餐厅安排在午晚餐时段）的顺路串联行程。\n"
        "严格输出纯 JSON 对象（不要任何多余说明），Schema 如下：\n"
        "{\n"
        '  "title": "简短中文行程标题",\n'
        '  "ordered_poi_ids": ["按游览顺序排列的 poi_id"],\n'
        '  "excluded_poi_ids": ["因当日闭馆或超预算必须剔除的 poi_id，没有则为空数组"],\n'
        '  "schedule": [\n'
        '    {"poi_id": "...", "stay_minutes": 90, "note": "一句话实用贴士（不超过30字）"}\n'
        "  ],\n"
        '  "rationale": "1~2句说明为何如此排序及如何规避绕路/闭馆"\n'
        "}\n"
        "规则：\n"
        "1. ordered_poi_ids 中的每个 poi_id 必须严格来自候选列表，不可编造，不可重复；\n"
        "2. 若某地点标明【当日闭馆】且剩余开放地点 >= 2 个，必须将其放入 excluded_poi_ids；\n"
        "3. 优先使相邻站点高德通勤总时长最小，严禁来回折返绕路；\n"
        "4. stay_minutes 范围 40~180 分钟。"
    )

    user_prompt = (
        f"城市：{city_label} | 出行日期：{request.travel_date}（{request.weekday_label}）| 出发时间：{request.start_time}\n"
        f"{budget_line} | 单日总通勤上限：{request.max_total_transit_minutes} 分钟\n\n"
        f"【候选地点】\n" + "\n".join(place_lines) + "\n\n"
        f"【高德真实两两通勤矩阵】\n" + ("\n".join(matrix_lines) if matrix_lines else "（无矩阵数据）")
        + pref_block
        + feedback_block
    )

    return [
        {"role": "system", "content": system_prompt},
        {"role": "user", "content": user_prompt},
    ]


def _normalize_llm_plan(
    parsed: dict[str, Any],
    request: MapPlanRouteRequest,
) -> MapPlanRouteResponse | None:
    place_map = {p.poi_id: p for p in request.places}
    raw_ordered = parsed.get("ordered_poi_ids")
    if not isinstance(raw_ordered, list):
        return None

    ordered: list[str] = []
    seen: set[str] = set()
    for item in raw_ordered:
        pid = str(item).strip()
        if pid in place_map and pid not in seen:
            ordered.append(pid)
            seen.add(pid)

    raw_excluded = parsed.get("excluded_poi_ids")
    excluded: list[str] = []
    if isinstance(raw_excluded, list):
        for item in raw_excluded:
            pid = str(item).strip()
            if pid in place_map and pid not in seen:
                excluded.append(pid)
                seen.add(pid)

    # Any place omitted by LLM without explicitly excluding: include if open, else exclude
    for p in request.places:
        if p.poi_id not in seen:
            if p.closed_on_travel_date and len(ordered) >= 2:
                excluded.append(p.poi_id)
            else:
                ordered.append(p.poi_id)
            seen.add(p.poi_id)

    if len(ordered) < 2:
        return None

    note_by_poi: dict[str, tuple[int, str]] = {}
    raw_schedule = parsed.get("schedule")
    if isinstance(raw_schedule, list):
        for entry in raw_schedule:
            if not isinstance(entry, dict):
                continue
            pid = str(entry.get("poi_id") or "").strip()
            if pid not in place_map:
                continue
            try:
                stay = int(entry.get("stay_minutes") or place_map[pid].stay_minutes)
            except (TypeError, ValueError):
                stay = place_map[pid].stay_minutes
            stay = max(40, min(180, stay))
            note = str(entry.get("note") or "").strip()[:100]
            note_by_poi[pid] = (stay, note)

    stops = []
    for pid in ordered:
        p = place_map[pid]
        stay, note = note_by_poi.get(pid, (p.stay_minutes, "按顺路节奏轻松游览"))
        stops.append(RouteScheduleStop(poi_id=pid, name=p.name, stay_minutes=stay, note=note or "按顺路节奏轻松游览"))

    city_label = request.city_name or request.city_code
    title = str(parsed.get("title") or f"{city_label} {len(ordered)} 点顺路串联行程").strip()[:120]
    rationale = str(parsed.get("rationale") or "已依据高德通勤耗时与营业时间完成顺路排布。").strip()[:300]

    return MapPlanRouteResponse(
        title=title or f"{city_label} 顺路串联行程",
        ordered_poi_ids=ordered,
        excluded_poi_ids=excluded,
        schedule=stops,
        rationale=rationale,
        used_fallback=False,
    )


async def plan_route_draft(
    http_client: httpx.AsyncClient,
    request: MapPlanRouteRequest,
    direct_http_client: httpx.AsyncClient | None = None,
) -> MapPlanRouteResponse:
    url = _build_chat_url(request.provider_cfg.base_url)
    headers = {
        "Authorization": f"Bearer {request.provider_cfg.api_key.strip()}",
        "Content-Type": "application/json",
    }
    messages = _build_planner_messages(request)
    clients = _select_clients(url, http_client, direct_http_client)

    for c_idx, active_client in enumerate(clients):
        body: dict[str, Any] = {
            "model": request.model_id,
            "messages": messages,
            "stream": False,
            "temperature": 0.2,
            "max_tokens": 900,
        }
        lower_url = url.lower()
        if "bigmodel" in lower_url and ("4.5" in request.model_id or "z1" in request.model_id or "thinking" in request.model_id):
            body["thinking"] = {"type": "disabled"}

        try:
            resp = await active_client.post(
                url,
                headers=headers,
                json=body,
                timeout=httpx.Timeout(connect=8.0, read=35.0, write=15.0, pool=8.0),
            )
            if resp.status_code >= 400:
                continue
            payload = resp.json()
            choices = payload.get("choices") or []
            if not choices:
                continue
            content = str((choices[0].get("message") or {}).get("content") or "")
            parsed = _extract_json_object(content)
            if parsed:
                normalized = _normalize_llm_plan(parsed, request)
                if normalized is not None:
                    return normalized
            break
        except httpx.ConnectError:
            if c_idx + 1 < len(clients):
                continue
            break
        except Exception:
            break

    return build_deterministic_fallback_plan(request)
