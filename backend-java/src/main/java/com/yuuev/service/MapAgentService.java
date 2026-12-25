package com.yuuev.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.MapAskRequest;
import com.yuuev.dto.MapExploreRequest;
import com.yuuev.entity.SysUser;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.MapCityVO;
import com.yuuev.vo.MapPlaceVO;
import com.yuuev.vo.MapWeatherVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
public class MapAgentService {

    public static final String MAP_CARD_CACHE_PREFIX = "yuuev:map:card:v2:";
    public static final Duration MAP_CARD_GENERAL_TTL = Duration.ofHours(6);
    public static final Duration MAP_CARD_PERSONAL_TTL = Duration.ofHours(2);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final AmapService amapService;
    private final UserApiProviderService apiProviderService;
    private final FreeDefaultProviderService freeDefaultProviderService;
    private final ExtensionService extensionService;
    private final SysUserMapper sysUserMapper;
    private final PythonEngineClient pythonEngineClient;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public MapAgentService(
            AmapService amapService,
            UserApiProviderService apiProviderService,
            FreeDefaultProviderService freeDefaultProviderService,
            ExtensionService extensionService,
            SysUserMapper sysUserMapper,
            PythonEngineClient pythonEngineClient,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper
    ) {
        this.amapService = amapService;
        this.apiProviderService = apiProviderService;
        this.freeDefaultProviderService = freeDefaultProviderService;
        this.extensionService = extensionService;
        this.sysUserMapper = sysUserMapper;
        this.pythonEngineClient = pythonEngineClient;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public SseEmitter explorePlaceStream(Long currentUserId, String poiId, MapExploreRequest req) {
        if (currentUserId != null && !extensionService.isPluginEnabled(currentUserId, "amap_poi")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "你已在「插件与 Skill」中心停用「高德 POI 与实时天气」插件，请先重新启用");
        }
        boolean enableWebSearch = currentUserId == null || extensionService.isPluginEnabled(currentUserId, "web_search");
        ResolvedLlm llm = resolveLlmForMap(
                currentUserId,
                req != null ? req.getFreeProviderCode() : null,
                req != null ? req.getModelId() : null
        );
        boolean forceRefresh = req != null && req.isForceRefresh();
        String preferenceText = loadPreference(currentUserId);
        String cacheKey = buildCardCacheKey(poiId, currentUserId, preferenceText) + (enableWebSearch ? "" : ":noweb");
        Duration cacheTtl = (preferenceText == null || preferenceText.isBlank())
                ? MAP_CARD_GENERAL_TTL
                : MAP_CARD_PERSONAL_TTL;

        if (!forceRefresh) {
            SseEmitter cachedEmitter = tryEmitCachedCard(cacheKey);
            if (cachedEmitter != null) {
                return cachedEmitter;
            }
        }

        String cityParam = req != null ? req.getCityCode() : null;
        MapCityVO city = amapService.resolveCity(cityParam);
        MapPlaceVO place = resolvePlaceDetail(poiId, city, req != null ? req.getPlace() : null);

        CompletableFuture<MapWeatherVO> weatherFuture =
                CompletableFuture.supplyAsync(() -> amapService.getCityWeather(city));
        CompletableFuture<List<MapPlaceVO>> nearbyFuture =
                CompletableFuture.supplyAsync(() ->
                        amapService.getNearbyPlaces(place.getLng(), place.getLat(), city.getCode(), place.getPoiId()));
        MapWeatherVO weather = weatherFuture.join();
        List<MapPlaceVO> nearby = nearbyFuture.join();

        String requestId = "map_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("request_id", requestId);
        payload.put("provider_cfg", Map.of("base_url", llm.baseUrl(), "api_key", llm.apiKey()));
        payload.put("model_id", llm.modelId());
        payload.put("poi_detail", toPythonPlace(place, city.getName()));
        payload.put("weather", toPythonWeather(weather));
        payload.put("nearby_pois", nearby.stream().map(p -> toPythonPlace(p, city.getName())).toList());
        payload.put("enable_web_search", enableWebSearch);
        if (preferenceText != null && !preferenceText.isBlank()) {
            payload.put("preference_text", preferenceText);
        }

        return bridgePythonStream(requestId, llm.modelId(), cacheKey, cacheTtl, pythonEngineClient.streamMapExplore(payload));
    }

    public SseEmitter askPlaceStream(Long currentUserId, String poiId, MapAskRequest req) {
        ResolvedLlm llm = resolveLlmForMap(currentUserId, req.getFreeProviderCode(), req.getModelId());
        MapCityVO city = amapService.resolveCity(req.getCityCode());
        MapPlaceVO place = resolvePlaceDetail(poiId, city, req.getPlace());

        CompletableFuture<MapWeatherVO> weatherFuture =
                CompletableFuture.supplyAsync(() -> amapService.getCityWeather(city));
        CompletableFuture<List<MapPlaceVO>> nearbyFuture =
                CompletableFuture.supplyAsync(() ->
                        amapService.getNearbyPlaces(place.getLng(), place.getLat(), city.getCode(), place.getPoiId()));
        String preferenceText = loadPreference(currentUserId);
        MapWeatherVO weather = weatherFuture.join();
        List<MapPlaceVO> nearby = nearbyFuture.join();

        String requestId = "ask_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("request_id", requestId);
        payload.put("provider_cfg", Map.of("base_url", llm.baseUrl(), "api_key", llm.apiKey()));
        payload.put("model_id", llm.modelId());
        payload.put("poi_detail", toPythonPlace(place, city.getName()));
        payload.put("weather", toPythonWeather(weather));
        payload.put("nearby_pois", nearby.stream().map(p -> toPythonPlace(p, city.getName())).toList());
        payload.put("question", req.getQuestion().trim());
        if (req.getAiSummary() != null) {
            payload.put("ai_summary", req.getAiSummary());
        }
        if (req.getHistory() != null && !req.getHistory().isEmpty()) {
            payload.put("history", req.getHistory().stream()
                    .filter(h -> h != null && h.getContent() != null && ("user".equals(h.getRole()) || "assistant".equals(h.getRole())))
                    .map(h -> Map.of("role", h.getRole(), "content", h.getContent()))
                    .toList());
        }
        if (preferenceText != null && !preferenceText.isBlank()) {
            payload.put("preference_text", preferenceText);
        }

        return bridgePythonStream(requestId, llm.modelId(), null, null, pythonEngineClient.streamMapAsk(payload));
    }

    private SseEmitter tryEmitCachedCard(String cacheKey) {
        if (cacheKey == null || redisTemplate == null) {
            return null;
        }
        String cachedJson;
        try {
            cachedJson = redisTemplate.opsForValue().get(cacheKey);
        } catch (Exception ex) {
            log.debug("Map card cache read failed: {}", ex.getMessage());
            return null;
        }
        if (cachedJson == null || cachedJson.isBlank()) {
            return null;
        }

        try {
            Map<String, Object> card = new LinkedHashMap<>(objectMapper.readValue(cachedJson, MAP_TYPE));
            card.put("cacheHit", true);
            SseEmitter emitter = new SseEmitter(0L);
            Object sources = card.get("sources");
            if (sources != null) {
                emitter.send(SseEmitter.event().name("sources").data(objectMapper.writeValueAsString(sources)));
            }
            emitter.send(SseEmitter.event().name("place_card").data(objectMapper.writeValueAsString(card)));
            emitter.send(SseEmitter.event().name("done").data(objectMapper.writeValueAsString(
                    Map.of("usage", Map.of("promptTokens", 0, "completionTokens", 0), "stopped", false, "cacheHit", true)
            )));
            emitter.complete();
            return emitter;
        } catch (Exception ex) {
            log.debug("Failed to emit cached map card {}: {}", cacheKey, ex.getMessage());
            return null;
        }
    }

    private SseEmitter bridgePythonStream(
            String requestId,
            String modelId,
            String cardCacheKey,
            Duration cardCacheTtl,
            Flux<ServerSentEvent<String>> upstream
    ) {
        SseEmitter emitter = new SseEmitter(0L);
        AtomicBoolean completed = new AtomicBoolean(false);
        AtomicReference<Disposable> subRef = new AtomicReference<>();

        Runnable cancelSub = () -> {
            Disposable d = subRef.get();
            if (d != null && !d.isDisposed()) {
                d.dispose();
            }
        };
        emitter.onCompletion(cancelSub);
        emitter.onTimeout(cancelSub);
        emitter.onError(e -> cancelSub.run());

        Disposable sub = upstream.subscribe(
                sse -> {
                    if (completed.get()) return;
                    String evt = (sse.event() != null && !sse.event().isBlank()) ? sse.event() : "message";
                    String data = sse.data();
                    if (data == null) return;
                    try {
                        String outgoing = data;
                        if ("place_card".equals(evt)) {
                            outgoing = enrichAndCachePlaceCard(data, modelId, cardCacheKey, cardCacheTtl);
                        }
                        emitter.send(SseEmitter.event().name(evt).data(outgoing));
                        if ("done".equals(evt) || "error".equals(evt)) {
                            if (completed.compareAndSet(false, true)) {
                                emitter.complete();
                            }
                        }
                    } catch (IOException | IllegalStateException ignored) {
                        completed.set(true);
                        cancelSub.run();
                    }
                },
                err -> {
                    if (completed.compareAndSet(false, true)) {
                        log.warn("Map Agent SSE error for {}: {}", requestId, err.getMessage());
                        try {
                            String errJson = objectMapper.writeValueAsString(Map.of(
                                    "code", ErrorCode.UPSTREAM_ERROR.getCode(),
                                    "message", "Map Agent 服务连接异常，请稍后重试"
                            ));
                            emitter.send(SseEmitter.event().name("error").data(errJson));
                            emitter.complete();
                        } catch (Exception ignored) {
                            // already closed
                        }
                    }
                },
                () -> {
                    if (completed.compareAndSet(false, true)) {
                        try {
                            emitter.complete();
                        } catch (Exception ignored) {
                            // already closed
                        }
                    }
                }
        );
        subRef.set(sub);
        return emitter;
    }

    private String enrichAndCachePlaceCard(String rawJson, String modelId, String cacheKey, Duration ttl) {
        try {
            Map<String, Object> card = new LinkedHashMap<>(objectMapper.readValue(rawJson, MAP_TYPE));
            card.put("modelId", modelId);
            card.put("cacheHit", false);
            String enriched = objectMapper.writeValueAsString(card);
            if (cacheKey != null && ttl != null && redisTemplate != null) {
                try {
                    redisTemplate.opsForValue().set(cacheKey, enriched, ttl);
                } catch (Exception ex) {
                    log.debug("Failed to cache map place_card {}: {}", cacheKey, ex.getMessage());
                }
            }
            return enriched;
        } catch (Exception ex) {
            return rawJson;
        }
    }

    private String buildCardCacheKey(String poiId, Long userId, String preferenceText) {
        String cleanPoi = (poiId == null) ? "" : poiId.trim();
        if (cleanPoi.isEmpty()) {
            return null;
        }
        if (preferenceText == null || preferenceText.isBlank() || userId == null) {
            return MAP_CARD_CACHE_PREFIX + cleanPoi;
        }
        return MAP_CARD_CACHE_PREFIX + "u:" + userId + ":" + shortHash(preferenceText.trim()) + ":" + cleanPoi;
    }

    private String shortHash(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 6);
        } catch (Exception ex) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    private MapPlaceVO resolvePlaceDetail(String poiId, MapCityVO city, MapPlaceVO clientSnapshot) {
        if (clientSnapshot != null
                && clientSnapshot.getName() != null && !clientSnapshot.getName().isBlank()
                && (clientSnapshot.getLng() != 0.0 || clientSnapshot.getLat() != 0.0)) {
            if (clientSnapshot.getPoiId() == null || clientSnapshot.getPoiId().isBlank()) {
                clientSnapshot.setPoiId(poiId);
            }
            if (clientSnapshot.getCityCode() == null || clientSnapshot.getCityCode().isBlank()) {
                clientSnapshot.setCityCode(city.getCode());
            }
            return clientSnapshot;
        }
        return amapService.getPlaceDetail(poiId, city.getCode());
    }

    ResolvedLlm resolveLlmForMap(Long currentUserId, String freeProviderCode, String modelId) {
        if (currentUserId == null) {
            return freeDefaultProviderService.resolveFastMapProvider()
                    .map(f -> new ResolvedLlm(f.baseUrl(), f.apiKey(), f.modelId()))
                    .orElseThrow(() -> new BizException(ErrorCode.BAD_REQUEST, "未配置默认 AI 模型，请登录后在 API 设置中配置"));
        }

        if (freeProviderCode != null && !freeProviderCode.isBlank()) {
            if ("zhipu".equalsIgnoreCase(freeProviderCode.trim())
                    && freeDefaultProviderService.isSlowFreeReasoningModel(modelId)) {
                Optional<FreeDefaultProviderService.ResolvedFreeProvider> fast =
                        freeDefaultProviderService.resolveFastMapProvider();
                if (fast.isPresent()) {
                    return new ResolvedLlm(fast.get().baseUrl(), fast.get().apiKey(), fast.get().modelId());
                }
            }
            Optional<FreeDefaultProviderService.ResolvedFreeProvider> free =
                    freeDefaultProviderService.resolveDefaultProvider(freeProviderCode, modelId);
            if (free.isPresent()) {
                return new ResolvedLlm(free.get().baseUrl(), free.get().apiKey(), free.get().modelId());
            }
        }

        UserApiProviderService.DecryptedProviderConfig active =
                apiProviderService.resolveActiveProviderForUser(currentUserId);
        if (active != null) {
            String targetModel = (modelId != null && !modelId.isBlank()) ? modelId.trim() : active.defaultChatModel();
            if (targetModel != null && !targetModel.isBlank()) {
                return new ResolvedLlm(active.baseUrl(), active.apiKey(), targetModel);
            }
        }

        return freeDefaultProviderService.resolveFastMapProvider()
                .map(f -> new ResolvedLlm(f.baseUrl(), f.apiKey(), f.modelId()))
                .orElseThrow(() -> new BizException(ErrorCode.BAD_REQUEST, "请先配置可用模型 API"));
    }

    private String loadPreference(Long userId) {
        if (userId == null) {
            return null;
        }
        SysUser user = sysUserMapper.selectById(userId);
        return user != null ? user.getPreferenceText() : null;
    }

    private Map<String, Object> toPythonPlace(MapPlaceVO p, String cityName) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("poi_id", p.getPoiId() != null ? p.getPoiId() : "");
        m.put("city_code", p.getCityCode() != null ? p.getCityCode() : "");
        m.put("city_name", cityName != null ? cityName : "");
        m.put("place_type", "FOOD".equalsIgnoreCase(p.getPlaceType()) ? "FOOD" : "SPOT");
        m.put("name", p.getName() != null ? p.getName() : "");
        m.put("category", p.getCategory() != null ? p.getCategory() : "");
        m.put("lng", p.getLng());
        m.put("lat", p.getLat());
        m.put("address", p.getAddress() != null ? p.getAddress() : "");
        m.put("district", p.getDistrict() != null ? p.getDistrict() : "");
        m.put("rating", p.getRating());
        m.put("avg_cost", p.getAvgCost() != null ? p.getAvgCost() : "");
        m.put("open_hours", p.getOpenHours() != null ? p.getOpenHours() : "");
        m.put("tel", p.getTel() != null ? p.getTel() : "");
        m.put("distance_meters", p.getDistanceMeters());
        return m;
    }

    private Map<String, Object> toPythonWeather(MapWeatherVO w) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (w == null) {
            return m;
        }
        m.put("city", w.getCity() != null ? w.getCity() : "");
        m.put("weather", w.getWeather() != null ? w.getWeather() : "");
        m.put("temperature", w.getTemperature() != null ? w.getTemperature() : "");
        m.put("wind_direction", w.getWindDirection() != null ? w.getWindDirection() : "");
        m.put("wind_power", w.getWindPower() != null ? w.getWindPower() : "");
        return m;
    }

    record ResolvedLlm(String baseUrl, String apiKey, String modelId) {
    }
}
