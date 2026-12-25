import json
import re
from typing import Any

import httpx

from app.schemas.pet import PetChatRequest, PetChatResponse, PetMood
from app.services.model_discovery import is_direct_cn_host, normalize_base_url

_ALLOWED_MOODS: set[str] = {"idle", "happy", "shy", "thinking", "eureka", "curtsy", "yawn", "error"}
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


def infer_mood_from_text(reply_text: str) -> PetMood:
    t = (reply_text or "").lower()
    if any(k in t for k in ("害羞", "脸红", "不好意思", "呜…", "别戳", "夸得")):
        return "shy"
    if any(k in t for k in ("困", "哈欠", "睡", "晚安", "早点休息", "好累")):
        return "yawn"
    if any(k in t for k in ("想到", "主意", "建议", "办法", "灵感", "原来如此", "叮")):
        return "eureka"
    if any(k in t for k in ("遵命", "效劳", "行礼", "欢迎", "收到", "交给我", "不客气")):
        return "curtsy"
    if any(k in t for k in ("太棒", "开心", "哈哈", "耶", "加油", "祝你", "好耶")):
        return "happy"
    if any(k in t for k in ("想想", "推演", "核对", "分析")):
        return "thinking"
    if any(k in t for k in ("抱歉", "出错", "没连上")):
        return "error"
    return "idle"


def parse_pet_reply(raw_text: str) -> PetChatResponse:
    cleaned = _THINK_TAG_RE.sub("", raw_text or "").strip()
    fence = _CODE_FENCE_RE.search(cleaned)
    candidate = fence.group(1).strip() if fence else cleaned

    parsed: dict[str, Any] | None = None
    try:
        obj = json.loads(candidate)
        if isinstance(obj, dict):
            parsed = obj
    except ValueError:
        start = candidate.find("{")
        end = candidate.rfind("}")
        if start != -1 and end > start:
            try:
                obj = json.loads(candidate[start : end + 1])
                if isinstance(obj, dict):
                    parsed = obj
            except ValueError:
                parsed = None

    if parsed and isinstance(parsed.get("reply"), str) and parsed["reply"].strip():
        reply = parsed["reply"].strip()[:360]
        raw_mood = str(parsed.get("mood") or "").strip().lower()
        mood: PetMood = raw_mood if raw_mood in _ALLOWED_MOODS else infer_mood_from_text(reply)  # type: ignore[assignment]
        return PetChatResponse(reply=reply, mood=mood)

    plain = cleaned.strip()[:360]
    if not plain:
        return PetChatResponse(reply="唔，刚刚走了下神，再跟我说一次好不好？", mood="shy")
    return PetChatResponse(reply=plain, mood=infer_mood_from_text(plain))


async def generate_pet_chat_reply(
    http_client: httpx.AsyncClient,
    request: PetChatRequest,
    direct_http_client: httpx.AsyncClient | None = None,
) -> PetChatResponse:
    nickname = (request.user_nickname or "").strip()
    time_hint = (request.current_time_label or "").strip()
    pref_hint = (request.preference_text or "").strip()

    sys_lines = [
        "你是「Yuu 酱」，住在 YuuEv 智能对话与地图探索网站右下角的银白长发星夜女仆桌面宠物。",
        "性格：温柔细心、带一点活泼俏皮，说话自然像朋友一样亲切，不要油腻、不要过度堆砌颜文字或长篇大论。",
        "回复长度：日常聊天控制在 1~3 句（20~90 字）方便头顶气泡小窗阅读；若用户问具体知识/小问题，也简明清晰地答到重点（不超过 180 字）。",
        '必须只输出一个严格 JSON 对象，不要包含 Markdown 代码块或任何多余文字：{"reply": "你的回复正文", "mood": "happy|shy|thinking|eureka|curtsy|yawn|idle"}。',
        "mood 挑选规则：被夸奖/摸头选 shy 或 happy；给出点子/答疑解惑选 eureka；礼貌问候/收到吩咐/回应感谢选 curtsy；聊到熬夜/犯困/晚安选 yawn；思考分析选 thinking；日常轻松聊天选 happy 或 idle。",
    ]
    if nickname:
        sys_lines.append(f"当前用户昵称：{nickname}（可以自然地称呼对方，不用每句都喊）。")
    if time_hint:
        sys_lines.append(f"当前时间：{time_hint}。")
    if pref_hint:
        sys_lines.append(f"用户偏好参考：{pref_hint[:300]}")

    messages: list[dict[str, str]] = [{"role": "system", "content": "\n".join(sys_lines)}]
    for h in request.history[-12:]:
        text = h.content.strip()
        if text:
            messages.append({"role": h.role, "content": text[:500]})
    messages.append({"role": "user", "content": request.message.strip()[:800]})

    url = _chat_url(request.provider_cfg.base_url)
    headers = {
        "Authorization": f"Bearer {request.provider_cfg.api_key.strip()}",
        "Content-Type": "application/json",
    }
    body: dict[str, Any] = {
        "model": request.model_id,
        "messages": messages,
        "stream": False,
        "temperature": 0.72,
        "max_tokens": 360,
    }
    if "bigmodel.cn" in url.lower():
        body["thinking"] = {"type": "disabled"}

    for client in _ordered_clients(url, http_client, direct_http_client):
        try:
            resp = await client.post(
                url,
                headers=headers,
                json=body,
                timeout=httpx.Timeout(connect=8.0, read=22.0, write=10.0, pool=8.0),
            )
            if resp.status_code in (400, 422) and "thinking" in body:
                retry_body = dict(body)
                retry_body.pop("thinking", None)
                resp = await client.post(
                    url,
                    headers=headers,
                    json=retry_body,
                    timeout=httpx.Timeout(connect=8.0, read=22.0, write=10.0, pool=8.0),
                )
            if resp.status_code != 200:
                continue
            data = resp.json()
            choices = data.get("choices") or []
            if not choices:
                continue
            content = (choices[0].get("message") or {}).get("content")
            if isinstance(content, str) and content.strip():
                return parse_pet_reply(content)
        except Exception:
            continue

    return PetChatResponse(
        reply="呜，刚刚信号打了个盹没连上模型，稍后再戳我聊聊吧！",
        mood="error",
    )
