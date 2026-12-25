from typing import Any, Literal

from pydantic import BaseModel, Field

from app.schemas.chat import ProviderConfig


class MapPlaceInput(BaseModel):
    poi_id: str
    city_code: str = ""
    city_name: str = ""
    place_type: Literal["SPOT", "FOOD"] = "SPOT"
    name: str
    category: str = ""
    lng: float = 0.0
    lat: float = 0.0
    address: str = ""
    district: str = ""
    rating: float | None = None
    avg_cost: str = ""
    open_hours: str = ""
    tel: str = ""
    distance_meters: int | None = None


class MapWeatherInput(BaseModel):
    city: str = ""
    weather: str = ""
    temperature: str = ""
    wind_direction: str = ""
    wind_power: str = ""


class MapExploreRequest(BaseModel):
    request_id: str = Field(..., min_length=1, max_length=128)
    provider_cfg: ProviderConfig
    model_id: str = Field(..., min_length=1, max_length=128)
    poi_detail: MapPlaceInput
    weather: MapWeatherInput | None = None
    nearby_pois: list[MapPlaceInput] = Field(default_factory=list)
    preference_text: str | None = None
    enable_web_search: bool = True


class MapAskHistoryItem(BaseModel):
    role: Literal["user", "assistant"]
    content: str


class MapAskRequest(BaseModel):
    request_id: str = Field(..., min_length=1, max_length=128)
    provider_cfg: ProviderConfig
    model_id: str = Field(..., min_length=1, max_length=128)
    poi_detail: MapPlaceInput
    weather: MapWeatherInput | None = None
    nearby_pois: list[MapPlaceInput] = Field(default_factory=list)
    ai_summary: dict[str, Any] | None = None
    question: str = Field(..., min_length=1, max_length=2000)
    history: list[MapAskHistoryItem] = Field(default_factory=list)
    preference_text: str | None = None


class RouteMatrixEntry(BaseModel):
    from_poi_id: str
    to_poi_id: str
    mode: Literal["walking", "driving"] = "driving"
    distance_meters: int = 0
    duration_minutes: int = 10


class RoutePlaceCandidate(BaseModel):
    poi_id: str
    name: str
    place_type: Literal["SPOT", "FOOD"] = "SPOT"
    category: str = ""
    lng: float = 0.0
    lat: float = 0.0
    address: str = ""
    avg_cost: str = ""
    open_hours: str = ""
    rating: float | None = None
    closed_on_travel_date: bool = False
    closed_reason: str = ""
    estimated_cost_rmb: int = 0
    stay_minutes: int = 90


class MapPlanRouteRequest(BaseModel):
    provider_cfg: ProviderConfig
    model_id: str = Field(..., min_length=1, max_length=128)
    city_code: str = Field(..., min_length=1, max_length=64)
    city_name: str = ""
    travel_date: str = Field(..., min_length=8, max_length=32)
    weekday_label: str = ""
    start_time: str = "09:30"
    max_budget_rmb: int | None = None
    max_total_transit_minutes: int = 180
    places: list[RoutePlaceCandidate] = Field(..., min_length=2, max_length=8)
    route_matrix: list[RouteMatrixEntry] = Field(default_factory=list)
    preference_text: str | None = None
    feedback_violations: list[str] = Field(default_factory=list)
    previous_ordered_poi_ids: list[str] = Field(default_factory=list)


class RouteScheduleStop(BaseModel):
    poi_id: str
    name: str
    stay_minutes: int = 90
    note: str = ""


class MapPlanRouteResponse(BaseModel):
    title: str
    ordered_poi_ids: list[str]
    excluded_poi_ids: list[str] = Field(default_factory=list)
    schedule: list[RouteScheduleStop] = Field(default_factory=list)
    rationale: str = ""
    used_fallback: bool = False
