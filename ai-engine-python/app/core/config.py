from functools import lru_cache
from pathlib import Path

from pydantic_settings import BaseSettings, SettingsConfigDict

PROJECT_ROOT = Path(__file__).resolve().parents[3]


class Settings(BaseSettings):
    """Runtime settings loaded from project root .env and environment variables."""

    app_name: str = "YuuEv AI Engine"
    app_version: str = "0.1.0"
    python_port: int = 8001
    java_callback_url: str = "http://127.0.0.1:8080"
    internal_service_token: str = ""
    web_search_provider: str = "auto"
    tavily_api_key: str = ""
    bocha_api_key: str = ""
    asr_model_dir: str = ""
    http_timeout_seconds: float = 60.0

    model_config = SettingsConfigDict(
        env_file=(PROJECT_ROOT / ".env", ".env"),
        env_file_encoding="utf-8",
        extra="ignore",
    )


@lru_cache
def get_settings() -> Settings:
    return Settings()
