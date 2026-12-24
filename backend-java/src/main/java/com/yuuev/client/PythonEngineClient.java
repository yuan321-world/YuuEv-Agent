package com.yuuev.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.vo.DiscoverModelsVO;
import com.yuuev.vo.DiscoveredModelVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;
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
            String message = extractPythonErrorMessage(ex.getResponseBodyAsString());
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

    private String extractPythonErrorMessage(String body) {
        if (body == null || body.isBlank()) {
            return "上游模型列表拉取失败";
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
            // Fallback to default message
        }
        return "上游模型列表拉取失败，请检查 Base URL 与 API Key";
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
}
