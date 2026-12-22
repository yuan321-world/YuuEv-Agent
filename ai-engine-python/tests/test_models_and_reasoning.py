import httpx
import pytest

from app.core.config import Settings, get_settings
from app.main import create_app
from app.services.model_discovery import classify_model, detect_provider_hint, discover_models
from app.services.reasoning_adapter import adapt_reasoning_params

TEST_TOKEN = "test-internal-token-v12"


def test_classify_model_capabilities():
    r1 = classify_model("deepseek-reasoner")
    assert r1.supports_reasoning is True
    assert r1.supports_vision is False
    assert r1.supports_image is False
    assert r1.caps == ["推理"]

    chat = classify_model("deepseek-chat")
    assert chat.supports_reasoning is False
    assert chat.caps == ["对话"]

    vl = classify_model("Qwen/Qwen2.5-VL-72B-Instruct")
    assert vl.supports_vision is True
    assert "视觉" in vl.caps

    gemini = classify_model("gemini-2.5-pro")
    assert gemini.supports_reasoning is True
    assert gemini.supports_vision is True
    assert set(gemini.caps) == {"推理", "视觉"}

    flux = classify_model("black-forest-labs/FLUX.1-schnell")
    assert flux.supports_image is True
    assert flux.supports_reasoning is False
    assert flux.caps == ["生图"]


def test_detect_provider_hint():
    assert detect_provider_hint("https://api.deepseek.com/v1") == "DeepSeek"
    assert detect_provider_hint("https://api.siliconflow.cn/v1") == "SiliconFlow"
    assert detect_provider_hint("https://dashscope.aliyuncs.com/compatible-mode/v1") == "通义千问 (DashScope)"
    assert detect_provider_hint("https://openrouter.ai/api/v1") == "OpenRouter"


async def test_discover_models_filters_utility_models_and_tags_capabilities():
    def handler(request: httpx.Request) -> httpx.Response:
        assert request.url.path == "/v1/models"
        assert request.headers["Authorization"] == "Bearer sk-mock-key"
        return httpx.Response(
            200,
            json={
                "object": "list",
                "data": [
                    {"id": "deepseek-chat"},
                    {"id": "deepseek-reasoner"},
                    {"id": "FLUX.1-schnell"},
                    {"id": "text-embedding-3-small"},
                    {"id": "gpt-4o"},
                ],
            },
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        result = await discover_models(client, "https://api.deepseek.com/v1", "sk-mock-key")

    assert result.provider_hint == "DeepSeek"
    ids = [m.id for m in result.models]
    assert "text-embedding-3-small" not in ids
    assert set(ids) == {"deepseek-chat", "deepseek-reasoner", "FLUX.1-schnell", "gpt-4o"}
    assert result.suggested_chat_model == "deepseek-reasoner"
    assert result.suggested_image_model == "FLUX.1-schnell"


async def test_discover_models_endpoint_requires_internal_token():
    app = create_app()
    app.dependency_overrides[get_settings] = lambda: Settings(internal_service_token=TEST_TOKEN)
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        resp = await client.post(
            "/internal/v1/models/discover",
            json={"base_url": "https://api.deepseek.com/v1", "api_key": "sk-test"},
        )
    app.dependency_overrides.clear()
    assert resp.status_code == 403


@pytest.mark.parametrize(
    ("model_id", "base_url", "effort", "expected_applied", "expected_downgraded"),
    [
        ("deepseek-chat", "https://api.deepseek.com/v1", "high", False, True),
        ("deepseek-chat", "https://api.deepseek.com/v1", "none", False, False),
        ("o3-mini", "https://api.openai.com/v1", "low", True, False),
        ("gpt-5", "https://api.openai.com/v1", "xhigh", True, False),
        ("Qwen/QwQ-32B", "https://api.siliconflow.cn/v1", "high", True, False),
        ("Qwen/QwQ-32B", "https://api.siliconflow.cn/v1", "none", True, False),
        ("deepseek/deepseek-r1", "https://openrouter.ai/api/v1", "xhigh", True, False),
    ],
)
def test_reasoning_adapter_four_levels(
    model_id: str,
    base_url: str,
    effort: str,
    expected_applied: bool,
    expected_downgraded: bool,
):
    res = adapt_reasoning_params(model_id=model_id, reasoning_effort=effort, base_url=base_url)  # type: ignore[arg-type]
    assert res.applied is expected_applied
    assert res.downgraded is expected_downgraded

    if model_id == "gpt-5" and effort == "xhigh":
        assert res.request_kwargs == {"reasoning_effort": "xhigh"}
    if model_id == "o3-mini" and effort == "low":
        assert res.request_kwargs == {"reasoning_effort": "low"}
    if model_id == "Qwen/QwQ-32B" and effort == "high":
        assert res.extra_body == {"enable_thinking": True, "thinking_budget": 4096}
    if model_id == "Qwen/QwQ-32B" and effort == "none":
        assert res.extra_body == {"enable_thinking": False}
    if model_id == "deepseek/deepseek-r1" and effort == "xhigh":
        assert res.extra_body == {"reasoning": {"effort": "high"}}
