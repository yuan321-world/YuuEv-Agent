import asyncio
import base64
import ipaddress
import json
import re
from dataclasses import dataclass, field
from typing import Any
from urllib.parse import quote_plus, urlparse

import httpx

from app.schemas.chat import ChatStreamRequest, SkillInput
from app.services.model_discovery import is_direct_cn_host, normalize_base_url

DEFAULT_BROWSER_MAX_STEPS = 12
VIEWPORT_WIDTH = 1280
VIEWPORT_HEIGHT = 760
BING_CN_HOME = "https://cn.bing.com/"
BING_CN_SEARCH = "https://cn.bing.com/search?q={query}&mkt=zh-CN"

_THINK_TAG_RE = re.compile(r"<think>.*?</think>", re.DOTALL | re.IGNORECASE)
_CODE_FENCE_RE = re.compile(r"```(?:json)?\s*(.*?)\s*```", re.DOTALL | re.IGNORECASE)
_URL_RE = re.compile(r"https?://[^\s<>'\"`)\]}，。；！？、]+", re.IGNORECASE)

_BLOCKED_HOSTNAMES = {
    "localhost",
    "localhost.localdomain",
    "0.0.0.0",
    "127.0.0.1",
    "::1",
    "metadata.google.internal",
}

_CAPTCHA_KEYWORDS = (
    "人机验证",
    "安全验证",
    "拖动滑块",
    "点击下方完成验证",
    "verify you are human",
    "are you a robot",
    "cloudflare turnstile",
    "just a moment...",
    "attention required! | cloudflare",
    "hcaptcha",
    "recaptcha",
)

_SENSITIVE_URL_MARKERS = (
    "alipay.com/cashier",
    "wx.tenpay.com",
    "pay.weixin.qq.com",
    "/checkout/pay",
    "/payment/confirm",
)

_EXTRACT_DOM_JS = r"""
() => {
  const vw = window.innerWidth || 1280;
  const vh = window.innerHeight || 760;

  // Clear stale refs
  document.querySelectorAll('[data-yuuev-ref]').forEach((el) => el.removeAttribute('data-yuuev-ref'));

  const selector = [
    'a[href]',
    'button',
    'input:not([type="hidden"])',
    'textarea',
    'select',
    '[role="button"]',
    '[role="link"]',
    '[role="textbox"]',
    '[role="searchbox"]',
    '[role="tab"]',
    '[contenteditable="true"]'
  ].join(',');

  const nodes = Array.from(document.querySelectorAll(selector));
  const items = [];
  let refIdx = 1;

  for (const el of nodes) {
    if (refIdx > 60) break;
    const style = window.getComputedStyle(el);
    if (!style || style.display === 'none' || style.visibility === 'hidden' || Number(style.opacity) === 0) {
      continue;
    }
    const rect = el.getBoundingClientRect();
    if (rect.width < 6 || rect.height < 6) continue;
    if (rect.bottom < -40 || rect.top > vh + 160 || rect.right < 0 || rect.left > vw) continue;

    const tag = el.tagName.toLowerCase();
    const role = el.getAttribute('role') || '';
    const inputType = tag === 'input' ? (el.getAttribute('type') || 'text') : '';
    const rawLabel =
      (el.innerText || el.textContent || '')
        .replace(/\s+/g, ' ')
        .trim() ||
      (el.getAttribute('aria-label') || '').trim() ||
      (el.getAttribute('placeholder') || '').trim() ||
      (el.getAttribute('title') || '').trim() ||
      (el.getAttribute('value') || '').trim();

    const href = tag === 'a' ? (el.getAttribute('href') || '').trim() : '';
    if (!rawLabel && tag !== 'input' && tag !== 'textarea' && tag !== 'select') continue;

    const ref = refIdx++;
    el.setAttribute('data-yuuev-ref', String(ref));

    const cx = Math.max(0, Math.min(100, ((rect.left + rect.width / 2) / vw) * 100));
    const cy = Math.max(0, Math.min(100, ((rect.top + rect.height / 2) / vh) * 100));

    items.push({
      ref,
      tag,
      type: inputType || role || tag,
      label: rawLabel.slice(0, 72),
      href: href.slice(0, 140),
      xPct: Number(cx.toFixed(1)),
      yPct: Number(cy.toFixed(1))
    });
  }

  const bodyText = ((document.body && document.body.innerText) || '')
    .replace(/\n{3,}/g, '\n\n')
    .replace(/[ \t]{2,}/g, ' ')
    .trim()
    .slice(0, 3200);

  const hasPasswordInput = Boolean(document.querySelector('input[type="password"]'));
  const hasCaptchaFrame = Array.from(document.querySelectorAll('iframe')).some((f) => {
    const src = (f.getAttribute('src') || '').toLowerCase();
    return src.includes('recaptcha') || src.includes('hcaptcha') || src.includes('turnstile') || src.includes('captcha');
  });

  const scrollHeight = Math.max(document.documentElement.scrollHeight || 0, document.body ? document.body.scrollHeight : 0, vh);
  const scrollPct = Math.min(100, Math.round(((window.scrollY + vh) / scrollHeight) * 100));

  return {
    url: window.location.href,
    title: document.title || '',
    elements: items,
    text: bodyText,
    scrollPct,
    hasPasswordInput,
    hasCaptchaFrame
  };
}
"""


@dataclass
class BrowserPageObservation:
    url: str
    title: str
    text_excerpt: str


@dataclass
class BrowserSessionOutcome:
    observations: list[BrowserPageObservation] = field(default_factory=list)
    visited_sources: list[dict[str, str]] = field(default_factory=list)
    final_notes: str = ""
    blocked_reason: str | None = None
    stopped: bool = False
    steps_taken: int = 0


def validate_public_url(raw_url: str) -> tuple[bool, str]:
    """Ensure the URL is a safe public http(s) address and block SSRF / local targets."""
    if not raw_url or not isinstance(raw_url, str):
        return False, "URL 不能为空"
    candidate = raw_url.strip()
    if not candidate:
        return False, "URL 不能为空"
    if "://" not in candidate:
        candidate = "https://" + candidate

    parsed = urlparse(candidate)
    scheme = (parsed.scheme or "").lower()
    if scheme not in ("http", "https"):
        return False, f"出于安全限制，浏览器仅允许访问 http/https 公网页面（已拦截 {scheme or 'unknown'}://）"

    hostname = (parsed.hostname or "").strip().lower().rstrip(".")
    if not hostname:
        return False, "无效的目标网址"

    if (
        hostname in _BLOCKED_HOSTNAMES
        or hostname.endswith(".localhost")
        or hostname.endswith(".local")
        or hostname.endswith(".internal")
    ):
        return False, f"出于安全防护，禁止浏览器访问本地或内网地址（{hostname}）"

    try:
        ip_obj = ipaddress.ip_address(hostname)
        if (
            ip_obj.is_private
            or ip_obj.is_loopback
            or ip_obj.is_link_local
            or ip_obj.is_multicast
            or ip_obj.is_reserved
            or ip_obj.is_unspecified
        ):
            return False, f"出于安全防护，禁止浏览器访问内网或保留 IP 地址（{hostname}）"
    except ValueError:
        # Domain name rather than IP literal
        if "." not in hostname:
            return False, f"出于安全防护，禁止访问无公网域名的主机（{hostname}）"

    return True, candidate


def extract_initial_url(user_text: str) -> str | None:
    match = _URL_RE.search(user_text or "")
    if not match:
        return None
    raw = match.group(0).rstrip(".,;:!?)]}")
    ok, normalized = validate_public_url(raw)
    return normalized if ok else None


def detect_blocked_page(snapshot: dict[str, Any]) -> str | None:
    """Detect CAPTCHA walls, payment gates, or login-only gates where the agent must stop."""
    url = str(snapshot.get("url") or "").lower()
    title = str(snapshot.get("title") or "").lower()
    text = str(snapshot.get("text") or "").lower()

    for marker in _SENSITIVE_URL_MARKERS:
        if marker in url:
            return "当前页面涉及支付或敏感交易确认，已按安全护栏自动暂停浏览器操作。"

    if snapshot.get("hasCaptchaFrame"):
        return "检测到页面存在人机验证（CAPTCHA），已按安全规则自动暂停，不进行绕过。"

    combined_head = f"{title}\n{text[:700]}"
    for kw in _CAPTCHA_KEYWORDS:
        if kw in combined_head:
            return "检测到页面触发安全验证/人机校验，已按安全规则自动暂停浏览器操作。"

    if snapshot.get("hasPasswordInput") and len(text.strip()) < 260:
        if any(k in url or k in title for k in ("login", "signin", "sign-in", "passport", "登录")):
            return "该页面要求登录账号才能继续查看，已自动暂停并在右侧展示当前页面状态。"

    return None


def parse_agent_action(raw_text: str) -> dict[str, Any]:
    """Parse structured JSON action from model output, tolerating <think> tags and code fences."""
    cleaned = _THINK_TAG_RE.sub("", raw_text or "").strip()
    fence = _CODE_FENCE_RE.search(cleaned)
    if fence:
        cleaned = fence.group(1).strip()

    parsed: dict[str, Any] | None = None
    try:
        obj = json.loads(cleaned)
        if isinstance(obj, dict):
            parsed = obj
    except ValueError:
        start = cleaned.find("{")
        end = cleaned.rfind("}")
        if start != -1 and end > start:
            try:
                obj = json.loads(cleaned[start : end + 1])
                if isinstance(obj, dict):
                    parsed = obj
            except ValueError:
                parsed = None

    if not parsed:
        return {
            "action": "finish",
            "thought": "已完成当前页面浏览，开始整理最终答复。",
            "notes": cleaned[:600],
        }

    action = str(parsed.get("action") or "finish").strip().lower()
    if action not in ("search", "open_url", "click", "type", "scroll", "back", "finish"):
        action = "finish"

    result: dict[str, Any] = {
        "action": action,
        "thought": str(parsed.get("thought") or "").strip()[:240],
        "url": str(parsed.get("url") or "").strip(),
        "query": str(parsed.get("query") or "").strip(),
        "text": str(parsed.get("text") or "").strip(),
        "direction": str(parsed.get("direction") or "down").strip().lower(),
        "press_enter": bool(parsed.get("press_enter", True)),
        "notes": str(parsed.get("notes") or "").strip()[:1200],
        "ref": None,
    }
    raw_ref = parsed.get("ref")
    if isinstance(raw_ref, int):
        result["ref"] = raw_ref
    elif isinstance(raw_ref, str) and raw_ref.strip().isdigit():
        result["ref"] = int(raw_ref.strip())
    return result


def _build_chat_url(base_url: str) -> str:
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


async def _decide_next_action(
    http_client: httpx.AsyncClient,
    direct_http_client: httpx.AsyncClient | None,
    request: ChatStreamRequest,
    user_goal: str,
    step: int,
    max_steps: int,
    snapshot: dict[str, Any],
    action_history: list[str],
    skill_guidance: str,
) -> dict[str, Any]:
    url = _build_chat_url(request.provider_cfg.base_url)
    headers = {
        "Authorization": f"Bearer {request.provider_cfg.api_key.strip()}",
        "Content-Type": "application/json",
    }

    elements = snapshot.get("elements") or []
    elem_lines = []
    for el in elements[:55]:
        href_part = f" ({el['href'][:60]})" if el.get("href") else ""
        elem_lines.append(f"[{el['ref']}] <{el['type']}> {el['label']}{href_part}")
    elem_block = "\n".join(elem_lines) if elem_lines else "（当前视口暂无可交互编号元素）"

    history_block = "\n".join(action_history[-8:]) if action_history else "（尚未执行动作）"

    sys_prompt = (
        "你是 YuuEv 浏览器自主操作代理（Browser Use Agent）。你正通过无头浏览器替用户执行多步网页搜索、阅读与资料核验。\n"
        "严格遵守以下规则：\n"
        "1. 每次只能输出一个合法 JSON 对象，禁止输出任何 JSON 以外的解释或 Markdown 代码块。\n"
        "2. 可选 action 仅限以下 7 种：\n"
        '   - {"action":"search","query":"关键词","thought":"原因"}  （使用必应中文直接搜索）\n'
        '   - {"action":"open_url","url":"https://...","thought":"原因"}  （直接打开公网网址）\n'
        '   - {"action":"click","ref":编号整数,"thought":"原因"}  （点击页面元素编号）\n'
        '   - {"action":"type","ref":编号整数,"text":"输入内容","press_enter":true,"thought":"原因"}  （向输入框输入并回车）\n'
        '   - {"action":"scroll","direction":"down"|"up","thought":"原因"}  （向下或向上翻页阅读）\n'
        '   - {"action":"back","thought":"原因"}  （返回上一页）\n'
        '   - {"action":"finish","notes":"整理好的关键事实、数据、答案要点与引用摘要","thought":"原因"}  （信息足够时立即结束）\n'
        "3. 高效原则：搜到高相关搜索结果后应优先点击权威原文页核实正文，不要在搜索列表页反复停滞；已拿到充分事实就立刻 finish，不必凑满步数。\n"
        "4. 安全护栏：严禁访问内网/本地地址；遇到验证码、登录墙、付费墙、在线考试/测验提交或不可逆表单提交时，立刻调用 finish 说明情况，绝不绕过或代为提交。\n"
        + (f"\n额外技能策略参考：\n{skill_guidance[:1200]}" if skill_guidance else "")
    )

    user_prompt = (
        f"用户任务目标：{user_goal[:1200]}\n"
        f"当前进度：第 {step} / {max_steps} 步\n"
        f"当前页面 URL：{snapshot.get('url', '')}\n"
        f"当前页面标题：{snapshot.get('title', '')}\n"
        f"页面滚动进度：{snapshot.get('scrollPct', 0)}%\n\n"
        f"已执行操作轨迹：\n{history_block}\n\n"
        f"当前视口可交互元素列表：\n{elem_block}\n\n"
        f"当前页面正文摘录：\n{str(snapshot.get('text') or '')[:2600]}\n\n"
        "请输出下一步动作的严格 JSON："
    )

    body: dict[str, Any] = {
        "model": request.model_id,
        "messages": [
            {"role": "system", "content": sys_prompt},
            {"role": "user", "content": user_prompt},
        ],
        "stream": False,
        "temperature": 0.1,
        "max_tokens": 750,
    }
    # On Zhipu BigModel reasoning-hybrid models, disable slow CoT inside the per-step planner for crisp latency
    if "bigmodel.cn" in url.lower():
        body["thinking"] = {"type": "disabled"}

    for client in _ordered_clients(url, http_client, direct_http_client):
        try:
            resp = await client.post(
                url,
                headers=headers,
                json=body,
                timeout=httpx.Timeout(connect=10.0, read=28.0, write=15.0, pool=10.0),
            )
            if resp.status_code in (400, 422) and "thinking" in body:
                retry_body = dict(body)
                retry_body.pop("thinking", None)
                resp = await client.post(
                    url,
                    headers=headers,
                    json=retry_body,
                    timeout=httpx.Timeout(connect=10.0, read=28.0, write=15.0, pool=10.0),
                )
            if resp.status_code != 200:
                continue
            data = resp.json()
            choices = data.get("choices") or []
            if not choices:
                continue
            content = (choices[0].get("message") or {}).get("content")
            if isinstance(content, str) and content.strip():
                return parse_agent_action(content)
        except Exception:
            continue

    return {
        "action": "finish",
        "thought": "决策调用超时，直接基于已获取的页面内容整理回答。",
        "notes": str(snapshot.get("text") or "")[:900],
    }


async def _launch_headless_browser(playwright_obj: Any) -> Any:
    launch_args = [
        "--disable-blink-features=AutomationControlled",
        "--no-first-run",
        "--no-default-browser-check",
    ]
    last_err: Exception | None = None
    for channel in ("chrome", "msedge", None):
        try:
            kwargs: dict[str, Any] = {"headless": True, "args": launch_args}
            if channel:
                kwargs["channel"] = channel
            return await playwright_obj.chromium.launch(**kwargs)
        except Exception as exc:
            last_err = exc
            continue
    raise RuntimeError(f"无法启动无头浏览器（Chrome/Edge/Chromium 均不可用）：{last_err}")


async def _capture_screenshot_data_url(page: Any) -> str:
    try:
        raw = await page.screenshot(type="jpeg", quality=62, timeout=8000)
        return "data:image/jpeg;base64," + base64.b64encode(raw).decode("ascii")
    except Exception:
        return ""


async def _extract_page_snapshot(page: Any) -> dict[str, Any]:
    try:
        snap = await page.evaluate(_EXTRACT_DOM_JS)
        if isinstance(snap, dict):
            return snap
    except Exception:
        pass
    try:
        title = await page.title()
    except Exception:
        title = ""
    return {
        "url": getattr(page, "url", "") or "",
        "title": title,
        "elements": [],
        "text": "",
        "scrollPct": 0,
        "hasPasswordInput": False,
        "hasCaptchaFrame": False,
    }


async def _goto_safe(page: Any, target_url: str) -> tuple[bool, str]:
    ok, normalized = validate_public_url(target_url)
    if not ok:
        return False, normalized
    try:
        await page.goto(normalized, wait_until="domcontentloaded", timeout=18000)
        try:
            await page.wait_for_load_state("networkidle", timeout=3000)
        except Exception:
            pass
        # Verify post-redirect URL is still public
        final_ok, final_msg = validate_public_url(page.url)
        if not final_ok:
            await page.goto("about:blank")
            return False, final_msg
        return True, page.url
    except Exception as exc:
        return False, f"打开页面超时或失败：{str(exc)[:120]}"


def _find_element_meta(snapshot: dict[str, Any], ref: int | None) -> dict[str, Any] | None:
    if ref is None:
        return None
    for el in snapshot.get("elements") or []:
        if el.get("ref") == ref:
            return el
    return None


def _record_observation(
    outcome: BrowserSessionOutcome,
    seen_urls: set[str],
    snapshot: dict[str, Any],
) -> None:
    url = str(snapshot.get("url") or "").strip()
    title = str(snapshot.get("title") or "").strip() or url
    text = str(snapshot.get("text") or "").strip()
    if not url or url.startswith("about:"):
        return
    if url not in seen_urls:
        seen_urls.add(url)
        # Skip raw Bing home page from citations unless it's a search results page or real target
        if url.rstrip("/") != BING_CN_HOME.rstrip("/"):
            outcome.visited_sources.append({"label": title[:80], "url": url})
    if text:
        # Update or append page observation (cap at 6 distinct pages)
        for existing in outcome.observations:
            if existing.url == url:
                if len(text) > len(existing.text_excerpt):
                    existing.text_excerpt = text[:2600]
                return
        if len(outcome.observations) < 6:
            outcome.observations.append(
                BrowserPageObservation(url=url, title=title[:100], text_excerpt=text[:2600])
            )


def _format_browser_prompt_context(outcome: BrowserSessionOutcome) -> str:
    blocks: list[str] = []
    if outcome.blocked_reason:
        blocks.append(f"【浏览器安全暂停说明】{outcome.blocked_reason}")
    if outcome.final_notes:
        blocks.append(f"【浏览器代理整理笔记】\n{outcome.final_notes}")
    for idx, obs in enumerate(outcome.observations, start=1):
        blocks.append(f"[浏览页面 {idx}] {obs.title}\nURL: {obs.url}\n正文摘录：\n{obs.text_excerpt}")
    if not blocks:
        return ""
    return (
        "以下是 YuuEv 浏览器自主代理（无头 Chrome）刚刚实时打开并读取到的真实网页内容，"
        "请严格基于这些真实浏览结果回答用户，可清晰组织结论、步骤、对比或要点，并标注来源链接：\n\n"
        + "\n\n---\n\n".join(blocks)[:12000]
    )


async def run_browser_use_session(
    http_client: httpx.AsyncClient,
    direct_http_client: httpx.AsyncClient | None,
    request: ChatStreamRequest,
    user_goal: str,
    cancel_event: asyncio.Event,
    active_skills: list[SkillInput] | None = None,
) -> tuple[list[tuple[str, Any]], BrowserSessionOutcome]:
    """Deprecated batch helper; use stream_browser_use_session for live SSE frames."""
    events: list[tuple[str, Any]] = []
    outcome = BrowserSessionOutcome()
    async for ev_type, payload in stream_browser_use_session(
        http_client=http_client,
        direct_http_client=direct_http_client,
        request=request,
        user_goal=user_goal,
        cancel_event=cancel_event,
        active_skills=active_skills,
        outcome=outcome,
    ):
        events.append((ev_type, payload))
    return events, outcome


async def stream_browser_use_session(
    http_client: httpx.AsyncClient,
    direct_http_client: httpx.AsyncClient | None,
    request: ChatStreamRequest,
    user_goal: str,
    cancel_event: asyncio.Event,
    active_skills: list[SkillInput] | None = None,
    outcome: BrowserSessionOutcome | None = None,
):
    """Async generator yielding ('status'|'browser_frame'|'sources', payload) live during headless browsing."""
    if outcome is None:
        outcome = BrowserSessionOutcome()

    max_steps = max(1, min(DEFAULT_BROWSER_MAX_STEPS, request.browser_max_steps or DEFAULT_BROWSER_MAX_STEPS))
    skill_guidance = "\n".join(
        sk.markdown for sk in (active_skills or []) if sk.markdown and "browser" in (sk.code or "").lower()
    )

    try:
        from playwright.async_api import async_playwright
    except Exception:
        yield (
            "browser_frame",
            {
                "requestId": request.request_id,
                "step": 0,
                "maxSteps": max_steps,
                "url": "",
                "title": "浏览器引擎未安装",
                "action": "error",
                "actionText": "Python 环境未安装 playwright，请先安装依赖",
                "thought": "",
                "screenshot": "",
                "status": "error",
            },
        )
        return

    yield (
        "status",
        {
            "requestId": request.request_id,
            "stage": "browser_launching",
            "text": "正在启动无头浏览器准备执行网页操作...",
        },
    )

    browser = None
    seen_urls: set[str] = set()
    action_history: list[str] = []
    consecutive_errors = 0

    try:
        async with async_playwright() as pw:
            browser = await _launch_headless_browser(pw)
            context = await browser.new_context(
                viewport={"width": VIEWPORT_WIDTH, "height": VIEWPORT_HEIGHT},
                locale="zh-CN",
                timezone_id="Asia/Shanghai",
                user_agent=(
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                    "AppleWebKit/537.36 (KHTML, like Gecko) "
                    "Chrome/131.0.0.0 Safari/537.36"
                ),
            )

            # Intercept any sub-request attempting SSRF to private/local hosts
            async def _guard_route(route: Any) -> None:
                req_url = route.request.url
                if req_url.startswith(("data:", "blob:", "about:")):
                    await route.continue_()
                    return
                ok, _ = validate_public_url(req_url)
                if not ok:
                    await route.abort()
                    return
                await route.continue_()

            await context.route("**/*", _guard_route)

            active_page_holder: list[Any] = [await context.new_page()]

            def _on_new_page(new_page: Any) -> None:
                active_page_holder[0] = new_page

            context.on("page", _on_new_page)

            # Step 1: Bootstrap either direct user URL or Bing CN search directly
            initial_url = extract_initial_url(user_goal)
            if initial_url:
                start_url = initial_url
                init_action = "open_url"
                init_text = f"打开目标网址：{initial_url}"
                init_thought = "用户指令包含明确网址，先直接打开该页面查看内容。"
            else:
                compact_query = re.sub(r"\s+", " ", user_goal).strip()[:90]
                start_url = BING_CN_SEARCH.format(query=quote_plus(compact_query))
                init_action = "search"
                init_text = f"在必应中文搜索：{compact_query}"
                init_thought = "先通过必应中文检索相关网页与权威来源。"

            if cancel_event.is_set():
                outcome.stopped = True
                return

            yield (
                "status",
                {
                    "requestId": request.request_id,
                    "stage": "browser_step",
                    "text": f"浏览器步骤 1/{max_steps}：{init_text}",
                },
            )

            ok, goto_info = await _goto_safe(active_page_holder[0], start_url)
            if not ok:
                # Fallback to Bing CN home if initial URL failed
                await _goto_safe(active_page_holder[0], BING_CN_HOME)
                action_history.append(f"Step 1: {init_text}（失败：{goto_info}）")
            else:
                action_history.append(f"Step 1: {init_text}")

            page = active_page_holder[0]
            snapshot = await _extract_page_snapshot(page)
            _record_observation(outcome, seen_urls, snapshot)
            shot = await _capture_screenshot_data_url(page)
            outcome.steps_taken = 1

            blocked = detect_blocked_page(snapshot)
            if blocked:
                outcome.blocked_reason = blocked
                yield (
                    "browser_frame",
                    {
                        "requestId": request.request_id,
                        "step": 1,
                        "maxSteps": max_steps,
                        "url": snapshot.get("url", ""),
                        "title": snapshot.get("title", ""),
                        "action": init_action,
                        "actionText": blocked,
                        "thought": init_thought,
                        "screenshot": shot,
                        "status": "blocked",
                    },
                )
                return

            yield (
                "browser_frame",
                {
                    "requestId": request.request_id,
                    "step": 1,
                    "maxSteps": max_steps,
                    "url": snapshot.get("url", ""),
                    "title": snapshot.get("title", ""),
                    "action": init_action,
                    "actionText": init_text,
                    "thought": init_thought,
                    "screenshot": shot,
                    "status": "running",
                },
            )

            # Steps 2..max_steps ReAct navigation loop
            for step in range(2, max_steps + 1):
                if cancel_event.is_set():
                    outcome.stopped = True
                    yield (
                        "browser_frame",
                        {
                            "requestId": request.request_id,
                            "step": outcome.steps_taken,
                            "maxSteps": max_steps,
                            "url": snapshot.get("url", ""),
                            "title": snapshot.get("title", ""),
                            "action": "stopped",
                            "actionText": "已按用户指令停止浏览器操作",
                            "thought": "",
                            "screenshot": shot,
                            "status": "stopped",
                        },
                    )
                    return

                page = active_page_holder[0]
                decision = await _decide_next_action(
                    http_client=http_client,
                    direct_http_client=direct_http_client,
                    request=request,
                    user_goal=user_goal,
                    step=step,
                    max_steps=max_steps,
                    snapshot=snapshot,
                    action_history=action_history,
                    skill_guidance=skill_guidance,
                )

                if cancel_event.is_set():
                    outcome.stopped = True
                    return

                act = decision["action"]
                thought = decision.get("thought") or ""

                if act == "finish":
                    outcome.final_notes = decision.get("notes") or outcome.final_notes
                    yield (
                        "browser_frame",
                        {
                            "requestId": request.request_id,
                            "step": outcome.steps_taken,
                            "maxSteps": max_steps,
                            "url": snapshot.get("url", ""),
                            "title": snapshot.get("title", ""),
                            "action": "finish",
                            "actionText": "已完成网页浏览与信息核验，正在整理最终回复",
                            "thought": thought,
                            "screenshot": shot,
                            "status": "done",
                        },
                    )
                    break

                highlight: dict[str, Any] | None = None
                action_text = ""
                step_error: str | None = None

                if act == "search":
                    q = (decision.get("query") or "").strip()[:120]
                    if not q:
                        step_error = "搜索关键词为空"
                    else:
                        action_text = f"在必应中文搜索：{q}"
                        yield (
                            "status",
                            {
                                "requestId": request.request_id,
                                "stage": "browser_step",
                                "text": f"浏览器步骤 {step}/{max_steps}：{action_text}",
                            },
                        )
                        ok_go, info_go = await _goto_safe(page, BING_CN_SEARCH.format(query=quote_plus(q)))
                        if not ok_go:
                            step_error = info_go

                elif act == "open_url":
                    target_u = (decision.get("url") or "").strip()
                    action_text = f"打开网页：{target_u[:80]}"
                    yield (
                        "status",
                        {
                            "requestId": request.request_id,
                            "stage": "browser_step",
                            "text": f"浏览器步骤 {step}/{max_steps}：{action_text}",
                        },
                    )
                    ok_go, info_go = await _goto_safe(page, target_u)
                    if not ok_go:
                        step_error = info_go

                elif act == "click":
                    ref = decision.get("ref")
                    meta = _find_element_meta(snapshot, ref)
                    label = (meta.get("label") if meta else "") or f"元素 #{ref}"
                    action_text = f"点击 [{ref}] {label[:45]}"
                    if meta:
                        highlight = {
                            "xPct": meta.get("xPct", 50),
                            "yPct": meta.get("yPct", 50),
                            "label": f"[{ref}]",
                        }
                    yield (
                        "status",
                        {
                            "requestId": request.request_id,
                            "stage": "browser_step",
                            "text": f"浏览器步骤 {step}/{max_steps}：{action_text}",
                        },
                    )
                    if ref is None:
                        step_error = "未提供有效的元素编号 ref"
                    else:
                        try:
                            loc = page.locator(f'[data-yuuev-ref="{ref}"]').first
                            await loc.scroll_into_view_if_needed(timeout=4000)
                            # Strip target=_blank to keep navigation cleanly in-tab where possible
                            try:
                                await loc.evaluate("el => { if (el.target === '_blank') el.removeAttribute('target'); }")
                            except Exception:
                                pass
                            await loc.click(timeout=7000)
                            await asyncio.sleep(1.1)
                            try:
                                await active_page_holder[0].wait_for_load_state("domcontentloaded", timeout=6000)
                            except Exception:
                                pass
                        except Exception as exc:
                            step_error = f"点击元素 [{ref}] 失败：{str(exc)[:90]}"

                elif act == "type":
                    ref = decision.get("ref")
                    text_val = decision.get("text") or ""
                    press_enter = bool(decision.get("press_enter", True))
                    meta = _find_element_meta(snapshot, ref)
                    label = (meta.get("label") if meta else "") or f"输入框 #{ref}"
                    action_text = f"在 [{ref}] {label[:28]} 输入：{text_val[:40]}"
                    if meta:
                        highlight = {
                            "xPct": meta.get("xPct", 50),
                            "yPct": meta.get("yPct", 50),
                            "label": f"[{ref}]",
                        }
                    yield (
                        "status",
                        {
                            "requestId": request.request_id,
                            "stage": "browser_step",
                            "text": f"浏览器步骤 {step}/{max_steps}：{action_text}",
                        },
                    )
                    if ref is None:
                        step_error = "未提供有效的输入框编号 ref"
                    else:
                        try:
                            loc = page.locator(f'[data-yuuev-ref="{ref}"]').first
                            await loc.scroll_into_view_if_needed(timeout=4000)
                            await loc.click(timeout=5000)
                            await loc.fill(text_val, timeout=6000)
                            if press_enter:
                                await loc.press("Enter")
                                await asyncio.sleep(1.2)
                                try:
                                    await active_page_holder[0].wait_for_load_state("domcontentloaded", timeout=6000)
                                except Exception:
                                    pass
                        except Exception as exc:
                            step_error = f"向元素 [{ref}] 输入失败：{str(exc)[:90]}"

                elif act == "scroll":
                    direction = "up" if decision.get("direction") == "up" else "down"
                    action_text = "向上滚动浏览页面" if direction == "up" else "向下滚动查看更多内容"
                    yield (
                        "status",
                        {
                            "requestId": request.request_id,
                            "stage": "browser_step",
                            "text": f"浏览器步骤 {step}/{max_steps}：{action_text}",
                        },
                    )
                    try:
                        delta = -560 if direction == "up" else 560
                        await page.mouse.wheel(0, delta)
                        await asyncio.sleep(0.75)
                    except Exception as exc:
                        step_error = f"滚动页面失败：{str(exc)[:80]}"

                elif act == "back":
                    action_text = "返回上一页"
                    yield (
                        "status",
                        {
                            "requestId": request.request_id,
                            "stage": "browser_step",
                            "text": f"浏览器步骤 {step}/{max_steps}：{action_text}",
                        },
                    )
                    try:
                        await page.go_back(wait_until="domcontentloaded", timeout=10000)
                        await asyncio.sleep(0.8)
                    except Exception as exc:
                        step_error = f"返回上一页失败：{str(exc)[:80]}"

                page = active_page_holder[0]
                # Enforce SSRF check even after link clicks / JS redirects
                curr_ok, curr_msg = validate_public_url(page.url)
                if page.url and not page.url.startswith("about:") and not curr_ok:
                    await page.goto("about:blank")
                    step_error = curr_msg

                if step_error:
                    consecutive_errors += 1
                    action_history.append(f"Step {step}: {action_text or act}（失败：{step_error}）")
                else:
                    consecutive_errors = 0
                    action_history.append(f"Step {step}: {action_text}")

                snapshot = await _extract_page_snapshot(page)
                _record_observation(outcome, seen_urls, snapshot)
                shot = await _capture_screenshot_data_url(page)
                outcome.steps_taken = step

                blocked = detect_blocked_page(snapshot)
                if blocked:
                    outcome.blocked_reason = blocked
                    yield (
                        "browser_frame",
                        {
                            "requestId": request.request_id,
                            "step": step,
                            "maxSteps": max_steps,
                            "url": snapshot.get("url", ""),
                            "title": snapshot.get("title", ""),
                            "action": act,
                            "actionText": blocked,
                            "thought": thought,
                            "highlight": highlight,
                            "screenshot": shot,
                            "status": "blocked",
                        },
                    )
                    break

                is_last = step >= max_steps or consecutive_errors >= 3
                frame_status = "done" if is_last else "running"
                yield (
                    "browser_frame",
                    {
                        "requestId": request.request_id,
                        "step": step,
                        "maxSteps": max_steps,
                        "url": snapshot.get("url", ""),
                        "title": snapshot.get("title", ""),
                        "action": act,
                        "actionText": f"{action_text}（{step_error}）" if step_error else action_text,
                        "thought": thought,
                        "highlight": highlight,
                        "screenshot": shot,
                        "status": frame_status,
                    },
                )

                if is_last:
                    break

            if outcome.visited_sources:
                yield ("sources", outcome.visited_sources[:8])

    except Exception as exc:
        yield (
            "browser_frame",
            {
                "requestId": request.request_id,
                "step": outcome.steps_taken,
                "maxSteps": max_steps,
                "url": "",
                "title": "浏览器执行异常",
                "action": "error",
                "actionText": f"无头浏览器执行遇到异常：{str(exc)[:140]}",
                "thought": "",
                "screenshot": "",
                "status": "error",
            },
        )
    finally:
        if browser is not None:
            try:
                await browser.close()
            except Exception:
                pass
