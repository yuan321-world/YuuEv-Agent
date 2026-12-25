import asyncio
import json
from collections.abc import AsyncIterator
from typing import Any

import httpx

from app.schemas.chat import AttachmentInput, ChatStreamRequest, SkillInput
from app.services.browser_agent import (
    BrowserSessionOutcome,
    _format_browser_prompt_context,
    stream_browser_use_session,
)
from app.services.extension_runtime import (
    fetch_mcp_openai_tools,
    format_skills_prompt,
    format_web_sources_prompt,
    invoke_mcp_tool,
    select_dynamic_routes,
)
from app.services.model_discovery import is_direct_cn_host, normalize_base_url
from app.services.reasoning_adapter import adapt_reasoning_params
from app.services.web_search import WebSnippet, search_web_general


def format_sse(event: str, data: Any) -> str:
    payload = json.dumps(data, ensure_ascii=False)
    return f"event: {event}\ndata: {payload}\n\n"


class ActiveStreamRegistry:
    def __init__(self) -> None:
        self._events: dict[str, asyncio.Event] = {}

    def register(self, request_id: str) -> asyncio.Event:
        ev = asyncio.Event()
        self._events[request_id] = ev
        return ev

    def cancel(self, request_id: str) -> bool:
        ev = self._events.get(request_id)
        if ev is None:
            return False
        ev.set()
        return True

    def unregister(self, request_id: str) -> None:
        self._events.pop(request_id, None)


stream_registry = ActiveStreamRegistry()


class ThinkTagSplitter:
    """Separates inline <think>...</think> blocks from normal assistant content tokens."""

    _OPEN = "<think>"
    _CLOSE = "</think>"

    def __init__(self) -> None:
        self._in_think = False
        self._buffer = ""

    def feed(self, chunk: str) -> list[tuple[str, str]]:
        if not chunk:
            return []
        self._buffer += chunk
        output: list[tuple[str, str]] = []

        while self._buffer:
            if not self._in_think:
                idx = self._buffer.find(self._OPEN)
                if idx != -1:
                    if idx > 0:
                        output.append(("token", self._buffer[:idx]))
                    self._buffer = self._buffer[idx + len(self._OPEN) :]
                    self._in_think = True
                    continue

                keep = _partial_suffix_len(self._buffer, self._OPEN)
                emit_len = len(self._buffer) - keep
                if emit_len > 0:
                    output.append(("token", self._buffer[:emit_len]))
                    self._buffer = self._buffer[emit_len:]
                break
            else:
                idx = self._buffer.find(self._CLOSE)
                if idx != -1:
                    if idx > 0:
                        output.append(("cot", self._buffer[:idx]))
                    self._buffer = self._buffer[idx + len(self._CLOSE) :]
                    self._in_think = False
                    continue

                keep = _partial_suffix_len(self._buffer, self._CLOSE)
                emit_len = len(self._buffer) - keep
                if emit_len > 0:
                    output.append(("cot", self._buffer[:emit_len]))
                    self._buffer = self._buffer[emit_len:]
                break

        return output

    def flush(self) -> list[tuple[str, str]]:
        if not self._buffer:
            return []
        kind = "cot" if self._in_think else "token"
        text = self._buffer
        self._buffer = ""
        return [(kind, text)]


def _partial_suffix_len(text: str, marker: str) -> int:
    max_len = min(len(text), len(marker) - 1)
    for size in range(max_len, 0, -1):
        if text.endswith(marker[:size]):
            return size
    return 0


def _build_chat_url(base_url: str) -> str:
    cleaned = normalize_base_url(base_url)
    if cleaned.endswith("/chat/completions"):
        return cleaned
    return f"{cleaned}/chat/completions"


def _build_messages(
    request: ChatStreamRequest,
    active_skills: list[SkillInput] | None = None,
    web_snippets: list[WebSnippet] | None = None,
    browser_context: str | None = None,
) -> list[dict[str, Any]]:
    messages: list[dict[str, Any]] = []
    sys_parts = [
        "你是 YuuEv 智能助手，回答应清晰、准确、结构简洁，支持标准 Markdown 与 LaTeX 数学公式。"
    ]
    if request.preference_text and request.preference_text.strip():
        sys_parts.append(f"用户长期偏好参考：{request.preference_text.strip()}")

    if request.long_term_memories:
        mem_lines = [
            f"- [{m.category}] {m.content.strip()}"
            for m in request.long_term_memories[:40]
            if m.content.strip()
        ]
        if mem_lines:
            sys_parts.append(
                "以下是用户跨会话长期记忆库中的已知事实（请自然融入回答，无需生硬逐条复述；若与本轮新表述冲突则以本轮为准）：\n"
                + "\n".join(mem_lines)[:2200]
            )

    if request.history_recalls:
        recall_blocks = []
        for idx, rec in enumerate(request.history_recalls[:6], start=1):
            title = rec.session_title or f"会话 #{rec.session_id}"
            date_tag = f"（{rec.date_label}）" if rec.date_label else ""
            recall_blocks.append(f"[历史记忆 {idx}] 会话「{title}」{date_tag}\n{rec.snippet.strip()}")
        if recall_blocks:
            sys_parts.append(
                "以下为从用户本地历史对话数据库中检索到的相关过往记录（仅在回答当前问题需要延续历史背景时自然参考，禁止编造未记录的细节）：\n\n"
                + "\n\n".join(recall_blocks)[:2400]
            )

    if request.context_summary and request.context_summary.strip():
        sys_parts.append(
            "以下是本会话较早轮次的自动压缩摘要（请与下方近期消息无缝衔接，保持决策、代码与上下文连续性）：\n"
            + request.context_summary.strip()[:1600]
        )

    if active_skills:
        skill_block = format_skills_prompt(active_skills)
        if skill_block:
            sys_parts.append(skill_block)

    if web_snippets:
        web_block = format_web_sources_prompt(web_snippets)
        if web_block:
            sys_parts.append(web_block)

    if browser_context and browser_context.strip():
        sys_parts.append(browser_context.strip())

    has_system = any(m.role == "system" for m in request.messages)
    if not has_system:
        messages.append({"role": "system", "content": "\n\n".join(sys_parts)})

    for msg in request.messages:
        messages.append({"role": msg.role, "content": msg.content})

    if request.attachments and messages and messages[-1]["role"] == "user":
        messages[-1]["content"] = _attach_to_user_content(
            str(messages[-1]["content"]), request.attachments
        )

    return messages


def _attach_to_user_content(
    base_text: str, attachments: list[AttachmentInput]
) -> str | list[dict[str, Any]]:
    text_blocks: list[str] = []
    image_urls: list[str] = []

    for item in attachments:
        if item.image_data_url:
            image_urls.append(item.image_data_url)
        elif item.text_content:
            snippet = item.text_content[:12000]
            text_blocks.append(f"[附件: {item.name}]\n{snippet}")
        else:
            text_blocks.append(f"[附件: {item.name}]")

    combined_text = base_text
    if text_blocks:
        prefix = "\n\n".join(text_blocks)
        combined_text = f"{prefix}\n\n{base_text}" if base_text else prefix

    if not image_urls:
        return combined_text

    parts: list[dict[str, Any]] = [{"type": "text", "text": combined_text or "请分析以下图片内容"}]
    for url in image_urls:
        parts.append({"type": "image_url", "image_url": {"url": url}})
    return parts


def _build_payload(
    request: ChatStreamRequest,
    messages: list[dict[str, Any]],
    include_extras: bool,
) -> dict[str, Any]:
    body: dict[str, Any] = {
        "model": request.model_id,
        "messages": messages,
        "stream": True,
    }
    if include_extras:
        body["stream_options"] = {"include_usage": True}
        adapted = adapt_reasoning_params(
            model_id=request.model_id,
            reasoning_effort=request.reasoning_effort,
            base_url=request.provider_cfg.base_url,
        )
        body.update(adapted.request_kwargs)
        body.update(adapted.extra_body)
    return body


async def stream_chat_completion(
    http_client: httpx.AsyncClient,
    request: ChatStreamRequest,
    direct_http_client: httpx.AsyncClient | None = None,
) -> AsyncIterator[str]:
    cancel_event = stream_registry.register(request.request_id)
    prompt_tokens = 0
    completion_tokens = 0
    stopped = False

    try:
        url = _build_chat_url(request.provider_cfg.base_url)
        latest_user_text = next(
            (m.content for m in reversed(request.messages) if m.role == "user"),
            "",
        )
        route = select_dynamic_routes(
            user_text=latest_user_text,
            enable_web_search=request.enable_web_search,
            enabled_plugins=request.enabled_plugins,
            active_skills=request.active_skills,
            mcp_servers=request.mcp_servers,
        )

        web_snippets: list[WebSnippet] = []
        if route.active_skills:
            names = "、".join((sk.name or sk.code) for sk in route.active_skills)
            yield format_sse(
                "status",
                {
                    "requestId": request.request_id,
                    "stage": "skills_loaded",
                    "text": f"已装载技能：{names}",
                },
            )

        browser_context = ""
        if (
            request.enable_browser_use
            and "browser_use" in (request.enabled_plugins or ["browser_use"])
            and latest_user_text.strip()
        ):
            browser_outcome = BrowserSessionOutcome()
            async for ev_type, ev_payload in stream_browser_use_session(
                http_client=http_client,
                direct_http_client=direct_http_client,
                request=request,
                user_goal=latest_user_text.strip(),
                cancel_event=cancel_event,
                active_skills=route.active_skills,
                outcome=browser_outcome,
            ):
                yield format_sse(ev_type, ev_payload)
            if browser_outcome.stopped or cancel_event.is_set():
                stopped = True
                yield format_sse(
                    "done",
                    {
                        "usage": {"promptTokens": 0, "completionTokens": 0},
                        "stopped": True,
                    },
                )
                return
            browser_context = _format_browser_prompt_context(browser_outcome)

        if route.use_web_search and not request.enable_browser_use and latest_user_text.strip():
            yield format_sse(
                "status",
                {
                    "requestId": request.request_id,
                    "stage": "searching",
                    "text": "正在联网检索实时资料...",
                },
            )
            wants_top_list = any(
                k in latest_user_text.lower()
                for k in ("前十", "前10", "top 10", "top10", "10个", "十个", "榜单", "排行")
            )
            web_snippets = await search_web_general(
                http_client=http_client,
                query=latest_user_text,
                direct_http_client=direct_http_client,
                max_results=10 if wants_top_list else 6,
            )
            if web_snippets:
                yield format_sse(
                    "sources",
                    [{"label": s.title, "url": s.url} for s in web_snippets],
                )
            else:
                yield format_sse(
                    "status",
                    {
                        "requestId": request.request_id,
                        "stage": "search_empty",
                        "text": "暂未检索到强相关的公开实时网页，将基于模型知识作答...",
                    },
                )

        messages = _build_messages(
            request,
            active_skills=route.active_skills,
            web_snippets=web_snippets,
            browser_context=browser_context,
        )
        headers = {
            "Authorization": f"Bearer {request.provider_cfg.api_key.strip()}",
            "Content-Type": "application/json",
            "Accept": "text/event-stream",
        }

        # Build client order: direct first for CN/local hosts, proxy-aware first for global hosts
        client_candidates: list[httpx.AsyncClient] = []
        if direct_http_client is not None and is_direct_cn_host(url):
            client_candidates.extend([direct_http_client, http_client])
        else:
            client_candidates.append(http_client)
            if direct_http_client is not None:
                client_candidates.append(direct_http_client)

        # Optional dynamic MCP tool execution round (only when user enabled custom MCP servers)
        if route.use_mcp_servers and not cancel_event.is_set():
            openai_tools, tool_registry = await fetch_mcp_openai_tools(
                http_client=http_client,
                mcp_servers=route.use_mcp_servers,
                direct_http_client=direct_http_client,
            )
            if openai_tools:
                yield format_sse(
                    "status",
                    {
                        "requestId": request.request_id,
                        "stage": "mcp_routing",
                        "text": f"已按需发现 {len(openai_tools)} 个 MCP 工具，正在判断是否需要调用...",
                    },
                )
                mcp_tool_notes = await _run_optional_mcp_tool_round(
                    client_candidates=client_candidates,
                    url=url,
                    headers=headers,
                    model_id=request.model_id,
                    messages=messages,
                    openai_tools=openai_tools,
                    tool_registry=tool_registry,
                    http_client=http_client,
                    direct_http_client=direct_http_client,
                )
                if mcp_tool_notes:
                    yield format_sse(
                        "status",
                        {
                            "requestId": request.request_id,
                            "stage": "mcp_done",
                            "text": f"已完成 MCP 工具调用（{len(mcp_tool_notes)} 项），正在汇总回答...",
                        },
                    )
                    messages.append(
                        {
                            "role": "system",
                            "content": "以下是本次调用自定义 MCP 工具获得的实时结果，请结合这些数据回答用户：\n\n"
                            + "\n\n".join(mcp_tool_notes),
                        }
                    )

        yield format_sse(
            "status",
            {
                "requestId": request.request_id,
                "stage": "generating",
                "text": f"正在调用 {request.model_id} 生成回复...",
            },
        )

        splitter = ThinkTagSplitter()
        succeeded = False
        last_error_text = "上游模型服务调用失败"

        for client_idx, active_client in enumerate(client_candidates):
            if cancel_event.is_set():
                stopped = True
                break

            connect_failed_can_fallback = False
            for idx, include_extras in enumerate((True, False)):
                if cancel_event.is_set():
                    stopped = True
                    break

                payload = _build_payload(request, messages, include_extras=include_extras)
                try:
                    async with active_client.stream(
                        "POST",
                        url,
                        headers=headers,
                        json=payload,
                        timeout=httpx.Timeout(connect=15.0, read=120.0, write=30.0, pool=15.0),
                    ) as response:
                        if response.status_code in (400, 422) and idx == 0:
                            raw_err = await response.aread()
                            last_error_text = _extract_upstream_error(raw_err, response.status_code)
                            continue

                        if response.status_code >= 400:
                            raw_err = await response.aread()
                            last_error_text = _extract_upstream_error(raw_err, response.status_code)
                            yield format_sse(
                                "error",
                                {"code": 50201, "message": last_error_text},
                            )
                            return

                        succeeded = True
                        async for raw_line in response.aiter_lines():
                            if cancel_event.is_set():
                                stopped = True
                                break

                            line = raw_line.strip()
                            if not line or line.startswith(":") or not line.startswith("data:"):
                                continue

                            data_str = line[5:].strip()
                            if data_str == "[DONE]":
                                break

                            try:
                                chunk = json.loads(data_str)
                            except ValueError:
                                continue

                            usage = chunk.get("usage")
                            if isinstance(usage, dict):
                                prompt_tokens = int(usage.get("prompt_tokens") or prompt_tokens)
                                completion_tokens = int(
                                    usage.get("completion_tokens") or completion_tokens
                                )

                            choices = chunk.get("choices")
                            if not isinstance(choices, list) or not choices:
                                continue

                            delta = choices[0].get("delta") or {}
                            if not isinstance(delta, dict):
                                continue

                            reasoning_piece = (
                                delta.get("reasoning_content")
                                or delta.get("reasoning")
                                or ""
                            )
                            if isinstance(reasoning_piece, str) and reasoning_piece:
                                yield format_sse("cot", {"delta": reasoning_piece})

                            content_piece = delta.get("content") or ""
                            if isinstance(content_piece, str) and content_piece:
                                for kind, piece in splitter.feed(content_piece):
                                    yield format_sse(kind, {"delta": piece})

                        for kind, piece in splitter.flush():
                            yield format_sse(kind, {"delta": piece})
                        break

                except httpx.TimeoutException:
                    yield format_sse(
                        "error",
                        {"code": 50201, "message": "上游模型响应超时，请稍后重试或切换模型"},
                    )
                    return
                except httpx.ConnectError as exc:
                    last_error_text = f"无法连接上游模型服务：{exc}"
                    if client_idx + 1 < len(client_candidates):
                        connect_failed_can_fallback = True
                        break
                    yield format_sse("error", {"code": 50201, "message": last_error_text})
                    return
                except httpx.HTTPError as exc:
                    yield format_sse(
                        "error",
                        {"code": 50201, "message": f"无法连接上游模型服务：{exc}"},
                    )
                    return

            if succeeded or stopped or not connect_failed_can_fallback:
                break

        if not succeeded and not stopped:
            yield format_sse("error", {"code": 50201, "message": last_error_text})
            return

        yield format_sse(
            "done",
            {
                "usage": {
                    "promptTokens": prompt_tokens,
                    "completionTokens": completion_tokens,
                },
                "stopped": stopped,
            },
        )
    finally:
        stream_registry.unregister(request.request_id)


async def _run_optional_mcp_tool_round(
    client_candidates: list[httpx.AsyncClient],
    url: str,
    headers: dict[str, str],
    model_id: str,
    messages: list[dict[str, Any]],
    openai_tools: list[dict[str, Any]],
    tool_registry: dict[str, tuple[Any, str]],
    http_client: httpx.AsyncClient,
    direct_http_client: httpx.AsyncClient | None,
) -> list[str]:
    """Single lightweight non-streaming tool-call check for enabled MCP servers; never breaks main chat."""
    probe_body = {
        "model": model_id,
        "messages": messages,
        "tools": openai_tools,
        "tool_choice": "auto",
        "stream": False,
        "max_tokens": 512,
    }
    probe_headers = {k: v for k, v in headers.items() if k.lower() != "accept"}
    probe_headers["Accept"] = "application/json"

    tool_calls: list[dict[str, Any]] = []
    for client in client_candidates:
        try:
            resp = await client.post(
                url,
                headers=probe_headers,
                json=probe_body,
                timeout=httpx.Timeout(connect=10.0, read=25.0, write=15.0, pool=10.0),
            )
            if resp.status_code >= 400:
                return []
            data = resp.json()
            choices = data.get("choices") or []
            if choices and isinstance(choices[0], dict):
                msg = choices[0].get("message") or {}
                calls = msg.get("tool_calls")
                if isinstance(calls, list):
                    tool_calls = [c for c in calls if isinstance(c, dict)]
            break
        except Exception:
            continue

    if not tool_calls:
        return []

    notes: list[str] = []
    for call in tool_calls[:4]:
        fn = call.get("function") or {}
        alias = str(fn.get("name") or "")
        if alias not in tool_registry:
            continue
        server, real_name = tool_registry[alias]
        raw_args = fn.get("arguments") or "{}"
        try:
            parsed_args = json.loads(raw_args) if isinstance(raw_args, str) else dict(raw_args)
        except Exception:
            parsed_args = {}
        output = await invoke_mcp_tool(
            http_client=http_client,
            server=server,
            tool_name=real_name,
            arguments=parsed_args,
            direct_http_client=direct_http_client,
        )
        notes.append(f"[MCP {server.name or server.code} / {real_name}]\n{output}")
    return notes


def _extract_upstream_error(raw: bytes, status_code: int) -> str:
    text = raw.decode("utf-8", errors="ignore").strip()
    if text:
        try:
            parsed = json.loads(text)
            if isinstance(parsed, dict):
                err = parsed.get("error")
                if isinstance(err, dict) and err.get("message"):
                    return f"上游模型错误 ({status_code}): {err['message']}"
                if parsed.get("message"):
                    return f"上游模型错误 ({status_code}): {parsed['message']}"
        except ValueError:
            pass
    if status_code in (401, 403):
        return "API Key 无效、已过期或余额不足"
    if status_code == 429:
        return "上游模型频率超限，请稍后再试"
    return f"上游模型返回错误状态码 ({status_code})"
