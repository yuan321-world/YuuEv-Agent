import json
import re
from typing import Any

import httpx

from app.schemas.chat import ChatMessageInput
from app.schemas.memory import (
    CompressContextRequest,
    CompressContextResponse,
    ExistingMemoryItem,
    MemoryCategory,
    MemoryExtractRequest,
    MemoryExtractResponse,
    MemoryOperation,
)
from app.services.model_discovery import is_direct_cn_host, normalize_base_url

_ALLOWED_CATEGORIES: set[str] = {"PROFILE", "PREFERENCE", "PROJECT", "FACT"}
_THINK_TAG_RE = re.compile(r"<think>.*?</think>", re.DOTALL | re.IGNORECASE)
_CODE_FENCE_RE = re.compile(r"```(?:json)?\s*(.*?)\s*```", re.DOTALL | re.IGNORECASE)


def _chat_url(base_url: str) -> str:
    cleaned = normalize_base_url(base_url)
    if cleaned.endswith("/chat/completions"):
        return cleaned
    return f"{cleaned}/chat/completions"


def _ordered_clients(
    url: str,
    http_client: httpx.AsyncClient,
    direct_http_client: httpx.AsyncClient | None,
) -> list[httpx.AsyncClient]:
    out: list[httpx.AsyncClient] = []
    if direct_http_client is not None and is_direct_cn_host(url):
        out.append(direct_http_client)
        if http_client is not direct_http_client:
            out.append(http_client)
        return out
    out.append(http_client)
    if direct_http_client is not None and direct_http_client is not http_client:
        out.append(direct_http_client)
    return out


async def _call_chat_once(
    http_client: httpx.AsyncClient,
    direct_http_client: httpx.AsyncClient | None,
    base_url: str,
    api_key: str,
    model_id: str,
    messages: list[dict[str, str]],
    max_tokens: int = 700,
    temperature: float = 0.1,
    timeout_sec: float = 22.0,
) -> str | None:
    url = _chat_url(base_url)
    headers = {
        "Authorization": f"Bearer {api_key.strip()}",
        "Content-Type": "application/json",
    }
    body: dict[str, Any] = {
        "model": model_id,
        "messages": messages,
        "stream": False,
        "temperature": temperature,
        "max_tokens": max_tokens,
    }
    for client in _ordered_clients(url, http_client, direct_http_client):
        try:
            resp = await client.post(
                url,
                headers=headers,
                json=body,
                timeout=httpx.Timeout(connect=8.0, read=timeout_sec, write=10.0, pool=8.0),
            )
            if resp.status_code != 200:
                continue
            data = resp.json()
            choices = data.get("choices") or []
            if not choices:
                continue
            content = (choices[0].get("message") or {}).get("content")
            if isinstance(content, str) and content.strip():
                return content.strip()
        except Exception:
            continue
    return None


def _extract_json_object(raw_text: str) -> dict[str, Any] | None:
    cleaned = _THINK_TAG_RE.sub("", raw_text or "").strip()
    fence = _CODE_FENCE_RE.search(cleaned)
    if fence:
        cleaned = fence.group(1).strip()
    try:
        parsed = json.loads(cleaned)
        if isinstance(parsed, dict):
            return parsed
    except ValueError:
        pass

    start = cleaned.find("{")
    end = cleaned.rfind("}")
    if start != -1 and end > start:
        try:
            parsed = json.loads(cleaned[start : end + 1])
            if isinstance(parsed, dict):
                return parsed
        except ValueError:
            return None
    return None


def _normalize_category(raw: Any) -> MemoryCategory:
    val = str(raw or "FACT").strip().upper()
    if val in _ALLOWED_CATEGORIES:
        return val  # type: ignore[return-value]
    return "FACT"


def _is_duplicate_content(content: str, existing: list[ExistingMemoryItem]) -> bool:
    norm = re.sub(r"\s+", "", content.lower())
    if len(norm) < 4:
        return True
    for item in existing:
        ex_norm = re.sub(r"\s+", "", (item.content or "").lower())
        if not ex_norm:
            continue
        if norm == ex_norm or (len(norm) >= 8 and norm in ex_norm) or (len(ex_norm) >= 8 and ex_norm in norm):
            return True
    return False


async def extract_user_memories(
    http_client: httpx.AsyncClient,
    request: MemoryExtractRequest,
    direct_http_client: httpx.AsyncClient | None = None,
) -> MemoryExtractResponse:
    user_msg = request.user_message.strip()
    if len(user_msg) < 4:
        return MemoryExtractResponse(operations=[])

    existing_lines = [
        f"- [id={m.id}][{m.category}] {m.content}"
        for m in request.existing_memories[:40]
        if m.content.strip()
    ]
    existing_block = "\n".join(existing_lines) if existing_lines else "（当前暂无已有记忆）"

    sys_prompt = (
        "你是个人长期记忆提炼器。请判断用户最新发言中是否包含值得跨会话长期记住的个人事实。\n"
        "严格遵守：\n"
        "1. 宁缺毋滥：一次性普通问答、百科查询、代码排错细节、纯寒暄必须返回 {\"operations\": []}。\n"
        "2. 仅提炼稳定长期信息，分类为：\n"
        "   - PROFILE: 身份/职业/学历/称呼/常驻城市（如：常驻南京、计算机专业大四学生）\n"
        "   - PREFERENCE: 长期习惯/饮食忌口/回答风格/常用技术栈偏好（如：不吃辣、代码偏好 Vue 3 + TypeScript）\n"
        "   - PROJECT: 用户正在长期开发或维护的个人项目背景（如：正在开发 YuuEv 多智能体地图对话系统）\n"
        "   - FACT: 其他明确要求“记住我…”的长期事实。\n"
        "3. 每条 content 简明客观（10~80字，使用第三人称或直述，如“用户常驻上海”），一次最多返回 2 条。\n"
        "4. 若已有记忆已涵盖相同事实，不要重复 add；若新信息修正/更新了已有记忆（如换了城市或技术栈），使用 action=\"update\" 并指定 target_id。\n"
        "5. 仅输出严格 JSON：{\"operations\": [{\"action\": \"add\"|\"update\", \"category\": \"PROFILE\"|\"PREFERENCE\"|\"PROJECT\"|\"FACT\", \"content\": \"...\", \"target_id\": null|123}]}。"
    )
    user_prompt = (
        f"已有记忆列表：\n{existing_block}\n\n"
        f"本轮用户消息：\n{user_msg[:2500]}\n\n"
        f"助手回复摘要（仅作语境参考，不要把助手臆测当成用户事实）：\n{(request.assistant_message or '')[:800]}"
    )

    raw = await _call_chat_once(
        http_client=http_client,
        direct_http_client=direct_http_client,
        base_url=request.provider_cfg.base_url,
        api_key=request.provider_cfg.api_key,
        model_id=request.model_id,
        messages=[
            {"role": "system", "content": sys_prompt},
            {"role": "user", "content": user_prompt},
        ],
        max_tokens=420,
        temperature=0.05,
        timeout_sec=18.0,
    )
    if not raw:
        return MemoryExtractResponse(operations=[])

    parsed = _extract_json_object(raw)
    if not parsed or not isinstance(parsed.get("operations"), list):
        return MemoryExtractResponse(operations=[])

    existing_ids = {m.id for m in request.existing_memories}
    operations: list[MemoryOperation] = []
    seen_new: set[str] = set()

    for raw_op in parsed["operations"][:3]:
        if not isinstance(raw_op, dict):
            continue
        action = str(raw_op.get("action") or "add").strip().lower()
        if action not in ("add", "update"):
            continue
        content = re.sub(r"\s+", " ", str(raw_op.get("content") or "")).strip()
        if len(content) < 4 or len(content) > 280:
            continue
        category = _normalize_category(raw_op.get("category"))
        target_id = raw_op.get("target_id")
        if action == "update":
            if not isinstance(target_id, int) or target_id not in existing_ids:
                action = "add"
                target_id = None
        else:
            target_id = None

        if action == "add" and _is_duplicate_content(content, request.existing_memories):
            continue
        dedup_key = re.sub(r"\s+", "", content.lower())
        if dedup_key in seen_new:
            continue
        seen_new.add(dedup_key)

        operations.append(
            MemoryOperation(
                action=action,  # type: ignore[arg-type]
                category=category,
                content=content,
                target_id=target_id,
            )
        )

    return MemoryExtractResponse(operations=operations)


def _build_fallback_summary(existing_summary: str | None, messages: list[ChatMessageInput]) -> str:
    parts: list[str] = []
    if existing_summary and existing_summary.strip():
        parts.append(existing_summary.strip()[:320])

    user_points: list[str] = []
    assistant_points: list[str] = []
    for msg in messages:
        clean = re.sub(r"\s+", " ", (msg.content or "")).strip()
        if not clean:
            continue
        snippet = clean[:95] + ("…" if len(clean) > 95 else "")
        if msg.role == "user":
            user_points.append(snippet)
        elif msg.role == "assistant":
            assistant_points.append(snippet)

    if user_points:
        parts.append("用户关键诉求：" + "；".join(user_points[-4:]))
    if assistant_points:
        parts.append("阶段结论要点：" + "；".join(assistant_points[-3:]))
    joined = "\n".join(parts).strip()
    return joined[:700] if joined else "早期对话已压缩。"


async def compress_conversation_context(
    http_client: httpx.AsyncClient,
    request: CompressContextRequest,
    direct_http_client: httpx.AsyncClient | None = None,
) -> CompressContextResponse:
    transcript_lines: list[str] = []
    char_budget = 14000
    used = 0
    for msg in request.messages:
        role_label = "用户" if msg.role == "user" else "助手"
        text = (msg.content or "").strip()
        if not text:
            continue
        piece = text[:1600] + ("…(已省略)" if len(text) > 1600 else "")
        line = f"[{role_label}] {piece}"
        if used + len(line) > char_budget and transcript_lines:
            break
        transcript_lines.append(line)
        used += len(line)

    if not transcript_lines:
        return CompressContextResponse(
            summary=(request.existing_summary or "").strip(),
            used_fallback=True,
        )

    sys_prompt = (
        "你是长对话上下文压缩专家。请将「已有历史摘要」与「新增待压缩对话」合并为一份高度凝练的中文滚动摘要。\n"
        "要求：\n"
        "1. 严格控制在 250~600 字以内，分点清晰，直接输出摘要正文（不要输出寒暄、开场白或 Markdown 代码块）。\n"
        "2. 必须保留：用户核心目标与背景、已确认的方案/偏好/参数、涉及的关键文件名/接口/代码约束、尚未完成的待办问题。\n"
        "3. 删除重复试错、过程性寒暄与大段冗余代码，仅保留结论与接口契约。"
    )
    prev_block = (
        f"已有历史摘要：\n{request.existing_summary.strip()}\n\n"
        if request.existing_summary and request.existing_summary.strip()
        else ""
    )
    focus_block = (
        f"用户本次特别指定保留的重点：\n{request.focus_instruction.strip()}\n\n"
        if request.focus_instruction and request.focus_instruction.strip()
        else ""
    )
    user_prompt = f"{prev_block}{focus_block}新增待压缩对话：\n" + "\n\n".join(transcript_lines)

    raw = await _call_chat_once(
        http_client=http_client,
        direct_http_client=direct_http_client,
        base_url=request.provider_cfg.base_url,
        api_key=request.provider_cfg.api_key,
        model_id=request.model_id,
        messages=[
            {"role": "system", "content": sys_prompt},
            {"role": "user", "content": user_prompt},
        ],
        max_tokens=850,
        temperature=0.15,
        timeout_sec=25.0,
    )
    if raw:
        cleaned = _THINK_TAG_RE.sub("", raw).strip()
        if cleaned:
            return CompressContextResponse(summary=cleaned[:1200], used_fallback=False)

    return CompressContextResponse(
        summary=_build_fallback_summary(request.existing_summary, request.messages),
        used_fallback=True,
    )
