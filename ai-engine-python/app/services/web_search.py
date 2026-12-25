import asyncio
import html
import re
import time
import xml.etree.ElementTree as ET
from collections import OrderedDict
from dataclasses import dataclass
from urllib.parse import quote, quote_plus

import httpx

from app.core.config import get_settings


@dataclass
class WebSnippet:
    title: str
    snippet: str
    url: str
    source: str


_TAG_RE = re.compile(r"<[^>]+>")
_WS_RE = re.compile(r"\s+")
_ARTICLE_RE = re.compile(r'<article[^>]*class="Box-row"[^>]*>(.*?)</article>', re.DOTALL | re.IGNORECASE)
_REPO_H2_RE = re.compile(r"<h2[^>]*>.*?href=\"/([^\"]+)\".*?</h2>(.*)", re.DOTALL | re.IGNORECASE)
_P_TAG_RE = re.compile(r"<p[^>]*>(.*?)</p>", re.DOTALL | re.IGNORECASE)
_LANG_RE = re.compile(r'itemprop="programmingLanguage"[^>]*>(.*?)</span>', re.DOTALL | re.IGNORECASE)
_STARS_TOTAL_RE = re.compile(r'href="/[^"]+/stargazers"[^>]*>(.*?)</a>', re.DOTALL | re.IGNORECASE)
_STARS_PERIOD_RE = re.compile(r"([0-9,]+\s+stars\s+(?:today|this week|this month))", re.IGNORECASE)

_GITHUB_KEYWORDS = ("github", "开源项目", "开源仓库", "trending", "star", "仓库", "热榜", "开源榜")
_TRENDING_KEYWORDS = ("热", "榜", "趋势", "流行", "火", "top", "trending", "前十", "前10", "排行", "本周", "这周", "今日", "今天", "本月", "最近")
_TECH_KEYWORDS = ("ai", "llm", "agent", "python", "java", "vue", "react", "rust", "docker", "linux", "mcp", "openai", "deepseek", "claude", "gemini", "开源", "框架", "模型", "代码", "编程", "算法", "芯片", "技术")
_POISON_MARKERS = ("汉语文字", "汉典", "字笔画", "笔顺", "笔画", "汉语国学", "coupang")

_CACHE_TTL_SECONDS = 6 * 3600
_GENERAL_CACHE_TTL_SECONDS = 10 * 60
_CACHE_MAX_SIZE = 500
_SNIPPET_CACHE: OrderedDict[tuple[str, str, str], tuple[float, list[WebSnippet]]] = OrderedDict()
_GENERAL_CACHE: OrderedDict[tuple[str, int], tuple[float, list[WebSnippet]]] = OrderedDict()

_BROWSER_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
)
_BOT_UA = "YuuEvBot/1.0 (https://github.com/yuan321-world/YuuEv-Agent)"


def clear_reputation_cache() -> None:
    _SNIPPET_CACHE.clear()
    _GENERAL_CACHE.clear()


def _clean_html(raw: str) -> str:
    text = _TAG_RE.sub(" ", raw or "")
    text = html.unescape(text)
    return _WS_RE.sub(" ", text).strip()


def _is_poisoned(title: str, url: str) -> bool:
    combined = f"{title} {url}".lower()
    return any(marker in combined for marker in _POISON_MARKERS)


def _extract_query_terms(query: str) -> list[str]:
    lower = query.lower()
    en_words = re.findall(r"[a-z0-9][a-z0-9_.-]{1,}", lower)
    cn_chunks = re.findall(r"[\u4e00-\u9fff]{2,}", query)
    stop_cn = {"这周", "本周", "今天", "今日", "最近", "最新", "什么", "哪些", "怎么", "如何", "前十", "一下", "帮我", "请问", "项目", "问题"}
    terms: list[str] = []
    for w in en_words:
        if w not in terms:
            terms.append(w)
    for chunk in cn_chunks:
        if chunk in stop_cn:
            continue
        if len(chunk) <= 4:
            terms.append(chunk)
        else:
            # Split long Chinese phrase into informative 2-char windows
            for i in range(0, len(chunk) - 1, 2):
                piece = chunk[i : i + 2]
                if piece not in stop_cn and piece not in terms:
                    terms.append(piece)
    return terms


def _is_relevant_snippet(query: str, title: str, snippet: str, url: str) -> bool:
    if not title or _is_poisoned(title, url):
        return False
    terms = _extract_query_terms(query)
    if not terms:
        return True
    haystack = f"{title} {snippet}".lower()
    return any(term.lower() in haystack for term in terms)


def _is_github_query(query: str) -> bool:
    lower = query.lower()
    return any(k in lower for k in _GITHUB_KEYWORDS)


def _is_trending_intent(query: str) -> bool:
    lower = query.lower()
    return any(k in lower for k in _TRENDING_KEYWORDS)


def _is_tech_query(query: str) -> bool:
    lower = query.lower()
    return any(k in lower for k in _TECH_KEYWORDS)


def _detect_github_since(query: str) -> str:
    lower = query.lower()
    if any(k in lower for k in ("今天", "今日", "当天", "daily", "today")):
        return "daily"
    if any(k in lower for k in ("本月", "这个月", "近一个月", "monthly", "month")):
        return "monthly"
    return "weekly"


def _parse_github_trending_html(raw_html: str, since: str, max_results: int) -> list[WebSnippet]:
    since_label = {"daily": "今日", "weekly": "本周", "monthly": "本月"}.get(since, "本周")
    snippets: list[WebSnippet] = []
    seen: set[str] = set()
    for match in _ARTICLE_RE.finditer(raw_html):
        article = match.group(1)
        m_h2 = _REPO_H2_RE.search(article)
        if not m_h2:
            continue
        repo_path = m_h2.group(1).strip().strip("/")
        after_h2 = m_h2.group(2)
        if not repo_path or "/" not in repo_path or repo_path in seen:
            continue
        seen.add(repo_path)

        m_desc = _P_TAG_RE.search(after_h2)
        desc = _clean_html(m_desc.group(1)) if m_desc else ""
        m_lang = _LANG_RE.search(after_h2)
        lang = _clean_html(m_lang.group(1)) if m_lang else ""
        m_total = _STARS_TOTAL_RE.search(after_h2)
        total_stars = _clean_html(m_total.group(1)) if m_total else ""
        m_period = _STARS_PERIOD_RE.search(after_h2)
        period_stars = _clean_html(m_period.group(1)) if m_period else ""

        meta_parts = []
        if lang:
            meta_parts.append(f"语言: {lang}")
        if total_stars:
            meta_parts.append(f"总星标: {total_stars}")
        if period_stars:
            meta_parts.append(f"新增: {period_stars}")
        meta = " | ".join(meta_parts)
        summary = f"{meta}。{desc}" if meta and desc else (desc or meta or f"GitHub {since_label}热门趋势仓库")

        snippets.append(
            WebSnippet(
                title=f"{repo_path}（GitHub {since_label}热榜）",
                snippet=summary[:300],
                url=f"https://github.com/{repo_path}",
                source=f"GitHub Trending ({since_label})",
            )
        )
        if len(snippets) >= max_results:
            break
    return snippets


def _parse_google_news_rss(raw_xml: str, query: str, max_results: int, strict_relevance: bool = True) -> list[WebSnippet]:
    snippets: list[WebSnippet] = []
    seen_urls: set[str] = set()
    try:
        root = ET.fromstring(raw_xml)
    except ET.ParseError:
        return []

    for item in root.findall(".//item"):
        title = _clean_html(item.findtext("title") or "")
        link = (item.findtext("link") or "").strip()
        pub_date = (item.findtext("pubDate") or "").strip()
        source_el = item.find("source")
        source_name = _clean_html(source_el.text or "") if source_el is not None and source_el.text else "Google News"
        desc = _clean_html(item.findtext("description") or "")
        if not title or not link.startswith("http") or link in seen_urls:
            continue
        if strict_relevance and not _is_relevant_snippet(query, title, desc, link):
            continue
        seen_urls.add(link)
        date_prefix = f"[{pub_date[:16]}] " if pub_date else ""
        summary = f"{date_prefix}{desc}" if desc else f"{date_prefix}{title}"
        snippets.append(
            WebSnippet(
                title=title[:96],
                snippet=summary[:280],
                url=link,
                source=source_name,
            )
        )
        if len(snippets) >= max_results:
            break
    return snippets


def _unique_clients(
    first: httpx.AsyncClient | None,
    second: httpx.AsyncClient | None,
) -> list[httpx.AsyncClient]:
    out: list[httpx.AsyncClient] = []
    for c in (first, second):
        if c is not None and c not in out:
            out.append(c)
    return out


async def _search_tavily(
    http_client: httpx.AsyncClient,
    api_key: str,
    query: str,
    max_results: int,
    direct_http_client: httpx.AsyncClient | None = None,
) -> list[WebSnippet]:
    clients = _unique_clients(http_client, direct_http_client)
    for client in clients:
        try:
            resp = await client.post(
                "https://api.tavily.com/search",
                json={
                    "api_key": api_key,
                    "query": query,
                    "search_depth": "basic",
                    "max_results": max_results,
                },
                timeout=6.0,
            )
            if resp.status_code != 200:
                continue
            data = resp.json()
            results = data.get("results") or []
            snippets: list[WebSnippet] = []
            for item in results:
                if not isinstance(item, dict):
                    continue
                title = str(item.get("title") or "").strip()
                url = str(item.get("url") or "").strip()
                content = _WS_RE.sub(" ", str(item.get("content") or "")).strip()
                if title and url.startswith("http"):
                    snippets.append(
                        WebSnippet(
                            title=title[:96],
                            snippet=content[:320],
                            url=url,
                            source="Tavily 实时检索",
                        )
                    )
            if snippets:
                return snippets[:max_results]
        except Exception:
            continue
    return []


async def _search_bocha(
    http_client: httpx.AsyncClient,
    api_key: str,
    query: str,
    max_results: int,
    direct_http_client: httpx.AsyncClient | None = None,
) -> list[WebSnippet]:
    clients = _unique_clients(direct_http_client, http_client)
    for client in clients:
        try:
            resp = await client.post(
                "https://api.bochaai.com/v1/web-search",
                headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"},
                json={"query": query, "summary": True, "count": max_results},
                timeout=6.0,
            )
            if resp.status_code != 200:
                continue
            payload = resp.json()
            web_pages = ((payload.get("data") or {}).get("webPages") or {}).get("value") or []
            snippets: list[WebSnippet] = []
            for item in web_pages:
                if not isinstance(item, dict):
                    continue
                title = str(item.get("name") or "").strip()
                url = str(item.get("url") or "").strip()
                desc = _WS_RE.sub(" ", str(item.get("summary") or item.get("snippet") or "")).strip()
                if title and url.startswith("http"):
                    snippets.append(
                        WebSnippet(
                            title=title[:96],
                            snippet=desc[:320],
                            url=url,
                            source="博查实时检索",
                        )
                    )
            if snippets:
                return snippets[:max_results]
        except Exception:
            continue
    return []


async def _search_github(
    http_client: httpx.AsyncClient,
    query: str,
    max_results: int,
    direct_http_client: httpx.AsyncClient | None = None,
) -> list[WebSnippet]:
    clients = _unique_clients(http_client, direct_http_client)

    # 1. If asking for trending/hot/top/weekly/daily rankings -> official GitHub Trending page
    if _is_trending_intent(query):
        since = _detect_github_since(query)
        trending_url = f"https://github.com/trending?since={since}"
        for client in clients:
            try:
                resp = await client.get(
                    trending_url,
                    headers={"User-Agent": _BROWSER_UA, "Accept": "text/html"},
                    timeout=7.0,
                )
                if resp.status_code == 200 and resp.text:
                    parsed = _parse_github_trending_html(resp.text, since, max_results)
                    if parsed:
                        return parsed
            except Exception:
                continue

    # 2. Topic-specific GitHub repository search via official GitHub REST API
    cleaned_q = re.sub(r"(?:github|开源项目|开源仓库|热榜|排行榜|推荐|有哪些|前十|前10|热门)", " ", query, flags=re.I)
    cleaned_q = _WS_RE.sub(" ", cleaned_q).strip() or "stars:>1000"
    for client in clients:
        try:
            resp = await client.get(
                "https://api.github.com/search/repositories",
                params={"q": cleaned_q, "sort": "stars", "order": "desc", "per_page": min(10, max_results)},
                headers={"Accept": "application/vnd.github+json", "User-Agent": _BOT_UA},
                timeout=6.0,
            )
            if resp.status_code != 200:
                continue
            items = resp.json().get("items") or []
            snippets: list[WebSnippet] = []
            for repo in items:
                if not isinstance(repo, dict):
                    continue
                full_name = str(repo.get("full_name") or "")
                html_url = str(repo.get("html_url") or "")
                stars = repo.get("stargazers_count", 0)
                lang = repo.get("language") or ""
                desc = str(repo.get("description") or "").strip()
                if full_name and html_url:
                    meta = f"语言: {lang} | Stars: {stars:,}" if lang else f"Stars: {stars:,}"
                    snippets.append(
                        WebSnippet(
                            title=full_name,
                            snippet=f"{meta}。{desc}"[:300],
                            url=html_url,
                            source="GitHub Search API",
                        )
                    )
            if snippets:
                return snippets[:max_results]
        except Exception:
            continue
    return []


async def _search_google_news_rss(
    http_client: httpx.AsyncClient,
    query: str,
    max_results: int,
    direct_http_client: httpx.AsyncClient | None = None,
    timeout_sec: float = 4.5,
    strict_relevance: bool = True,
) -> list[WebSnippet]:
    url = (
        f"https://news.google.com/rss/search?q={quote_plus(query)}"
        "&hl=zh-CN&gl=CN&ceid=CN:zh-Hans"
    )
    clients = _unique_clients(http_client, direct_http_client)
    for client in clients:
        try:
            resp = await client.get(url, headers={"User-Agent": _BOT_UA}, timeout=timeout_sec)
            if resp.status_code == 200 and resp.text:
                return _parse_google_news_rss(
                    resp.text, query=query, max_results=max_results, strict_relevance=strict_relevance
                )
        except Exception:
            continue
    return []


async def _search_wikipedia(
    http_client: httpx.AsyncClient,
    query: str,
    max_results: int = 3,
    direct_http_client: httpx.AsyncClient | None = None,
    timeout_sec: float = 3.5,
) -> list[WebSnippet]:
    has_cn = bool(re.search(r"[\u4e00-\u9fff]", query))
    host = "zh.wikipedia.org" if has_cn else "en.wikipedia.org"
    api_url = f"https://{host}/w/api.php"
    clients = _unique_clients(http_client, direct_http_client)
    for client in clients:
        try:
            resp = await client.get(
                api_url,
                params={
                    "action": "query",
                    "list": "search",
                    "srsearch": query,
                    "format": "json",
                    "srlimit": max_results,
                },
                headers={"User-Agent": _BOT_UA},
                timeout=timeout_sec,
            )
            if resp.status_code != 200:
                continue
            hits = (resp.json().get("query") or {}).get("search") or []
            snippets: list[WebSnippet] = []
            for h in hits:
                if not isinstance(h, dict):
                    continue
                title = str(h.get("title") or "").strip()
                desc = _clean_html(str(h.get("snippet") or ""))
                if not title:
                    continue
                page_url = f"https://{host}/wiki/{quote(title.replace(' ', '_'))}"
                if _is_relevant_snippet(query, title, desc, page_url):
                    snippets.append(
                        WebSnippet(
                            title=f"{title} - 维基百科",
                            snippet=desc[:280],
                            url=page_url,
                            source="维基百科",
                        )
                    )
            return snippets[:max_results]
        except Exception:
            continue
    return []


async def _search_hackernews(
    http_client: httpx.AsyncClient,
    query: str,
    max_results: int = 4,
    direct_http_client: httpx.AsyncClient | None = None,
) -> list[WebSnippet]:
    clients = _unique_clients(http_client, direct_http_client)
    for client in clients:
        try:
            resp = await client.get(
                "https://hn.algolia.com/api/v1/search",
                params={"query": query, "tags": "story", "hitsPerPage": max_results},
                headers={"User-Agent": _BOT_UA},
                timeout=3.5,
            )
            if resp.status_code != 200:
                continue
            hits = resp.json().get("hits") or []
            snippets: list[WebSnippet] = []
            for h in hits:
                if not isinstance(h, dict):
                    continue
                title = str(h.get("title") or "").strip()
                url = str(h.get("url") or "").strip()
                obj_id = str(h.get("objectID") or "").strip()
                if not url.startswith("http") and obj_id:
                    url = f"https://news.ycombinator.com/item?id={obj_id}"
                points = h.get("points") or 0
                comments = h.get("num_comments") or 0
                if title and url.startswith("http"):
                    snippets.append(
                        WebSnippet(
                            title=title[:96],
                            snippet=f"Hacker News 讨论（{points} 赞 · {comments} 条评论）",
                            url=url,
                            source="Hacker News",
                        )
                    )
            if snippets:
                return snippets[:max_results]
        except Exception:
            continue
    return []


async def search_place_reputation(
    http_client: httpx.AsyncClient,
    city_name: str,
    place_name: str,
    place_type: str,
    direct_http_client: httpx.AsyncClient | None = None,
    max_results: int = 4,
    force_refresh: bool = False,
) -> list[WebSnippet]:
    """Clean multi-source place reputation lookup (Tavily/Bocha if configured, else Google News RSS + Wikipedia; never poisoned)."""
    cache_key = (city_name.strip(), place_name.strip(), place_type.strip().upper())
    now = time.monotonic()
    if not force_refresh and cache_key in _SNIPPET_CACHE:
        cached_at, cached_items = _SNIPPET_CACHE[cache_key]
        if now - cached_at < _CACHE_TTL_SECONDS:
            _SNIPPET_CACHE.move_to_end(cache_key)
            return list(cached_items[:max_results])
        _SNIPPET_CACHE.pop(cache_key, None)

    intent = "美食 必点 攻略" if place_type == "FOOD" else "攻略 预约 闭馆"
    query = f"{city_name} {place_name} {intent}".strip()
    settings = get_settings()

    snippets: list[WebSnippet] = []
    if settings.tavily_api_key.strip():
        snippets = await _search_tavily(http_client, settings.tavily_api_key.strip(), query, max_results, direct_http_client)
    elif settings.bocha_api_key.strip():
        snippets = await _search_bocha(http_client, settings.bocha_api_key.strip(), query, max_results, direct_http_client)

    if not snippets:
        news_task = _search_google_news_rss(
            http_client,
            f"{city_name} {place_name}".strip(),
            max_results=max_results,
            direct_http_client=direct_http_client,
            timeout_sec=2.5,
            strict_relevance=True,
        )
        wiki_task = _search_wikipedia(
            http_client,
            place_name.strip(),
            max_results=2,
            direct_http_client=direct_http_client,
            timeout_sec=2.5,
        )
        news_items, wiki_items = await asyncio.gather(news_task, wiki_task, return_exceptions=True)
        merged: list[WebSnippet] = []
        seen_urls: set[str] = set()
        for batch in (news_items, wiki_items):
            if isinstance(batch, list):
                for s in batch:
                    if s.url not in seen_urls and place_name.strip()[:2].lower() in f"{s.title} {s.snippet}".lower():
                        seen_urls.add(s.url)
                        merged.append(s)
        snippets = merged[:max_results]

    if snippets:
        _SNIPPET_CACHE[cache_key] = (now, snippets)
        _SNIPPET_CACHE.move_to_end(cache_key)
        while len(_SNIPPET_CACHE) > _CACHE_MAX_SIZE:
            _SNIPPET_CACHE.popitem(last=False)
    return snippets


async def search_web_general(
    http_client: httpx.AsyncClient,
    query: str,
    direct_http_client: httpx.AsyncClient | None = None,
    max_results: int = 6,
) -> list[WebSnippet]:
    """Accurate multi-source real-time search: Tavily/Bocha API (when keyed) + zero-key official GitHub/Google News/Wikipedia/HN router."""
    cleaned = _WS_RE.sub(" ", (query or "").strip())[:160]
    if not cleaned:
        return []

    cache_key = (cleaned.lower(), max_results)
    now = time.monotonic()
    if cache_key in _GENERAL_CACHE:
        cached_at, cached_items = _GENERAL_CACHE[cache_key]
        if now - cached_at < _GENERAL_CACHE_TTL_SECONDS:
            _GENERAL_CACHE.move_to_end(cache_key)
            return list(cached_items[:max_results])
        _GENERAL_CACHE.pop(cache_key, None)

    settings = get_settings()
    snippets: list[WebSnippet] = []

    # Specialized live source: GitHub Trending / Search API always beats generic snippets for GitHub rankings
    if _is_github_query(cleaned):
        snippets = await _search_github(http_client, cleaned, max_results=max_results, direct_http_client=direct_http_client)

    # Optional official commercial-grade free-tier APIs (Tavily / Bocha)
    if not snippets and settings.tavily_api_key.strip():
        snippets = await _search_tavily(
            http_client, settings.tavily_api_key.strip(), cleaned, max_results, direct_http_client
        )
    if not snippets and settings.bocha_api_key.strip():
        snippets = await _search_bocha(
            http_client, settings.bocha_api_key.strip(), cleaned, max_results, direct_http_client
        )

    # Zero-key legitimate open multi-source parallel search (Google News RSS + Wikipedia + optional HN)
    if not snippets:
        tasks = [
            _search_google_news_rss(
                http_client, cleaned, max_results=max_results, direct_http_client=direct_http_client
            ),
            _search_wikipedia(
                http_client, cleaned, max_results=3, direct_http_client=direct_http_client
            ),
        ]
        if _is_tech_query(cleaned):
            tasks.append(
                _search_hackernews(
                    http_client, cleaned, max_results=3, direct_http_client=direct_http_client
                )
            )
        results = await asyncio.gather(*tasks, return_exceptions=True)
        merged: list[WebSnippet] = []
        seen_urls: set[str] = set()
        for batch in results:
            if isinstance(batch, list):
                for item in batch:
                    if item.url not in seen_urls and not _is_poisoned(item.title, item.url):
                        seen_urls.add(item.url)
                        merged.append(item)
        snippets = merged[:max_results]

    if snippets:
        _GENERAL_CACHE[cache_key] = (now, snippets)
        _GENERAL_CACHE.move_to_end(cache_key)
        while len(_GENERAL_CACHE) > _CACHE_MAX_SIZE:
            _GENERAL_CACHE.popitem(last=False)

    return snippets
