import httpx
import pytest

from app.core.config import Settings, get_settings
from app.main import create_app

TEST_TOKEN = "test-internal-secret-token"


@pytest.fixture
def test_app():
    app = create_app()
    app.dependency_overrides[get_settings] = lambda: Settings(
        internal_service_token=TEST_TOKEN
    )
    yield app
    app.dependency_overrides.clear()


async def test_internal_health_rejects_missing_token(test_app):
    transport = httpx.ASGITransport(app=test_app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        resp = await client.get("/internal/v1/health")
    assert resp.status_code == 403
    assert resp.json()["detail"]["code"] == 40300


async def test_internal_health_rejects_wrong_token(test_app):
    transport = httpx.ASGITransport(app=test_app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        resp = await client.get(
            "/internal/v1/health",
            headers={"X-Internal-Token": "wrong-token"},
        )
    assert resp.status_code == 403


async def test_internal_health_succeeds_with_valid_token(test_app):
    transport = httpx.ASGITransport(app=test_app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        resp = await client.get(
            "/internal/v1/health",
            headers={"X-Internal-Token": TEST_TOKEN},
        )
    assert resp.status_code == 200
    body = resp.json()
    assert body["status"] == "UP"
    assert body["service"] == "ai-engine-python"
    assert "timestamp" in body
