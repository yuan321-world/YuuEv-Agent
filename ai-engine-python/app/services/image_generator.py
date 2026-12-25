import base64
import random
import re
import time
from typing import Any
from urllib.parse import quote

import httpx
from fastapi import HTTPException, status

from app.schemas.image import ImageGenerateRequest, ImageGenerateResponse
from app.services.chat_streamer import _extract_upstream_error
from app.services.map_agent import _select_clients

_POLLINATIONS_RETRY_RE = re.compile(r"Retry after\s+(\d+)\s*s", re.IGNORECASE)


def is_pollinations_provider(base_url: str) -> bool:
    return "pollinations.ai" in base_url.lower()


def build_images_url(base_url: str) -> str:
    cleaned = base_url.strip().rstrip("/")
    if cleaned.endswith("/images/generations"):
        return cleaned
    return f"{cleaned}/images/generations"


def map_aspect_ratio_to_dimensions(aspect_ratio: str) -> tuple[int, int]:
    return {
        "1:1": (1024, 1024),
        "16:9": (1280, 720),
        "3:4": (768, 1024),
    }.get(aspect_ratio, (1024, 1024))


def map_aspect_ratio_to_size(aspect_ratio: str, base_url: str, model_id: str) -> str:
    lower_url = base_url.lower()
    lower_model = model_id.lower()

    if is_pollinations_provider(base_url):
        w, h = map_aspect_ratio_to_dimensions(aspect_ratio)
        return f"{w}x{h}"

    if "bigmodel" in lower_url or "cogview" in lower_model:
        return {
            "1:1": "1024x1024",
            "16:9": "1344x768",
            "3:4": "864x1152",
        }.get(aspect_ratio, "1024x1024")

    if "gpt-image" in lower_model:
        return {
            "1:1": "1024x1024",
            "16:9": "1536x1024",
            "3:4": "1024x1536",
        }.get(aspect_ratio, "1024x1024")

    if (
        "siliconflow" in lower_url
        or "modelscope" in lower_url
        or "flux" in lower_model
        or "kolors" in lower_model
        or "qwen-image" in lower_model
    ):
        return {
            "1:1": "1024x1024",
            "16:9": "1280x720",
            "3:4": "768x1024",
        }.get(aspect_ratio, "1024x1024")

    return {
        "1:1": "1024x1024",
        "16:9": "1792x1024",
        "3:4": "1024x1792",
    }.get(aspect_ratio, "1024x1024")


def detect_image_mime(raw: bytes, header_content_type: str | None = None) -> str:
    if header_content_type:
        ct = header_content_type.split(";")[0].strip().lower()
        if ct in ("image/png", "image/jpeg", "image/webp", "image/gif"):
            return ct
    if raw.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if raw.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    if len(raw) >= 12 and raw[:4] == b"RIFF" and raw[8:12] == b"WEBP":
        return "image/webp"
    if raw.startswith(b"GIF8"):
        return "image/gif"
    return "image/png"


def _is_valid_image_bytes(raw: bytes) -> bool:
    if not raw:
        return False
    return (
        raw.startswith(b"\x89PNG\r\n\x1a\n")
        or raw.startswith(b"\xff\xd8\xff")
        or (len(raw) >= 12 and raw[:4] == b"RIFF" and raw[8:12] == b"WEBP")
        or raw.startswith(b"GIF8")
    )


async def generate_image(
    http_client: httpx.AsyncClient,
    request: ImageGenerateRequest,
    direct_http_client: httpx.AsyncClient | None = None,
) -> ImageGenerateResponse:
    if is_pollinations_provider(request.provider_cfg.base_url):
        return await _generate_pollinations_image(http_client, request, direct_http_client)

    started = time.perf_counter()
    url = build_images_url(request.provider_cfg.base_url)
    size = map_aspect_ratio_to_size(
        request.aspect_ratio,
        request.provider_cfg.base_url,
        request.model_id,
    )
    headers = {
        "Authorization": f"Bearer {request.provider_cfg.api_key.strip()}",
        "Content-Type": "application/json",
    }

    body: dict[str, Any] = {
        "model": request.model_id.strip(),
        "prompt": request.prompt.strip(),
        "size": size,
    }
    lower_url = url.lower()
    if "bigmodel" not in lower_url and "modelscope" not in lower_url:
        body["n"] = 1

    clients = _select_clients(url, http_client, direct_http_client)
    last_error = "文生图上游服务暂不可用"

    for c_idx, active_client in enumerate(clients):
        try:
            resp = await active_client.post(
                url,
                headers=headers,
                json=body,
                timeout=httpx.Timeout(connect=12.0, read=90.0, write=20.0, pool=12.0),
            )
            if resp.status_code >= 400:
                msg = _extract_upstream_error(resp.content, resp.status_code)
                code = (
                    status.HTTP_400_BAD_REQUEST
                    if resp.status_code in (400, 401, 403, 422)
                    else status.HTTP_502_BAD_GATEWAY
                )
                raise HTTPException(status_code=code, detail={"message": msg})

            payload = resp.json()
            data_list = payload.get("data") or payload.get("images") or []
            if not isinstance(data_list, list) or not data_list:
                raise HTTPException(
                    status_code=status.HTTP_502_BAD_GATEWAY,
                    detail={"message": "上游生图接口未返回有效图片数据"},
                )

            item = data_list[0]
            if not isinstance(item, dict):
                raise HTTPException(
                    status_code=status.HTTP_502_BAD_GATEWAY,
                    detail={"message": "上游生图返回格式异常"},
                )

            revised_prompt = str(item.get("revised_prompt") or "")
            b64_data = item.get("b64_json") or item.get("base64")
            image_url = item.get("url")

            if isinstance(b64_data, str) and b64_data.strip():
                clean_b64 = b64_data.strip()
                if "," in clean_b64 and clean_b64.startswith("data:"):
                    clean_b64 = clean_b64.split(",", 1)[1]
                raw_bytes = base64.b64decode(clean_b64)
                mime_type = detect_image_mime(raw_bytes)
                elapsed_ms = int((time.perf_counter() - started) * 1000)
                return ImageGenerateResponse(
                    image_base64=base64.b64encode(raw_bytes).decode("ascii"),
                    mime_type=mime_type,
                    revised_prompt=revised_prompt,
                    size=size,
                    elapsed_ms=elapsed_ms,
                )

            if isinstance(image_url, str) and image_url.strip().startswith("http"):
                img_bytes, mime_type = await _download_image_bytes(
                    image_url.strip(),
                    http_client,
                    direct_http_client,
                )
                elapsed_ms = int((time.perf_counter() - started) * 1000)
                return ImageGenerateResponse(
                    image_base64=base64.b64encode(img_bytes).decode("ascii"),
                    mime_type=mime_type,
                    revised_prompt=revised_prompt,
                    size=size,
                    elapsed_ms=elapsed_ms,
                )

            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail={"message": "上游生图接口未返回图片 URL 或 Base64 内容"},
            )
        except HTTPException:
            raise
        except httpx.ConnectError as exc:
            last_error = f"无法连接上游生图服务：{exc}"
            if c_idx + 1 < len(clients):
                continue
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail={"message": last_error},
            ) from exc
        except httpx.HTTPError as exc:
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail={"message": f"生图请求异常：{exc}"},
            ) from exc

    raise HTTPException(
        status_code=status.HTTP_502_BAD_GATEWAY,
        detail={"message": last_error},
    )


async def _generate_pollinations_image(
    http_client: httpx.AsyncClient,
    request: ImageGenerateRequest,
    direct_http_client: httpx.AsyncClient | None = None,
) -> ImageGenerateResponse:
    started = time.perf_counter()
    width, height = map_aspect_ratio_to_dimensions(request.aspect_ratio)
    encoded_prompt = quote(request.prompt.strip(), safe="")
    seed = random.randint(1, 999_999_999)

    base = request.provider_cfg.base_url.strip().rstrip("/")
    if not base.startswith("http"):
        base = "https://gen.pollinations.ai"

    raw_model = request.model_id.strip()
    sub_model = raw_model.split("/", 1)[1].strip() if "/" in raw_model else raw_model
    model_param = f"&model={quote(sub_model, safe='')}" if sub_model else ""

    path_prefix = "/image/" if "gen.pollinations.ai" in base.lower() else "/prompt/"
    url = f"{base}{path_prefix}{encoded_prompt}?width={width}&height={height}&nologo=true&seed={seed}{model_param}"
    req_headers: dict[str, str] = {"User-Agent": "YuuEv/1.0"}
    api_key = request.provider_cfg.api_key.strip()
    if api_key and api_key.lower() != "no-key-required":
        req_headers["Authorization"] = f"Bearer {api_key}"

    clients = _select_clients(url, http_client, direct_http_client)
    last_error = "Pollinations 生图服务暂不可用，请检查 API Key 或切换其他生图模型"

    for c_idx, active_client in enumerate(clients):
        try:
            resp = await active_client.get(
                url,
                headers=req_headers,
                follow_redirects=True,
                timeout=httpx.Timeout(connect=12.0, read=75.0, write=12.0, pool=12.0),
            )
            if resp.status_code in (402, 429):
                raw_text = resp.text or ""
                retry_match = _POLLINATIONS_RETRY_RE.search(raw_text)
                wait_hint = f"请约 {retry_match.group(1)} 秒后重试" if retry_match else "请稍后再试"
                raise HTTPException(
                    status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                    detail={
                        "message": f"Pollinations 免费通道限频中（每 45 秒 1 张，{wait_hint}，或切换为智谱 cogview-3-flash）"
                    },
                )
            if resp.status_code >= 400:
                msg = _extract_upstream_error(resp.content, resp.status_code)
                raise HTTPException(
                    status_code=status.HTTP_502_BAD_GATEWAY,
                    detail={"message": msg},
                )

            if not _is_valid_image_bytes(resp.content):
                raise HTTPException(
                    status_code=status.HTTP_502_BAD_GATEWAY,
                    detail={"message": "Pollinations 未返回有效图片文件，请重试或切换为智谱 cogview-3-flash"},
                )

            mime_type = detect_image_mime(resp.content, resp.headers.get("content-type"))
            elapsed_ms = int((time.perf_counter() - started) * 1000)
            return ImageGenerateResponse(
                image_base64=base64.b64encode(resp.content).decode("ascii"),
                mime_type=mime_type,
                revised_prompt="",
                size=f"{width}x{height}",
                elapsed_ms=elapsed_ms,
            )
        except HTTPException:
            raise
        except httpx.ConnectError as exc:
            last_error = f"无法连接 Pollinations 生图服务：{exc}"
            if c_idx + 1 < len(clients):
                continue
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail={"message": last_error},
            ) from exc
        except httpx.HTTPError as exc:
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail={"message": f"Pollinations 生图请求异常：{exc}"},
            ) from exc

    raise HTTPException(
        status_code=status.HTTP_502_BAD_GATEWAY,
        detail={"message": last_error},
    )


async def _download_image_bytes(
    image_url: str,
    http_client: httpx.AsyncClient,
    direct_http_client: httpx.AsyncClient | None,
) -> tuple[bytes, str]:
    clients = _select_clients(image_url, http_client, direct_http_client)
    for c_idx, client in enumerate(clients):
        try:
            resp = await client.get(
                image_url,
                timeout=httpx.Timeout(connect=10.0, read=45.0, write=10.0, pool=10.0),
            )
            if resp.status_code == 200 and resp.content:
                mime = detect_image_mime(resp.content, resp.headers.get("content-type"))
                return resp.content, mime
        except httpx.ConnectError:
            if c_idx + 1 < len(clients):
                continue
            break
        except Exception:
            break
    raise HTTPException(
        status_code=status.HTTP_502_BAD_GATEWAY,
        detail={"message": "下载生成的图片文件失败，请稍后重试"},
    )
