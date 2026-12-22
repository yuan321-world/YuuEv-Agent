from urllib.parse import urlparse

from app.schemas.models import ReasoningAdapterResult, ReasoningEffort
from app.services.model_discovery import classify_model

_THINKING_BUDGET_MAP: dict[ReasoningEffort, int] = {
    "low": 1024,
    "high": 4096,
    "xhigh": 8192,
}

_MAX_TOKENS_MAP: dict[ReasoningEffort, int] = {
    "low": 4096,
    "high": 8192,
    "xhigh": 16384,
}


def adapt_reasoning_params(
    model_id: str,
    reasoning_effort: ReasoningEffort,
    base_url: str = "",
    supports_reasoning: bool | None = None,
) -> ReasoningAdapterResult:
    """Map unified 4-level reasoning_effort {none, low, high, xhigh} to upstream OpenAI-compatible params."""
    inferred_supports = (
        supports_reasoning
        if supports_reasoning is not None
        else classify_model(model_id).supports_reasoning
    )

    if not inferred_supports:
        return ReasoningAdapterResult(
            requested_effort=reasoning_effort,
            effective_effort="none",
            applied=False,
            downgraded=reasoning_effort != "none",
            request_kwargs={},
            extra_body={},
            reason="当前模型不支持推理强度调节，已自动降级并跳过推理参数透传",
        )

    host = (urlparse(base_url).hostname or "").lower()
    lower_model = model_id.lower()

    # DashScope / SiliconFlow thinking models (Qwen3 / QwQ / DeepSeek-R1 hosted on China gateways)
    if "dashscope" in host or "aliyuncs" in host or "siliconflow" in host:
        if reasoning_effort == "none":
            return ReasoningAdapterResult(
                requested_effort=reasoning_effort,
                effective_effort="none",
                applied=True,
                downgraded=False,
                extra_body={"enable_thinking": False},
                reason="已通过 enable_thinking=false 关闭思考链",
            )
        return ReasoningAdapterResult(
            requested_effort=reasoning_effort,
            effective_effort=reasoning_effort,
            applied=True,
            downgraded=False,
            request_kwargs={"max_tokens": _MAX_TOKENS_MAP[reasoning_effort]},
            extra_body={
                "enable_thinking": True,
                "thinking_budget": _THINKING_BUDGET_MAP[reasoning_effort],
            },
            reason=f"已映射为 enable_thinking=true (budget={_THINKING_BUDGET_MAP[reasoning_effort]}, max_tokens={_MAX_TOKENS_MAP[reasoning_effort]})",
        )

    # Official DeepSeek endpoint: deepseek-reasoner natively streams reasoning_content and rejects reasoning_effort
    if "deepseek" in host:
        if "reasoner" in lower_model or "r1" in lower_model:
            return ReasoningAdapterResult(
                requested_effort=reasoning_effort,
                effective_effort=reasoning_effort,
                applied=reasoning_effort != "none",
                downgraded=False,
                extra_body={},
                reason="DeepSeek 推理模型原生返回思考链，跳过不兼容参数透传",
            )
        if reasoning_effort == "none":
            return ReasoningAdapterResult(
                requested_effort=reasoning_effort,
                effective_effort="none",
                applied=True,
                downgraded=False,
                extra_body={"thinking": {"type": "disabled"}},
                reason="已通过 thinking.type=disabled 关闭深度思考",
            )
        return ReasoningAdapterResult(
            requested_effort=reasoning_effort,
            effective_effort=reasoning_effort,
            applied=True,
            downgraded=False,
            extra_body={"thinking": {"type": "enabled"}},
            reason="已通过 thinking.type=enabled 开启深度思考",
        )

    # Zhipu BigModel thinking models (GLM-Z1 / GLM-4.5+)
    if "bigmodel" in host:
        if reasoning_effort == "none":
            return ReasoningAdapterResult(
                requested_effort=reasoning_effort,
                effective_effort="none",
                applied=True,
                downgraded=False,
                extra_body={"thinking": {"type": "disabled"}},
                reason="已通过智谱 thinking.type=disabled 关闭深度思考",
            )
        return ReasoningAdapterResult(
            requested_effort=reasoning_effort,
            effective_effort=reasoning_effort,
            applied=True,
            downgraded=False,
            request_kwargs={"max_tokens": _MAX_TOKENS_MAP[reasoning_effort]},
            extra_body={"thinking": {"type": "enabled"}},
            reason=f"已通过智谱 thinking.type=enabled 开启深度思考 (max_tokens={_MAX_TOKENS_MAP[reasoning_effort]})",
        )

    # OpenRouter unified reasoning parameter
    if "openrouter" in host:
        if reasoning_effort == "none":
            return ReasoningAdapterResult(
                requested_effort=reasoning_effort,
                effective_effort="none",
                applied=True,
                downgraded=False,
                extra_body={"reasoning": {"effort": "none", "exclude": True}},
                reason="已通过 OpenRouter reasoning.effort=none 关闭思考链",
            )
        mapped_effort = "high" if reasoning_effort == "xhigh" else reasoning_effort
        return ReasoningAdapterResult(
            requested_effort=reasoning_effort,
            effective_effort=reasoning_effort,
            applied=True,
            downgraded=False,
            extra_body={"reasoning": {"effort": mapped_effort}},
            reason=f"已映射为 OpenRouter reasoning.effort={mapped_effort}",
        )

    # Standard OpenAI / compatible endpoint supporting reasoning_effort
    if reasoning_effort == "none":
        return ReasoningAdapterResult(
            requested_effort=reasoning_effort,
            effective_effort="none",
            applied=False,
            downgraded=False,
            request_kwargs={},
            extra_body={},
            reason="推理强度为 Off，未透传 reasoning_effort",
        )

    openai_effort = "xhigh" if (reasoning_effort == "xhigh" and "gpt-5" in lower_model) else (
        "high" if reasoning_effort == "xhigh" else reasoning_effort
    )
    return ReasoningAdapterResult(
        requested_effort=reasoning_effort,
        effective_effort=reasoning_effort,
        applied=True,
        downgraded=False,
        request_kwargs={"reasoning_effort": openai_effort},
        extra_body={},
        reason=f"已映射为标准参数 reasoning_effort={openai_effort}",
    )
