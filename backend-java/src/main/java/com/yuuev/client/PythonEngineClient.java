package com.yuuev.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.vo.DiscoverModelsVO;
import com.yuuev.vo.DiscoveredModelVO;
import com.yuuev.vo.McpProbeVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class PythonEngineClient {

    private final WebClient pythonEngineWebClient;
    private final ObjectMapper objectMapper;

    public PythonEngineClient(
            @Qualifier("pythonEngineWebClient") WebClient pythonEngineWebClient,
            ObjectMapper objectMapper
    ) {
        this.pythonEngineWebClient = pythonEngineWebClient;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> checkHealth() {
        try {
            Map<String, Object> result = pythonEngineWebClient.get()
                    .uri("/internal/v1/health")
                    .retrieve()
                    .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>() {})
                    .timeout(Duration.ofSeconds(3))
                    .block();
            return result != null ? result : Map.of("status", "DOWN", "detail", "empty response");
        } catch (Exception ex) {
            log.warn("Python engine health probe failed: {}", ex.getMessage());
            return Map.of("status", "DOWN", "detail", ex.getMessage() != null ? ex.getMessage() : "unreachable");
        }
    }

    public DiscoverModelsVO discoverModels(String baseUrl, String apiKey) {
        try {
            PythonDiscoverResponse raw = pythonEngineWebClient.post()
                    .uri("/internal/v1/models/discover")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("base_url", baseUrl, "api_key", apiKey))
                    .retrieve()
                    .bodyToMono(PythonDiscoverResponse.class)
                    .timeout(Duration.ofSeconds(20))
                    .block();

            if (raw == null) {
                throw new BizException(ErrorCode.UPSTREAM_ERROR, "AI 引擎未返回模型列表");
            }

            List<DiscoveredModelVO> models = raw.models() == null ? List.of() : raw.models().stream()
                    .map(m -> DiscoveredModelVO.builder()
                            .id(m.id())
                            .caps(m.caps() != null ? m.caps() : List.of())
                            .supportsReasoning(m.supportsReasoning())
                            .supportsVision(m.supportsVision())
                            .supportsImage(m.supportsImage())
                            .build())
                    .toList();

            return DiscoverModelsVO.builder()
                    .providerHint(raw.providerHint())
                    .models(models)
                    .suggestedChatModel(raw.suggestedChatModel())
                    .suggestedImageModel(raw.suggestedImageModel())
                    .build();
        } catch (WebClientResponseException ex) {
            String message = extractPythonErrorMessage(
                    ex.getResponseBodyAsString(),
                    "上游模型列表拉取失败，请检查 Base URL 与 API Key"
            );
            if (ex.getStatusCode().value() == 400) {
                throw new BizException(ErrorCode.BAD_REQUEST, message);
            }
            if (ex.getStatusCode().value() == 403) {
                throw new BizException(ErrorCode.FORBIDDEN, "内部服务鉴权失败");
            }
            throw new BizException(ErrorCode.UPSTREAM_ERROR, message);
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Python model discovery call failed: {}", ex.getMessage());
            throw new BizException(ErrorCode.UPSTREAM_ERROR, "连接 AI 引擎失败，请确认 Python 服务已启动");
        }
    }

    public Flux<ServerSentEvent<String>> streamChat(Map<String, Object> payload) {
        return streamInternalSse("/internal/v1/chat/stream", payload);
    }

    public Flux<ServerSentEvent<String>> streamMapExplore(Map<String, Object> payload) {
        return streamInternalSse("/internal/v1/map/explore/stream", payload);
    }

    public Flux<ServerSentEvent<String>> streamMapAsk(Map<String, Object> payload) {
        return streamInternalSse("/internal/v1/map/ask/stream", payload);
    }

    public PythonRoutePlanResponse planMapRoute(Map<String, Object> payload) {
        try {
            return pythonEngineWebClient.post()
                    .uri("/internal/v1/map/plan-route")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .retrieve()
                    .bodyToMono(PythonRoutePlanResponse.class)
                    .timeout(Duration.ofSeconds(40))
                    .block();
        } catch (Exception ex) {
            log.warn("Python plan-route call failed, will fallback locally: {}", ex.getMessage());
            return null;
        }
    }

    public PythonImageGenerateResponse generateImage(Map<String, Object> payload) {
        try {
            PythonImageGenerateResponse resp = pythonEngineWebClient.post()
                    .uri("/internal/v1/images/generate")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .retrieve()
                    .bodyToMono(PythonImageGenerateResponse.class)
                    .timeout(Duration.ofSeconds(100))
                    .block();
            if (resp == null || resp.imageBase64() == null || resp.imageBase64().isBlank()) {
                throw new BizException(ErrorCode.UPSTREAM_ERROR, "文生图引擎未返回图片数据");
            }
            return resp;
        } catch (WebClientResponseException ex) {
            log.warn("Python image generation HTTP {}: {}", ex.getStatusCode().value(), ex.getMessage());
            String message = extractPythonErrorMessage(
                    ex.getResponseBodyAsString(),
                    "文生图上游服务返回异常，请稍后重试"
            );
            int status = ex.getStatusCode().value();
            if (status == 400) {
                throw new BizException(ErrorCode.BAD_REQUEST, message);
            }
            if (status == 403) {
                throw new BizException(ErrorCode.FORBIDDEN, "内部服务鉴权失败");
            }
            if (status == 429) {
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS, message);
            }
            throw new BizException(ErrorCode.UPSTREAM_ERROR, message);
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Python image generation failed: {}", ex.getMessage());
            throw new BizException(ErrorCode.UPSTREAM_ERROR, "连接 AI 生图服务超时或异常，请稍后重试");
        }
    }

    public McpProbeVO probeMcpServer(Map<String, Object> payload) {
        try {
            PythonMcpProbeResponse resp = pythonEngineWebClient.post()
                    .uri("/internal/v1/extensions/mcp/probe")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .retrieve()
                    .bodyToMono(PythonMcpProbeResponse.class)
                    .timeout(Duration.ofSeconds(15))
                    .block();
            if (resp == null) {
                return McpProbeVO.builder()
                        .reachable(false)
                        .tools(List.of())
                        .error("MCP 探测未返回结果")
                        .build();
            }
            List<McpProbeVO.McpToolItem> tools = resp.tools() == null ? List.of() : resp.tools().stream()
                    .map(t -> McpProbeVO.McpToolItem.builder()
                            .name(t.name())
                            .description(t.description())
                            .build())
                    .toList();
            return McpProbeVO.builder()
                    .reachable(resp.reachable())
                    .serverName(resp.serverName())
                    .tools(tools)
                    .error(resp.error())
                    .build();
        } catch (Exception ex) {
            log.warn("Python MCP probe failed: {}", ex.getMessage());
            return McpProbeVO.builder()
                    .reachable(false)
                    .tools(List.of())
                    .error("无法连接 MCP 探测服务，请检查端点地址与网络")
                    .build();
        }
    }

    public PythonMemoryExtractResponse extractMemories(Map<String, Object> payload) {
        try {
            PythonMemoryExtractResponse resp = pythonEngineWebClient.post()
                    .uri("/internal/v1/memory/extract")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .retrieve()
                    .bodyToMono(PythonMemoryExtractResponse.class)
                    .timeout(Duration.ofSeconds(25))
                    .block();
            return resp != null ? resp : new PythonMemoryExtractResponse(List.of());
        } catch (Exception ex) {
            log.debug("Python memory extraction skipped/failed: {}", ex.getMessage());
            return new PythonMemoryExtractResponse(List.of());
        }
    }

    public PythonContextCompressResponse compressContext(Map<String, Object> payload) {
        try {
            PythonContextCompressResponse resp = pythonEngineWebClient.post()
                    .uri("/internal/v1/memory/compress-context")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .retrieve()
                    .bodyToMono(PythonContextCompressResponse.class)
                    .timeout(Duration.ofSeconds(30))
                    .block();
            return resp;
        } catch (Exception ex) {
            log.warn("Python context compression failed: {}", ex.getMessage());
            return null;
        }
    }

    public PythonAudioTranscribeResponse transcribeAudio(
            byte[] audioBytes,
            String filename,
            String contentType,
            String language
    ) {
        try {
            MultipartBodyBuilder builder = new MultipartBodyBuilder();
            ByteArrayResource fileResource = new ByteArrayResource(audioBytes) {
                @Override
                public String getFilename() {
                    return filename;
                }
            };
            MediaType partMediaType = MediaType.APPLICATION_OCTET_STREAM;
            try {
                if (contentType != null && !contentType.isBlank()) {
                    partMediaType = MediaType.parseMediaType(contentType);
                }
            } catch (Exception ignored) {
                // Keep default octet-stream
            }
            builder.part("file", fileResource).contentType(partMediaType);
            builder.part("language", (language != null && !language.isBlank()) ? language : "auto");

            PythonAudioTranscribeResponse resp = pythonEngineWebClient.post()
                    .uri("/internal/v1/audio/transcribe")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(BodyInserters.fromMultipartData(builder.build()))
                    .retrieve()
                    .bodyToMono(PythonAudioTranscribeResponse.class)
                    .timeout(Duration.ofSeconds(35))
                    .block();

            if (resp == null) {
                throw new BizException(ErrorCode.UPSTREAM_ERROR, "离线语音识别未返回结果，请重试");
            }
            return resp;
        } catch (WebClientResponseException ex) {
            log.warn("Python audio transcribe HTTP {}: {}", ex.getStatusCode().value(), ex.getMessage());
            String message = extractPythonErrorMessage(
                    ex.getResponseBodyAsString(),
                    "语音转文字失败，请重新录制后再试"
            );
            int status = ex.getStatusCode().value();
            if (status == 400) {
                throw new BizException(ErrorCode.BAD_REQUEST, message);
            }
            if (status == 403) {
                throw new BizException(ErrorCode.FORBIDDEN, "内部服务鉴权失败");
            }
            throw new BizException(ErrorCode.UPSTREAM_ERROR, message);
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Python audio transcribe failed: {}", ex.getMessage());
            throw new BizException(ErrorCode.UPSTREAM_ERROR, "连接语音识别引擎超时或失败，请确认 Python 服务已启动");
        }
    }

    public PythonPetChatResponse petChat(Map<String, Object> payload) {
        try {
            PythonPetChatResponse resp = pythonEngineWebClient.post()
                    .uri("/internal/v1/pet/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .retrieve()
                    .bodyToMono(PythonPetChatResponse.class)
                    .timeout(Duration.ofSeconds(25))
                    .block();
            if (resp == null || resp.reply() == null || resp.reply().isBlank()) {
                throw new BizException(ErrorCode.UPSTREAM_ERROR, "Yuu 酱刚刚走了下神，请稍后再试");
            }
            return resp;
        } catch (WebClientResponseException ex) {
            log.warn("Python pet chat HTTP {}: {}", ex.getStatusCode().value(), ex.getMessage());
            if (ex.getStatusCode().value() == 403) {
                throw new BizException(ErrorCode.FORBIDDEN, "内部服务鉴权失败");
            }
            String message = extractPythonErrorMessage(ex.getResponseBodyAsString(), "Yuu 酱对话服务暂时繁忙，请稍后再试");
            throw new BizException(ErrorCode.UPSTREAM_ERROR, message);
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Python pet chat failed: {}", ex.getMessage());
            throw new BizException(ErrorCode.UPSTREAM_ERROR, "连接 AI 引擎失败，请稍后再和 Yuu 酱聊天");
        }
    }

    private Flux<ServerSentEvent<String>> streamInternalSse(String uri, Map<String, Object> payload) {
        return pythonEngineWebClient.post()
                .uri(uri)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue(payload)
                .retrieve()
                .bodyToFlux(new ParameterizedTypeReference<ServerSentEvent<String>>() {});
    }

    public void stopChatStream(String requestId) {
        try {
            pythonEngineWebClient.post()
                    .uri("/internal/v1/chat/stop/{requestId}", requestId)
                    .retrieve()
                    .toBodilessEntity()
                    .timeout(Duration.ofSeconds(3))
                    .subscribe(
                            ok -> {},
                            err -> log.debug("Stop chat stream notification failed for {}: {}", requestId, err.getMessage())
                    );
        } catch (Exception ex) {
            log.debug("Failed to dispatch stop request for {}: {}", requestId, ex.getMessage());
        }
    }

    private String extractPythonErrorMessage(String body, String fallback) {
        if (body == null || body.isBlank()) {
            return fallback;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode detail = root.path("detail");
            if (detail.isObject() && detail.has("message")) {
                return detail.get("message").asText();
            }
            if (detail.isTextual()) {
                return detail.asText();
            }
        } catch (Exception ignored) {
            // Fallback to caller-provided default message
        }
        return fallback;
    }

    private record PythonDiscoverResponse(
            @JsonProperty("provider_hint") String providerHint,
            List<PythonDiscoveredModel> models,
            @JsonProperty("suggested_chat_model") String suggestedChatModel,
            @JsonProperty("suggested_image_model") String suggestedImageModel
    ) {
    }

    private record PythonDiscoveredModel(
            String id,
            List<String> caps,
            @JsonProperty("supports_reasoning") boolean supportsReasoning,
            @JsonProperty("supports_vision") boolean supportsVision,
            @JsonProperty("supports_image") boolean supportsImage
    ) {
    }

    public record PythonRoutePlanStop(
            @JsonProperty("poi_id") String poiId,
            String name,
            @JsonProperty("stay_minutes") Integer stayMinutes,
            String note
    ) {
    }

    public record PythonRoutePlanResponse(
            String title,
            @JsonProperty("ordered_poi_ids") List<String> orderedPoiIds,
            @JsonProperty("excluded_poi_ids") List<String> excludedPoiIds,
            List<PythonRoutePlanStop> schedule,
            String rationale,
            @JsonProperty("used_fallback") boolean usedFallback
    ) {
    }

    public record PythonImageGenerateResponse(
            @JsonProperty("image_base64") String imageBase64,
            @JsonProperty("mime_type") String mimeType,
            @JsonProperty("revised_prompt") String revisedPrompt,
            String size,
            @JsonProperty("elapsed_ms") int elapsedMs
    ) {
    }

    private record PythonMcpTool(
            String name,
            String description
    ) {
    }

    private record PythonMcpProbeResponse(
            boolean reachable,
            @JsonProperty("server_name") String serverName,
            List<PythonMcpTool> tools,
            String error
    ) {
    }

    public record PythonMemoryOp(
            String action,
            String category,
            String content,
            @JsonProperty("target_id") Long targetId
    ) {
    }

    public record PythonMemoryExtractResponse(
            List<PythonMemoryOp> operations
    ) {
    }

    public record PythonContextCompressResponse(
            String summary,
            @JsonProperty("used_fallback") boolean usedFallback
    ) {
    }

    public record PythonPetChatResponse(
            String reply,
            String mood
    ) {
    }

    public record PythonAudioTranscribeResponse(
            String text,
            String language,
            @JsonProperty("duration_ms") int durationMs,
            @JsonProperty("elapsed_ms") int elapsedMs,
            String engine
    ) {
    }
}
