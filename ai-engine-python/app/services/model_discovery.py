import re
from typing import Any
from urllib.parse import urlparse

import httpx
from fastapi import HTTPException, status

from app.schemas.models import DiscoveredModel, DiscoverModelsResponse

_IGNORED_MODEL_PATTERNS = (
    "embedding",
    "embed-",
    "bge-",
    "rerank",
    "whisper",
    "tts-",
    "speech-",
    "audio-",
    "transcribe",
    "moderation",
    "text-davinci",
    "text-curie",
    "text-babbage",
    "text-ada",
    "davinci-002",
    "babbage-002",
    "realtime",
)

_IMAGE_PATTERNS = (
    "flux",
    "dall-e",
    "gpt-image",
    "imagen",
    "stable-diffusion",
    "sdxl",
    "sd3",
    "kolors",
    "wanx",
    "cogview",
    "midjourney",
    "recraft",
    "ideogram",
    "qwen-image",
    "z-image",
    "seedream",
    "jimeng",
    "kling-image",
)

_REASONING_PATTERNS = (
    "reasoner",
    "deepseek-r1",
    "r1-distill",
    "/r1",
    "-r1",
    "qwq",
    "qvq",
    "qwen3",
    "thinking",
    "glm-z1",
    "glm-4.5",
    "glm-4.6",
    "glm-4.7",
    "deepseek-v3.2",
    "deepseek-v4",
    "claude-3-7",
    "claude-3.7",
    "claude-sonnet-4",
    "claude-opus-4",
    "claude-4",
    "gemini-2.5",
    "gemini-3",
    "gpt-5",
)

_OPENAI_O_SERIES_RE = re.compile(r"(^|[/:_-])o[134]($|[-._])", re.IGNORECASE)

_VISION_PATTERNS = (
    "-vl",
    "vl-",
    "_vl",
    "vision",
    "qvq",
    "gpt-4o",
    "gpt-4.1",
    "gpt-5",
    "claude-3",
    "claude-4",
    "claude-sonnet-4",
    "claude-opus-4",
    "gemini-1.5",
    "gemini-2",
    "gemini-3",
    "glm-4v",
    "glm-4.1v",
    "glm-4.5v",
    "pixtral",
    "llava",
    "internvl",
    "minicpm-v",
    "step-1v",
    "kimi-vl",
)


_DIRECT_CN_HOST_KEYWORDS = (
    "siliconflow",
    "bigmodel.cn",
    "deepseek.com",
    "aliyuncs.com",
    "dashscope",
    "volces.com",
    "moonshot.cn",
    "modelscope.cn",
    "baidubce.com",
    "xf-yun.com",
    "localhost",
    "127.0.0.1",
)


def is_direct_cn_host(url: str) -> bool:
    host = (urlparse(url).hostname or "").lower()
    return any(keyword in host for keyword in _DIRECT_CN_HOST_KEYWORDS)


def normalize_base_url(raw_url: str) -> str:
    cleaned = raw_url.strip().rstrip("/")
    parsed = urlparse(cleaned)
    if parsed.scheme not in ("http", "https") or not parsed.netloc:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail={"code": 40001, "message": "Base URL 格式无效，请使用 http:// 或 https:// 开头"},
        )
    return cleaned


def detect_provider_hint(base_url: str) -> str:
    host = (urlparse(base_url).hostname or "").lower()
    mapping = (
        ("deepseek", "DeepSeek"),
        ("siliconflow", "SiliconFlow"),
        ("dashscope", "通义千问 (DashScope)"),
        ("aliyuncs", "通义千问 (DashScope)"),
        ("openrouter", "OpenRouter"),
        ("openai.com", "OpenAI"),
        ("generativelanguage", "Google Gemini"),
        ("moonshot", "Moonshot (Kimi)"),
        ("bigmodel", "智谱 GLM"),
        ("modelscope", "魔搭 ModelScope"),
        ("volces", "火山方舟"),
        ("groq", "Groq"),
        ("anthropic", "Anthropic"),
        ("localhost", "本地兼容端点"),
        ("127.0.0.1", "本地兼容端点"),
    )
    for keyword, label in mapping:
        if keyword in host:
            return label
    return host or "OpenAI 兼容服务"


def is_ignored_utility_model(model_id: str) -> bool:
    lower = model_id.lower()
    return any(pattern in lower for pattern in _IGNORED_MODEL_PATTERNS)


def classify_model(model_id: str, metadata: dict[str, Any] | None = None) -> DiscoveredModel:
    lower = model_id.lower()
    meta = metadata or {}

    architecture = meta.get("architecture") if isinstance(meta.get("architecture"), dict) else {}
    output_modalities = architecture.get("output_modalities") or []
    input_modalities = architecture.get("input_modalities") or []
    supported_params = meta.get("supported_parameters") or []

    supports_image = (
        any(p in lower for p in _IMAGE_PATTERNS)
        or (isinstance(output_modalities, list) and "image" in output_modalities)
    )

    supports_reasoning = (
        not supports_image
        and (
            any(p in lower for p in _REASONING_PATTERNS)
            or bool(_OPENAI_O_SERIES_RE.search(lower))
            or (
                isinstance(supported_params, list)
                and any(p in supported_params for p in ("reasoning", "include_reasoning", "reasoning_effort"))
            )
        )
    )

    supports_vision = (
        not supports_image
        and (
            any(p in lower for p in _VISION_PATTERNS)
            or bool(_OPENAI_O_SERIES_RE.search(lower))
            or (isinstance(input_modalities, list) and "image" in input_modalities)
        )
    )

    caps: list[str] = []
    if supports_image:
        caps.append("生图")
    else:
        if supports_reasoning:
            caps.append("推理")
        if supports_vision:
            caps.append("视觉")
        if not caps:
            caps.append("对话")

    return DiscoveredModel(
        id=model_id,
        caps=caps,
        supports_reasoning=supports_reasoning,
        supports_vision=supports_vision,
        supports_image=supports_image,
    )


def _extract_model_entries(payload: Any) -> list[dict[str, Any]]:
    if isinstance(payload, dict) and isinstance(payload.get("data"), list):
        return [item for item in payload["data"] if isinstance(item, dict) and item.get("id")]
    if isinstance(payload, list):
        return [item for item in payload if isinstance(item, dict) and item.get("id")]
    return []


def _build_candidate_models_urls(base_url: str) -> list[str]:
    if base_url.endswith("/models"):
        return [base_url]
    candidates = [f"{base_url}/models"]
    if not re.search(r"/v\d+[a-z0-9_-]*$", base_url, re.IGNORECASE):
        candidates.append(f"{base_url}/v1/models")
    return candidates


async def discover_models(
    http_client: httpx.AsyncClient,
    base_url: str,
    api_key: str,
    direct_http_client: httpx.AsyncClient | None = None,
) -> DiscoverModelsResponse:
    normalized = normalize_base_url(base_url)
    provider_hint = detect_provider_hint(normalized)
    headers = {
        "Authorization": f"Bearer {api_key.strip()}",
        "Accept": "application/json",
    }

    client_candidates: list[httpx.AsyncClient] = []
    if direct_http_client is not None and is_direct_cn_host(normalized):
        client_candidates.extend([direct_http_client, http_client])
    else:
        client_candidates.append(http_client)
        if direct_http_client is not None:
            client_candidates.append(direct_http_client)

    last_error_message = "拉取模型列表失败"
    payload: Any = None

    for url in _build_candidate_models_urls(normalized):
        resp: httpx.Response | None = None
        for c_idx, active_client in enumerate(client_candidates):
            try:
                resp = await active_client.get(url, headers=headers, timeout=15.0)
                break
            except httpx.TimeoutException as exc:
                raise HTTPException(
                    status_code=status.HTTP_502_BAD_GATEWAY,
                    detail={"code": 50201, "message": "请求上游 /models 接口超时，请检查网络或端点地址"},
                ) from exc
            except httpx.ConnectError as exc:
                if c_idx + 1 < len(client_candidates):
                    continue
                raise HTTPException(
                    status_code=status.HTTP_502_BAD_GATEWAY,
                    detail={"code": 50201, "message": "无法连接到上游 API 端点，请检查 Base URL 或代理状态"},
                ) from exc
            except httpx.HTTPError as exc:
                raise HTTPException(
                    status_code=status.HTTP_502_BAD_GATEWAY,
                    detail={"code": 50201, "message": "无法连接到上游 API 端点，请检查 Base URL"},
                ) from exc

        if resp is None:
            continue

        if resp.status_code in (401, 403):
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail={"code": 40001, "message": "API Key 无效或无权访问该模型服务"},
            )
        if resp.status_code == 404:
            last_error_message = "该端点未提供 /models 接口，请确认 Base URL 是否包含 /v1"
            continue
        if resp.status_code >= 400:
            last_error_message = f"上游模型服务返回异常状态码 ({resp.status_code})"
            continue

        try:
            payload = resp.json()
            break
        except ValueError:
            last_error_message = "上游 /models 接口返回了非 JSON 格式响应"

    if payload is None:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail={"code": 50201, "message": last_error_message},
        )

    raw_entries = _extract_model_entries(payload)
    seen: set[str] = set()
    models: list[DiscoveredModel] = []
    for entry in raw_entries:
        model_id = str(entry["id"]).strip()
        if not model_id or model_id in seen or is_ignored_utility_model(model_id):
            continue
        seen.add(model_id)
        models.append(classify_model(model_id, entry))

    models.sort(
        key=lambda m: (
            1 if m.supports_image else 0,
            0 if m.supports_reasoning else 1,
            0 if m.supports_vision else 1,
            m.id.lower(),
        )
    )

    suggested_chat = next((m.id for m in models if not m.supports_image), None)
    suggested_image = next((m.id for m in models if m.supports_image), None)

    return DiscoverModelsResponse(
        provider_hint=provider_hint,
        models=models,
        suggested_chat_model=suggested_chat,
        suggested_image_model=suggested_image,
    )
