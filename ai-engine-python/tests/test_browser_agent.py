import pytest

from app.services.browser_agent import (
    BrowserPageObservation,
    BrowserSessionOutcome,
    _format_browser_prompt_context,
    detect_blocked_page,
    extract_initial_url,
    parse_agent_action,
    validate_public_url,
)


def test_validate_public_url_blocks_ssrf_and_local_schemes():
    assert validate_public_url("https://cn.bing.com/search?q=vue3")[0] is True
    assert validate_public_url("github.com/vuejs/core") == (True, "https://github.com/vuejs/core")

    for bad in (
        "http://127.0.0.1:8080/api/health",
        "http://localhost:5173/",
        "http://192.168.1.1/admin",
        "http://10.0.0.5/internal",
        "http://169.254.169.254/latest/meta-data",
        "file:///C:/Windows/System32/drivers/etc/hosts",
        "chrome://settings",
        "javascript:alert(1)",
    ):
        ok, reason = validate_public_url(bad)
        assert ok is False, f"Expected SSRF block for {bad}"
        assert reason


def test_extract_initial_url_and_detect_blocked_pages():
    assert extract_initial_url("请打开 https://cn.vuejs.org/guide/introduction.html 帮我总结") == (
        "https://cn.vuejs.org/guide/introduction.html"
    )
    assert extract_initial_url("打开 http://127.0.0.1:8080 看看") is None
    assert extract_initial_url("帮我搜一下今天 GitHub 最热门的项目") is None

    assert detect_blocked_page({"url": "https://cn.bing.com/search?q=test", "title": "必应", "text": "正常搜索结果列表"}) is None
    assert detect_blocked_page({"url": "https://example.com", "title": "Just a moment...", "text": "Verify you are human"}) is not None
    assert detect_blocked_page({"url": "https://example.com", "title": "安全验证", "text": "请拖动滑块完成验证"}) is not None
    assert detect_blocked_page({"url": "https://example.com", "title": "页面", "text": "正常", "hasCaptchaFrame": True}) is not None
    assert detect_blocked_page({"url": "https://site.com/login", "title": "用户登录", "text": "手机号 密码", "hasPasswordInput": True}) is not None


def test_parse_agent_action_handles_think_tags_and_fences():
    raw = """<think>先点进官方文档</think>
```json
{"action": "click", "ref": "14", "thought": "点击官方文档链接"}
```"""
    parsed = parse_agent_action(raw)
    assert parsed["action"] == "click"
    assert parsed["ref"] == 14
    assert "官方文档" in parsed["thought"]

    fallback = parse_agent_action("直接总结回答即可")
    assert fallback["action"] == "finish"
    assert "直接总结回答" in fallback["notes"]


def test_format_browser_prompt_context_includes_observations_and_notes():
    outcome = BrowserSessionOutcome(
        observations=[
            BrowserPageObservation(
                url="https://cn.vuejs.org/",
                title="Vue.js 渐进式框架",
                text_excerpt="Vue 3 提供组合式 API 与响应式系统。",
            )
        ],
        final_notes="已核实 Vue 3 官方文档重点。",
    )
    prompt = _format_browser_prompt_context(outcome)
    assert "Vue.js 渐进式框架" in prompt
    assert "https://cn.vuejs.org/" in prompt
    assert "已核实 Vue 3 官方文档重点" in prompt
