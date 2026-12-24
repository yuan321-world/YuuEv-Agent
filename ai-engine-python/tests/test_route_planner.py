import json

import httpx
import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.schemas.chat import ProviderConfig
from app.schemas.map import MapPlanRouteRequest, RouteMatrixEntry, RoutePlaceCandidate
from app.services.route_planner import (
    build_deterministic_fallback_plan,
    compute_optimal_order,
    plan_route_draft,
)


def _sample_request(feedback: list[str] | None = None) -> MapPlanRouteRequest:
    return MapPlanRouteRequest(
        provider_cfg=ProviderConfig(
            base_url="https://open.bigmodel.cn/api/paas/v4",
            api_key="test-key",
        ),
        model_id="glm-4-flash-250414",
        city_code="nanjing",
        city_name="南京",
        travel_date="2026-12-28",
        weekday_label="周一",
        start_time="09:30",
        max_budget_rmb=300,
        places=[
            RoutePlaceCandidate(
                poi_id="P1",
                name="南京博物院",
                place_type="SPOT",
                open_hours="周二至周日 09:00-17:00（周一闭馆）",
                closed_on_travel_date=True,
                closed_reason="周一闭馆",
                estimated_cost_rmb=0,
                stay_minutes=120,
            ),
            RoutePlaceCandidate(
                poi_id="P2",
                name="夫子庙秦淮风光带",
                place_type="SPOT",
                open_hours="00:00-24:00",
                estimated_cost_rmb=30,
                stay_minutes=100,
            ),
            RoutePlaceCandidate(
                poi_id="P3",
                name="李记清真馆",
                place_type="FOOD",
                open_hours="06:30-19:30",
                estimated_cost_rmb=40,
                stay_minutes=60,
            ),
        ],
        route_matrix=[
            RouteMatrixEntry(from_poi_id="P1", to_poi_id="P2", mode="driving", distance_meters=5200, duration_minutes=18),
            RouteMatrixEntry(from_poi_id="P1", to_poi_id="P3", mode="driving", distance_meters=6000, duration_minutes=22),
            RouteMatrixEntry(from_poi_id="P2", to_poi_id="P3", mode="walking", distance_meters=850, duration_minutes=11),
        ],
        feedback_violations=feedback or [],
    )


def test_compute_optimal_order_minimizes_transit_and_prefers_spot_first():
    places = [
        RoutePlaceCandidate(poi_id="A", name="老门东", place_type="SPOT"),
        RoutePlaceCandidate(poi_id="B", name="夫子庙", place_type="SPOT"),
        RoutePlaceCandidate(poi_id="C", name="总统府", place_type="SPOT"),
    ]
    matrix = [
        RouteMatrixEntry(from_poi_id="A", to_poi_id="B", duration_minutes=8),
        RouteMatrixEntry(from_poi_id="B", to_poi_id="C", duration_minutes=12),
        RouteMatrixEntry(from_poi_id="A", to_poi_id="C", duration_minutes=35),
    ]
    ordered = compute_optimal_order(places, matrix)
    assert ordered in (["A", "B", "C"], ["C", "B", "A"])


def test_fallback_plan_excludes_closed_museum_when_enough_open_places_remain():
    plan = build_deterministic_fallback_plan(_sample_request())
    assert plan.used_fallback is True
    assert plan.excluded_poi_ids == ["P1"]
    assert plan.ordered_poi_ids == ["P2", "P3"]


@pytest.mark.asyncio
async def test_plan_route_draft_parses_structured_llm_json_with_reflection_feedback():
    captured_prompts: list[str] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content.decode("utf-8"))
        captured_prompts.append(body["messages"][-1]["content"])
        llm_json = {
            "title": "南京周一避闭馆顺路游",
            "ordered_poi_ids": ["P2", "P3"],
            "excluded_poi_ids": ["P1"],
            "schedule": [
                {"poi_id": "P2", "stay_minutes": 110, "note": "上午人少适合逛夫子庙"},
                {"poi_id": "P3", "stay_minutes": 60, "note": "步行可达，必点牛肉锅贴"},
            ],
            "rationale": "避开周一闭馆的南京博物院，顺路串联夫子庙与李记清真馆。",
        }
        return httpx.Response(
            200,
            json={"choices": [{"message": {"content": f"```json\n{json.dumps(llm_json, ensure_ascii=False)}\n```"}}]},
        )

    req = _sample_request(feedback=["南京博物院在周一闭馆，不可安排当日游览"])
    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        res = await plan_route_draft(client, req, direct_http_client=client)

    assert res.used_fallback is False
    assert res.ordered_poi_ids == ["P2", "P3"]
    assert res.excluded_poi_ids == ["P1"]
    assert len(res.schedule) == 2
    assert "Java 硬约束校验" in captured_prompts[0]


def test_plan_route_endpoint_requires_internal_token():
    with TestClient(app) as client:
        assert client.post("/internal/v1/map/plan-route", json={}).status_code == 403
