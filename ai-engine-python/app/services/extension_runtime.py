import json
import time
from dataclasses import dataclass
from datetime import datetime
from typing import Any

import httpx

from app.schemas.chat import McpServerInput, SkillInput
from app.schemas.extensions import McpProbeResponse, McpToolInfo
from app.services.model_discovery import is_direct_cn_host
from app.services.web_search import WebSnippet


def _select_clients(
    url: str,
    http_client: httpx.AsyncClient,
    direct_http_client: httpx.AsyncClient | None,
) -> list[httpx.AsyncClient]:
    if direct_http_client is not None and is_direct_cn_host(url):
        return [direct_http_client, http_client]
    if direct_http_client is not None:
        return [http_client, direct_http_client]
    return [http_client]

_TRIVIAL_GREETINGS = {
    "hi",
    "hello",
    "hey",
    "你好",
    "您好",
    "在吗",
    "谢谢",
    "感谢",
    "ok",
    "好的",
    "收到",
    "拜拜",
}

_MCP_TOOLS_CACHE: dict[str, tuple[float, list[dict[str, Any]]]] = {}
_MCP_CACHE_TTL_SECONDS = 300.0


@dataclass
class DynamicRouteDecision:
    use_web_search: bool
    active_skills: list[SkillInput]
    use_mcp_servers: list[McpServerInput]


def normalize_active_skills(raw_skills: list[SkillInput | str]) -> list[SkillInput]:
    normalized: list[SkillInput] = []
    seen: set[str] = set()
    for item in raw_skills:
        if isinstance(item, SkillInput):
            code = item.code.strip()
            if code and code not in seen:
                seen.add(code)
                normalized.append(item)
        elif isinstance(item, str) and item.strip():
            code = item.strip()
            if code not in seen:
                seen.add(code)
                normalized.append(SkillInput(code=code, name=code, markdown=""))
    return normalized


def select_dynamic_routes(
    user_text: str,
    enable_web_search: bool,
    enabled_plugins: list[str],
    active_skills: list[SkillInput | str],
    mcp_servers: list[McpServerInput],
) -> DynamicRouteDecision:
    """Dynamic tool router: avoid injecting tool schemas into ordinary chitchat."""
    plugin_set = {p.strip().lower() for p in enabled_plugins if p.strip()}
    web_allowed = (not plugin_set) or ("web_search" in plugin_set)
    use_web = bool(enable_web_search and web_allowed)

    skills = normalize_active_skills(active_skills)

    cleaned_q = (user_text or "").strip().lower()
    is_trivial = len(cleaned_q) <= 3 and cleaned_q in _TRIVIAL_GREETINGS
    routed_mcp = [] if is_trivial else list(mcp_servers)

    return DynamicRouteDecision(
        use_web_search=use_web,
        active_skills=skills,
        use_mcp_servers=routed_mcp,
    )


def format_skills_prompt(skills: list[SkillInput]) -> str:
    blocks: list[str] = []
    for sk in skills:
        md = (sk.markdown or "").strip()
        if not md:
            blocks.append(f"- 遵循已激活技能 `@{sk.code}`（{sk.name or sk.code}）的专业规范。")
            continue
        blocks.append(f"### [已激活技能 @{sk.code} · {sk.name or sk.code}]\n{md[:12000]}")
    if not blocks:
        return ""
    return (
        "以下为用户本次主动调用的 SKILL.md 技能规范，请在回答中严格遵循：\n\n"
        + "\n\n".join(blocks)
    )


def format_web_sources_prompt(snippets: list[WebSnippet]) -> str:
    if not snippets:
        return ""
    today = datetime.now().strftime("%Y-%m-%d")
    lines = [
        f"当前日期：{today}。以下是刚刚通过实时联网检索获得的真实来源数据，请严格基于这些实时事实作答，并在对应条目处使用 [1]、[2] 标注来源编号；禁止编造检索结果之外的虚假排名或链接："
    ]
    for idx, item in enumerate(snippets, start=1):
        lines.append(
            f"[{idx}] {item.title}（来源：{item.source}）\n摘要：{item.snippet or '（无摘要）'}\n链接：{item.url}"
        )
    return "\n\n".join(lines)


def _extract_jsonrpc_payload(resp: httpx.Response) -> dict[str, Any] | None:
    content_type = (resp.headers.get("content-type") or "").lower()
    text = resp.text or ""
    if "text/event-stream" in content_type or text.lstrip().startswith("event:") or text.lstrip().startswith("data:"):
        for raw_line in text.splitlines():
            line = raw_line.strip()
            if line.startswith("data:"):
                candidate = line[5:].strip()
                if not candidate or candidate == "[DONE]":
                    continue
                try:
                    parsed = json.loads(candidate)
                    if isinstance(parsed, dict):
                        return parsed
                except ValueError:
                    continue
        return None
    try:
        parsed = resp.json()
        return parsed if isinstance(parsed, dict) else None
    except ValueError:
        return None


async def _post_mcp_jsonrpc(
    client: httpx.AsyncClient,
    endpoint_url: str,
    headers: dict[str, str],
    method: str,
    params: dict[str, Any],
    req_id: int = 1,
    timeout_sec: float = 8.0,
) -> tuple[dict[str, Any] | None, str | None, str | None]:
    req_headers = {
        "Content-Type": "application/json",
        "Accept": "application/json, text/event-stream",
    }
    for k, v in (headers or {}).items():
        if k and v is not None:
            req_headers[str(k)] = str(v)

    body = {
        "jsonrpc": "2.0",
        "id": req_id,
        "method": method,
        "params": params,
    }
    resp = await client.post(
        endpoint_url,
        headers=req_headers,
        json=body,
        timeout=httpx.Timeout(connect=5.0, read=timeout_sec, write=5.0, pool=5.0),
    )
    session_id = resp.headers.get("mcp-session-id")
    if resp.status_code >= 400:
        return None, session_id, f"MCP 端点返回 HTTP {resp.status_code}"
    payload = _extract_jsonrpc_payload(resp)
    if payload is None:
        return None, session_id, "MCP 端点未返回标准 JSON-RPC 2.0 响应"
    if isinstance(payload.get("error"), dict):
        err_msg = payload["error"].get("message") or str(payload["error"])
        return None, session_id, f"MCP 错误：{err_msg}"
    return payload, session_id, None


async def probe_mcp_server(
    http_client: httpx.AsyncClient,
    endpoint_url: str,
    headers: dict[str, str] | None = None,
    direct_http_client: httpx.AsyncClient | None = None,
) -> McpProbeResponse:
    url = endpoint_url.strip()
    if not url.startswith(("http://", "https://")):
        return McpProbeResponse(reachable=False, error="Endpoint URL 必须以 http:// 或 https:// 开头")

    clients = _select_clients(url, http_client, direct_http_client)
    merged_headers = dict(headers or {})
    last_error = "无法连接 MCP 端点"

    for c_idx, client in enumerate(clients):
        try:
            server_name = ""
            # Try MCP initialize first to obtain optional mcp-session-id & serverInfo
            init_payload, session_id, init_err = await _post_mcp_jsonrpc(
                client,
                url,
                merged_headers,
                "initialize",
                {
                    "protocolVersion": "2024-11-05",
                    "capabilities": {},
                    "clientInfo": {"name": "YuuEv", "version": "1.0.0"},
                },
                req_id=1,
            )
            call_headers = dict(merged_headers)
            if session_id:
                call_headers["Mcp-Session-Id"] = session_id
            if init_payload and isinstance(init_payload.get("result"), dict):
                info = init_payload["result"].get("serverInfo")
                if isinstance(info, dict) and info.get("name"):
                    server_name = str(info["name"])

            tools_payload, _, tools_err = await _post_mcp_jsonrpc(
                client,
                url,
                call_headers,
                "tools/list",
                {},
                req_id=2,
            )
            if tools_payload is None:
                return McpProbeResponse(
                    reachable=False,
                    server_name=server_name,
                    error=tools_err or init_err or "拉取 MCP 工具列表失败",
                )

            raw_tools = (tools_payload.get("result") or {}).get("tools") or []
            tools: list[McpToolInfo] = []
            if isinstance(raw_tools, list):
                for item in raw_tools:
                    if isinstance(item, dict) and item.get("name"):
                        tools.append(
                            McpToolInfo(
                                name=str(item["name"]),
                                description=str(item.get("description") or "")[:200],
                            )
                        )
            return McpProbeResponse(reachable=True, server_name=server_name, tools=tools)
        except httpx.ConnectError as exc:
            last_error = f"连接 MCP 端点失败：{exc}"
            if c_idx + 1 < len(clients):
                continue
        except httpx.TimeoutException:
            last_error = "连接 MCP 端点超时"
        except Exception as exc:
            last_error = f"探测 MCP 异常：{exc}"

    return McpProbeResponse(reachable=False, error=last_error)


async def _call_mcp_with_session_fallback(
    client: httpx.AsyncClient,
    endpoint_url: str,
    headers: dict[str, str],
    method: str,
    params: dict[str, Any],
    req_id: int,
    timeout_sec: float,
) -> tuple[dict[str, Any] | None, str | None]:
    payload, _, err = await _post_mcp_jsonrpc(
        client,
        endpoint_url,
        headers,
        method,
        params,
        req_id=req_id,
        timeout_sec=timeout_sec,
    )
    if payload is not None:
        return payload, None

    # Fallback for stateful Streamable HTTP MCP servers requiring initialize + Mcp-Session-Id
    init_payload, session_id, init_err = await _post_mcp_jsonrpc(
        client,
        endpoint_url,
        headers,
        "initialize",
        {
            "protocolVersion": "2024-11-05",
            "capabilities": {},
            "clientInfo": {"name": "YuuEv", "version": "1.0.0"},
        },
        req_id=req_id + 100,
        timeout_sec=min(timeout_sec, 6.0),
    )
    if init_payload is None and not session_id:
        return None, err or init_err

    call_headers = dict(headers or {})
    if session_id:
        call_headers["Mcp-Session-Id"] = session_id
    retry_payload, _, retry_err = await _post_mcp_jsonrpc(
        client,
        endpoint_url,
        call_headers,
        method,
        params,
        req_id=req_id + 101,
        timeout_sec=timeout_sec,
    )
    return retry_payload, retry_err


async def fetch_mcp_openai_tools(
    http_client: httpx.AsyncClient,
    mcp_servers: list[McpServerInput],
    direct_http_client: httpx.AsyncClient | None = None,
) -> tuple[list[dict[str, Any]], dict[str, tuple[McpServerInput, str]]]:
    """Discovers enabled MCP tools (cached 5m) and wraps them as OpenAI function tool schemas."""
    openai_tools: list[dict[str, Any]] = []
    tool_registry: dict[str, tuple[McpServerInput, str]] = {}
    now = time.monotonic()

    for server in mcp_servers:
        cache_key = server.endpoint_url.strip()
        raw_tools: list[dict[str, Any]] | None = None
        if cache_key in _MCP_TOOLS_CACHE:
            cached_at, cached_tools = _MCP_TOOLS_CACHE[cache_key]
            if now - cached_at < _MCP_CACHE_TTL_SECONDS:
                raw_tools = cached_tools

        if raw_tools is None:
            raw_tools = []
            clients = _select_clients(cache_key, http_client, direct_http_client)
            for client in clients:
                try:
                    payload, _ = await _call_mcp_with_session_fallback(
                        client,
                        cache_key,
                        server.headers,
                        "tools/list",
                        {},
                        req_id=10,
                        timeout_sec=4.5,
                    )
                    if payload and isinstance(payload.get("result"), dict):
                        items = payload["result"].get("tools")
                        if isinstance(items, list):
                            raw_tools = [t for t in items if isinstance(t, dict) and t.get("name")]
                            break
                except Exception:
                    continue
            _MCP_TOOLS_CACHE[cache_key] = (now, raw_tools)

        for t in raw_tools[:12]:
            orig_name = str(t["name"])
            safe_alias = f"mcp_{server.code}_{orig_name}".replace("-", "_")[:64]
            schema = t.get("inputSchema")
            if not isinstance(schema, dict):
                schema = {"type": "object", "properties": {}}
            openai_tools.append(
                {
                    "type": "function",
                    "function": {
                        "name": safe_alias,
                        "description": str(t.get("description") or f"MCP tool {orig_name} on {server.name}")[:250],
                        "parameters": schema,
                    },
                }
            )
            tool_registry[safe_alias] = (server, orig_name)

    return openai_tools, tool_registry


async def invoke_mcp_tool(
    http_client: httpx.AsyncClient,
    server: McpServerInput,
    tool_name: str,
    arguments: dict[str, Any],
    direct_http_client: httpx.AsyncClient | None = None,
) -> str:
    url = server.endpoint_url.strip()
    clients = _select_clients(url, http_client, direct_http_client)
    for client in clients:
        try:
            payload, err = await _call_mcp_with_session_fallback(
                client,
                url,
                server.headers,
                "tools/call",
                {"name": tool_name, "arguments": arguments},
                req_id=20,
                timeout_sec=12.0,
            )
            if err:
                return f"MCP 工具调用失败：{err}"
            result = (payload or {}).get("result") or {}
            content = result.get("content")
            if isinstance(content, list):
                parts: list[str] = []
                for block in content:
                    if isinstance(block, dict) and block.get("text"):
                        parts.append(str(block["text"]))
                if parts:
                    return "\n".join(parts)[:6000]
            return json.dumps(result, ensure_ascii=False)[:6000]
        except Exception as exc:
            last_err = str(exc)
            continue
    return f"MCP 工具 {tool_name} 调用异常：{last_err if 'last_err' in locals() else '网络不可达'}"
