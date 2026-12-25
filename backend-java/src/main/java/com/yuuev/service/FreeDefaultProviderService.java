package com.yuuev.service;

import com.yuuev.config.AppProperties;
import com.yuuev.vo.DefaultFreeProviderVO;
import com.yuuev.vo.DiscoveredModelVO;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Service
public class FreeDefaultProviderService {

    public static final String FAST_ZHIPU_MAP_MODEL = "glm-4-flash-250414";
    public static final String FREE_ZHIPU_IMAGE_MODEL = "cogview-3-flash";

    private final AppProperties properties;

    public FreeDefaultProviderService(AppProperties properties) {
        this.properties = properties;
    }

    public List<DefaultFreeProviderVO> listAvailableDefaults() {
        return buildEnabledEntries().stream()
                .map(entry -> DefaultFreeProviderVO.builder()
                        .providerCode(entry.providerCode())
                        .providerName(entry.providerName())
                        .models(entry.models())
                        .build())
                .toList();
    }

    public Optional<ResolvedFreeProvider> resolvePrimaryDefaultProvider() {
        List<InternalFreeEntry> entries = buildEnabledEntries();
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        InternalFreeEntry first = entries.get(0);
        return Optional.of(new ResolvedFreeProvider(
                first.providerCode(),
                first.providerName(),
                first.baseUrl(),
                first.apiKey(),
                first.models().get(0).getId()
        ));
    }

    public Optional<ResolvedFreeProvider> resolveFastMapProvider() {
        List<InternalFreeEntry> entries = buildEnabledEntries();
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        for (InternalFreeEntry entry : entries) {
            if ("zhipu".equals(entry.providerCode())) {
                return Optional.of(new ResolvedFreeProvider(
                        entry.providerCode(),
                        entry.providerName(),
                        entry.baseUrl(),
                        entry.apiKey(),
                        FAST_ZHIPU_MAP_MODEL
                ));
            }
        }
        return resolvePrimaryDefaultProvider();
    }

    public Optional<ResolvedFreeProvider> resolveFreeImageProvider() {
        List<InternalFreeEntry> entries = buildEnabledEntries();
        for (InternalFreeEntry entry : entries) {
            if ("zhipu".equals(entry.providerCode())) {
                return Optional.of(new ResolvedFreeProvider(
                        entry.providerCode(),
                        entry.providerName(),
                        entry.baseUrl(),
                        entry.apiKey(),
                        FREE_ZHIPU_IMAGE_MODEL
                ));
            }
        }
        return Optional.empty();
    }

    public boolean isBuiltInFreeImageModel(String modelId) {
        return notBlank(modelId) && FREE_ZHIPU_IMAGE_MODEL.equalsIgnoreCase(modelId.trim());
    }

    public boolean isSlowFreeReasoningModel(String modelId) {
        if (!notBlank(modelId)) {
            return true;
        }
        String lower = modelId.trim().toLowerCase(Locale.ROOT);
        return lower.contains("glm-4.5")
                || lower.contains("glm-4.6")
                || lower.contains("glm-4.7")
                || lower.contains("glm-z1")
                || lower.contains("thinking")
                || lower.contains("reasoner")
                || lower.contains("r1")
                || lower.contains("qwq");
    }

    public Optional<ResolvedFreeProvider> resolveDefaultProvider(String providerCode, String requestedModelId) {
        List<InternalFreeEntry> entries = buildEnabledEntries();
        if (entries.isEmpty()) {
            return Optional.empty();
        }

        InternalFreeEntry chosen = null;
        if (providerCode != null && !providerCode.isBlank()) {
            String normalized = providerCode.trim().toLowerCase(Locale.ROOT);
            chosen = entries.stream()
                    .filter(e -> e.providerCode().equals(normalized))
                    .findFirst()
                    .orElse(null);
        }

        if (chosen == null && requestedModelId != null && !requestedModelId.isBlank()) {
            String target = requestedModelId.trim();
            chosen = entries.stream()
                    .filter(e -> e.models().stream().anyMatch(m -> m.getId().equals(target)))
                    .findFirst()
                    .orElse(null);
        }

        if (chosen == null) {
            chosen = entries.get(0);
        }

        String finalModel = chosen.models().get(0).getId();
        if (requestedModelId != null && !requestedModelId.isBlank()) {
            String trimmed = requestedModelId.trim();
            boolean belongs = chosen.models().stream().anyMatch(m -> m.getId().equals(trimmed));
            if (belongs) {
                finalModel = trimmed;
            }
        }

        return Optional.of(new ResolvedFreeProvider(
                chosen.providerCode(),
                chosen.providerName(),
                chosen.baseUrl(),
                chosen.apiKey(),
                finalModel
        ));
    }

    private List<InternalFreeEntry> buildEnabledEntries() {
        List<InternalFreeEntry> list = new ArrayList<>();
        AppProperties.FreeProviders fp = properties.getFreeProviders();

        addIfConfigured(list, "zhipu", "智谱 BigModel (内置免费)", fp.getZhipu());
        addIfConfigured(list, "siliconflow", "硅基流动 SiliconFlow (内置免费)", fp.getSiliconflow());

        AppProperties.Guest guest = properties.getGuest();
        if (isRealKey(guest.getDefaultLlmApiKey()) && notBlank(guest.getDefaultLlmBaseUrl())) {
            String fallbackModels = notBlank(guest.getDefaultLlmModel()) ? guest.getDefaultLlmModel() : "deepseek-chat";
            list.add(new InternalFreeEntry(
                    "default",
                    "YuuEv 默认免费源",
                    normalizeUrl(guest.getDefaultLlmBaseUrl()),
                    guest.getDefaultLlmApiKey().trim(),
                    parseModels(fallbackModels)
            ));
        }
        return list;
    }

    private void addIfConfigured(
            List<InternalFreeEntry> target,
            String code,
            String displayName,
            AppProperties.FreeProviderSpec spec
    ) {
        if (spec == null || !isRealKey(spec.getApiKey()) || !notBlank(spec.getBaseUrl())) {
            return;
        }
        List<DiscoveredModelVO> models = parseModels(spec.getModels());
        if (models.isEmpty()) {
            return;
        }
        target.add(new InternalFreeEntry(
                code,
                displayName,
                normalizeUrl(spec.getBaseUrl()),
                spec.getApiKey().trim(),
                models
        ));
    }

    private List<DiscoveredModelVO> parseModels(String rawModels) {
        if (!notBlank(rawModels)) {
            return List.of();
        }
        return Arrays.stream(rawModels.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .map(this::classifyModel)
                .toList();
    }

    private DiscoveredModelVO classifyModel(String modelId) {
        String lower = modelId.toLowerCase(Locale.ROOT);
        boolean reasoning = lower.contains("r1")
                || lower.contains("reasoner")
                || lower.contains("qwq")
                || lower.contains("qvq")
                || lower.contains("qwen3")
                || lower.contains("glm-z1")
                || lower.contains("glm-4.5")
                || lower.contains("glm-4.6")
                || lower.contains("glm-4.7")
                || lower.contains("thinking");
        boolean vision = lower.contains("-vl")
                || lower.contains("4v")
                || lower.contains("4.1v")
                || lower.contains("4.5v")
                || lower.contains("4o")
                || lower.contains("vision");

        List<String> caps = new ArrayList<>();
        if (reasoning) {
            caps.add("推理");
        }
        if (vision) {
            caps.add("视觉");
        }
        caps.add("对话");

        return DiscoveredModelVO.builder()
                .id(modelId)
                .caps(caps)
                .supportsReasoning(reasoning)
                .supportsVision(vision)
                .supportsImage(false)
                .build();
    }

    private boolean isRealKey(String value) {
        if (!notBlank(value)) {
            return false;
        }
        String lower = value.trim().toLowerCase(Locale.ROOT);
        return !lower.startsWith("sk-your-")
                && !lower.startsWith("your_")
                && !lower.startsWith("replace_with_");
    }

    private boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private String normalizeUrl(String url) {
        return url.trim().replaceAll("/+$", "");
    }

    private record InternalFreeEntry(
            String providerCode,
            String providerName,
            String baseUrl,
            String apiKey,
            List<DiscoveredModelVO> models
    ) {
    }

    public record ResolvedFreeProvider(
            String providerCode,
            String providerName,
            String baseUrl,
            String apiKey,
            String modelId
    ) {
    }
}
