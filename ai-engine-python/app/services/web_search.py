import html
import re
import time
from collections import OrderedDict
from dataclasses import dataclass
from urllib.parse import quote_plus

import httpx


@dataclass
class WebSnippet:
    title: str
    snippet: str
    url: str
    source: str


_TAG_RE = re.compile(r"<[^>]+>")
_WS_RE = re.compile(r"\s+")
_BING_ITEM_RE = re.compile(
    r'<li[^>]*class="b_algo"[^>]*>.*?<h2[^>]*><a[^>]*href="([^"]+)"[^>]*>(.*?)</a></h2>.*?(?:<p[^>]*>(.*?)</p>|<div[^>]*class="b_caption"[^>]*>(.*?)</div>)',
    re.DOTALL | re.IGNORECASE,
)

_CACHE_TTL_SECONDS = 6 * 3600
_CACHE_MAX_SIZE = 500
_SNIPPET_CACHE: OrderedDict[tuple[str, str, str], tuple[float, list[WebSnippet]]] = OrderedDict()


def clear_reputation_cache() -> None:
    _SNIPPET_CACHE.clear()


def _clean_html(raw: str) -> str:
    text = _TAG_RE.sub(" ", raw or "")
    text = html.unescape(text)
    return _WS_RE.sub(" ", text).strip()


async def search_place_reputation(
    http_client: httpx.AsyncClient,
    city_name: str,
    place_name: str,
    place_type: str,
    direct_http_client: httpx.AsyncClient | None = None,
    max_results: int = 4,
    force_refresh: bool = False,
) -> list[WebSnippet]:
    """Best-effort free multi-source reputation lookup (strict 2s timeout + 6h memory cache, never raises)."""
    cache_key = (city_name.strip(), place_name.strip(), place_type.strip().upper())
    now = time.monotonic()
    if not force_refresh and cache_key in _SNIPPET_CACHE:
        cached_at, cached_items = _SNIPPET_CACHE[cache_key]
        if now - cached_at < _CACHE_TTL_SECONDS:
            _SNIPPET_CACHE.move_to_end(cache_key)
            return list(cached_items[:max_results])
        _SNIPPET_CACHE.pop(cache_key, None)

    intent = "必点 推荐 避坑 排队" if place_type == "FOOD" else "攻略 必看 避坑 预约 闭馆"
    query = f"{city_name} {place_name} {intent}".strip()
    url = f"https://cn.bing.com/search?q={quote_plus(query)}&mkt=zh-CN&setlang=zh-Hans"
    headers = {
        "User-Agent": (
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        ),
        "Accept-Language": "zh-CN,zh;q=0.9",
    }

    client = direct_http_client or http_client
    try:
        resp = await client.get(url, headers=headers, timeout=2.0)
        if resp.status_code != 200 or not resp.text:
            return []
        snippets: list[WebSnippet] = []
        seen_urls: set[str] = set()
        for match in _BING_ITEM_RE.finditer(resp.text):
            href = html.unescape(match.group(1)).strip()
            title = _clean_html(match.group(2))
            desc = _clean_html(match.group(3) or match.group(4) or "")
            if not href.startswith("http") or href in seen_urls or not title:
                continue
            seen_urls.add(href)
            snippets.append(
                WebSnippet(
                    title=title[:80],
                    snippet=desc[:220],
                    url=href,
                    source="网络公开口碑",
                )
            )
            if len(snippets) >= max_results:
                break
        if snippets:
            _SNIPPET_CACHE[cache_key] = (now, snippets)
            _SNIPPET_CACHE.move_to_end(cache_key)
            while len(_SNIPPET_CACHE) > _CACHE_MAX_SIZE:
                _SNIPPET_CACHE.popitem(last=False)
        return snippets
    except Exception:
        return []
