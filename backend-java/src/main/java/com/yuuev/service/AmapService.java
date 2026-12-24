package com.yuuev.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.vo.MapCityVO;
import com.yuuev.vo.MapPlaceVO;
import com.yuuev.vo.MapPlacesResponseVO;
import com.yuuev.vo.MapWeatherVO;
import com.yuuev.vo.RouteLegVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.net.URI;
import org.springframework.web.util.UriBuilder;

@Slf4j
@Service
public class AmapService {

    public static final String WEATHER_CACHE_PREFIX = "yuuev:amap:weather:";
    public static final String POI_CACHE_PREFIX = "yuuev:amap:poi:";
    public static final String CITY_CACHE_PREFIX = "yuuev:amap:city:";
    public static final Duration WEATHER_TTL = Duration.ofMinutes(30);
    public static final Duration POI_TTL = Duration.ofHours(24);
    public static final Duration CITY_TTL = Duration.ofDays(7);

    private static final TypeReference<List<MapPlaceVO>> PLACE_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<MapCityVO>> CITY_LIST_TYPE = new TypeReference<>() {};

    private static final Map<String, String> MUNICIPALITY_ADCODE_ALIAS = Map.of(
            "110100", "110000",
            "110200", "110000",
            "120100", "120000",
            "120200", "120000",
            "310100", "310000",
            "310200", "310000",
            "500100", "500000",
            "500200", "500000"
    );

    private static final List<MapCityVO> SUPPORTED_CITIES = List.of(
            MapCityVO.builder().code("nanjing").name("南京").adcode("320100").centerLng(118.796877).centerLat(32.060255).build(),
            MapCityVO.builder().code("shanghai").name("上海").adcode("310000").centerLng(121.473701).centerLat(31.230416).build(),
            MapCityVO.builder().code("chengdu").name("成都").adcode("510100").centerLng(104.066541).centerLat(30.572269).build(),
            MapCityVO.builder().code("beijing").name("北京").adcode("110000").centerLng(116.407526).centerLat(39.904030).build(),
            MapCityVO.builder().code("hangzhou").name("杭州").adcode("330100").centerLng(120.155070).centerLat(30.274085).build(),
            MapCityVO.builder().code("xian").name("西安").adcode("610100").centerLng(108.939770).centerLat(34.341574).build(),
            MapCityVO.builder().code("chongqing").name("重庆").adcode("500000").centerLng(106.551556).centerLat(29.563009).build(),
            MapCityVO.builder().code("suzhou").name("苏州").adcode("320500").centerLng(120.585315).centerLat(31.298886).build(),
            MapCityVO.builder().code("guangzhou").name("广州").adcode("440100").centerLng(113.264385).centerLat(23.129112).build(),
            MapCityVO.builder().code("shenzhen").name("深圳").adcode("440300").centerLng(114.057868).centerLat(22.543099).build()
    );

    private final WebClient amapWebClient;
    private final StringRedisTemplate redisTemplate;
    private final AppProperties properties;
    private final ObjectMapper objectMapper;

    public AmapService(
            @Qualifier("amapWebClient") WebClient amapWebClient,
            StringRedisTemplate redisTemplate,
            AppProperties properties,
            ObjectMapper objectMapper
    ) {
        this.amapWebClient = amapWebClient;
        this.redisTemplate = redisTemplate;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public List<MapCityVO> listCities() {
        return SUPPORTED_CITIES;
    }

    public List<MapCityVO> searchCities(String query) {
        if (query == null || query.isBlank()) {
            return SUPPORTED_CITIES;
        }
        String trimmed = query.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        Map<String, MapCityVO> merged = new LinkedHashMap<>();

        for (MapCityVO city : SUPPORTED_CITIES) {
            if (city.getName().contains(trimmed)
                    || city.getCode().toLowerCase(Locale.ROOT).contains(lower)
                    || city.getAdcode().equals(trimmed)) {
                merged.put(city.getAdcode(), city);
            }
        }

        String cacheKey = POI_CACHE_PREFIX + shortHash("district:" + lower);
        List<MapCityVO> remote = null;
        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null && !cached.isBlank()) {
            try {
                remote = objectMapper.readValue(cached, CITY_LIST_TYPE);
            } catch (JsonProcessingException ignored) {
                remote = null;
            }
        }

        if (remote == null) {
            remote = fetchDistrictsFromAmap(trimmed);
            if (!remote.isEmpty()) {
                writeCache(cacheKey, remote, POI_TTL);
                for (MapCityVO item : remote) {
                    writeCache(CITY_CACHE_PREFIX + item.getAdcode(), item, CITY_TTL);
                }
            }
        }

        for (MapCityVO item : remote) {
            merged.putIfAbsent(item.getAdcode(), item);
        }
        return new ArrayList<>(merged.values()).stream().limit(12).toList();
    }

    public MapCityVO resolveCity(String cityParam) {
        if (cityParam == null || cityParam.isBlank()) {
            return SUPPORTED_CITIES.get(0);
        }
        String trimmed = normalizeAdcode(cityParam.trim());
        String key = trimmed.toLowerCase(Locale.ROOT);
        for (MapCityVO city : SUPPORTED_CITIES) {
            if (city.getCode().equalsIgnoreCase(key)
                    || city.getAdcode().equalsIgnoreCase(key)
                    || city.getName().equals(trimmed)
                    || (city.getName() + "市").equals(trimmed)) {
                return city;
            }
        }

        String cachedCity = redisTemplate.opsForValue().get(CITY_CACHE_PREFIX + trimmed);
        if (cachedCity != null && !cachedCity.isBlank()) {
            try {
                MapCityVO vo = objectMapper.readValue(cachedCity, MapCityVO.class);
                String normalizedAdcode = normalizeAdcode(vo.getAdcode());
                vo.setAdcode(normalizedAdcode);
                if (MUNICIPALITY_ADCODE_ALIAS.containsKey(vo.getCode())) {
                    vo.setCode(normalizedAdcode);
                }
                return vo;
            } catch (JsonProcessingException ignored) {
                // Fall through to lookup
            }
        }

        List<MapCityVO> matched = searchCities(trimmed);
        if (!matched.isEmpty()) {
            return matched.get(0);
        }
        return SUPPORTED_CITIES.get(0);
    }

    private List<MapCityVO> fetchDistrictsFromAmap(String keywords) {
        String webKey = properties.getAmap().getWebApiKey();
        if (webKey == null || webKey.isBlank() || webKey.startsWith("your_")) {
            return List.of();
        }
        try {
            JsonNode root = callAmapJson(uriBuilder -> uriBuilder
                    .path("/v3/config/district")
                    .queryParam("key", webKey.trim())
                    .queryParam("keywords", keywords)
                    .queryParam("subdistrict", "0")
                    .queryParam("extensions", "base")
                    .build(), Duration.ofSeconds(8));
            JsonNode districts = root.path("districts");
            if (!"1".equals(root.path("status").asText()) || !districts.isArray()) {
                return List.of();
            }

            List<MapCityVO> cities = new ArrayList<>();
            List<MapCityVO> fallbacks = new ArrayList<>();
            for (JsonNode node : districts) {
                String level = textOr(node, "level", "");
                if ("country".equals(level) || "street".equals(level)) {
                    continue;
                }
                String adcode = textOr(node, "adcode", "");
                if (MUNICIPALITY_ADCODE_ALIAS.containsKey(adcode)) {
                    // Amap returns pseudo-city entries like "上海城区 (310100)" / "北京城区 (110100)"
                    // which break /v3/place/text citylimit; keep the real municipality adcode (310000/110000/120000/500000).
                    continue;
                }
                String name = textOr(node, "name", "");
                String center = textOr(node, "center", "");
                if (adcode.isBlank() || name.isBlank() || !center.contains(",")) {
                    continue;
                }
                String[] coords = center.split(",");
                double lng;
                double lat;
                try {
                    lng = Double.parseDouble(coords[0].trim());
                    lat = Double.parseDouble(coords[1].trim());
                } catch (NumberFormatException ex) {
                    continue;
                }
                MapCityVO vo = MapCityVO.builder()
                        .code(adcode)
                        .name(name)
                        .adcode(adcode)
                        .centerLng(lng)
                        .centerLat(lat)
                        .build();
                boolean isMunicipality = "110000".equals(adcode)
                        || "120000".equals(adcode)
                        || "310000".equals(adcode)
                        || "500000".equals(adcode);
                if ("city".equals(level) || isMunicipality) {
                    cities.add(vo);
                } else {
                    fallbacks.add(vo);
                }
            }
            cities.addAll(fallbacks);
            return cities;
        } catch (Exception ex) {
            log.warn("Amap district lookup failed for {}: {}", keywords, ex.getMessage());
            return List.of();
        }
    }

    public MapPlacesResponseVO explorePlaces(String cityParam, String typeParam, String query) {
        MapCityVO city = resolveCity(cityParam);
        String normalizedType = normalizeType(typeParam);
        String normalizedQuery = (query == null) ? "" : query.trim();

        MapWeatherVO weather = getCityWeather(city);
        String cacheKey = POI_CACHE_PREFIX + shortHash("places:" + city.getAdcode() + ":" + normalizedType + ":" + normalizedQuery);

        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null && !cached.isBlank()) {
            try {
                List<MapPlaceVO> cachedList = objectMapper.readValue(cached, PLACE_LIST_TYPE);
                return MapPlacesResponseVO.builder()
                        .city(city)
                        .weather(weather)
                        .places(cachedList)
                        .total(cachedList.size())
                        .cacheHit(true)
                        .build();
            } catch (JsonProcessingException ignored) {
                // Fall through to refresh cache
            }
        }

        List<MapPlaceVO> places = fetchPlacesFromAmap(city, normalizedType, normalizedQuery);
        if (!places.isEmpty()) {
            writeCache(cacheKey, places, POI_TTL);
        }

        return MapPlacesResponseVO.builder()
                .city(city)
                .weather(weather)
                .places(places)
                .total(places.size())
                .cacheHit(false)
                .build();
    }

    public MapWeatherVO getCityWeather(MapCityVO city) {
        String cacheKey = WEATHER_CACHE_PREFIX + city.getAdcode();
        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null && !cached.isBlank()) {
            try {
                MapWeatherVO vo = objectMapper.readValue(cached, MapWeatherVO.class);
                vo.setCacheHit(true);
                return vo;
            } catch (JsonProcessingException ignored) {
                // Refresh from Amap
            }
        }

        String webKey = requireWebKey();
        try {
            JsonNode root = callAmapJson(uriBuilder -> uriBuilder
                    .path("/v3/weather/weatherInfo")
                    .queryParam("key", webKey)
                    .queryParam("city", city.getAdcode())
                    .queryParam("extensions", "base")
                    .build(), Duration.ofSeconds(8));
            if (!"1".equals(root.path("status").asText())) {
                log.warn("Amap weather returned non-ok status: {}", root.path("info").asText());
                return fallbackWeather(city);
            }
            JsonNode lives = root.path("lives");
            if (!lives.isArray() || lives.isEmpty()) {
                return fallbackWeather(city);
            }
            JsonNode live = lives.get(0);
            MapWeatherVO vo = MapWeatherVO.builder()
                    .city(textOr(live, "city", city.getName()))
                    .adcode(textOr(live, "adcode", city.getAdcode()))
                    .weather(textOr(live, "weather", "未知"))
                    .temperature(textOr(live, "temperature", "--"))
                    .windDirection(textOr(live, "winddirection", ""))
                    .windPower(textOr(live, "windpower", ""))
                    .humidity(textOr(live, "humidity", ""))
                    .reportTime(textOr(live, "reporttime", ""))
                    .cacheHit(false)
                    .build();
            writeCache(cacheKey, vo, WEATHER_TTL);
            return vo;
        } catch (Exception ex) {
            log.warn("Amap weather call failed for {}: {}", city.getAdcode(), ex.getMessage());
            return fallbackWeather(city);
        }
    }

    public MapPlaceVO getPlaceDetail(String poiId, String cityParam) {
        if (poiId == null || poiId.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "POI ID 不能为空");
        }
        String cacheKey = POI_CACHE_PREFIX + shortHash("detail:" + poiId.trim());
        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null && !cached.isBlank()) {
            try {
                return objectMapper.readValue(cached, MapPlaceVO.class);
            } catch (JsonProcessingException ignored) {
                // Refresh
            }
        }

        String webKey = requireWebKey();
        try {
            JsonNode root = callAmapJson(uriBuilder -> uriBuilder
                    .path("/v3/place/detail")
                    .queryParam("key", webKey)
                    .queryParam("id", poiId.trim())
                    .build(), Duration.ofSeconds(10));
            JsonNode pois = root.path("pois");
            if (!"1".equals(root.path("status").asText()) || !pois.isArray() || pois.isEmpty()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "未在高德地图中找到该地点详情");
            }
            MapCityVO city = resolveCity(cityParam);
            MapPlaceVO place = parsePoiNode(pois.get(0), city.getCode(), null);
            if (place == null) {
                throw new BizException(ErrorCode.BAD_REQUEST, "地点坐标数据无效");
            }
            writeCache(cacheKey, place, POI_TTL);
            return place;
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Amap detail query failed for {}: {}", poiId, ex.getMessage());
            throw new BizException(ErrorCode.UPSTREAM_ERROR, "查询高德地点详情失败，请稍后重试");
        }
    }

    public List<MapPlaceVO> getNearbyPlaces(double lng, double lat, String cityCode, String excludePoiId) {
        String loc = String.format(Locale.ROOT, "%.6f,%.6f", lng, lat);
        String cacheKey = POI_CACHE_PREFIX + shortHash("around:" + loc);
        String cached = redisTemplate.opsForValue().get(cacheKey);
        List<MapPlaceVO> list = null;
        if (cached != null && !cached.isBlank()) {
            try {
                list = objectMapper.readValue(cached, PLACE_LIST_TYPE);
            } catch (JsonProcessingException ignored) {
                list = null;
            }
        }

        if (list == null) {
            String webKey = requireWebKey();
            list = new ArrayList<>();
            try {
                JsonNode root = callAmapJson(uriBuilder -> uriBuilder
                        .path("/v3/place/around")
                        .queryParam("key", webKey)
                        .queryParam("location", loc)
                        .queryParam("radius", "2500")
                        .queryParam("types", "110000|050000")
                        .queryParam("sortrule", "weight")
                        .queryParam("offset", "10")
                        .queryParam("extensions", "all")
                        .build(), Duration.ofSeconds(10));
                JsonNode pois = root.path("pois");
                if ("1".equals(root.path("status").asText()) && pois.isArray()) {
                    for (JsonNode node : pois) {
                        MapPlaceVO vo = parsePoiNode(node, cityCode, null);
                        if (vo != null) {
                            list.add(vo);
                        }
                    }
                }
                if (!list.isEmpty()) {
                    writeCache(cacheKey, list, POI_TTL);
                }
            } catch (Exception ex) {
                log.warn("Amap nearby query failed: {}", ex.getMessage());
            }
        }

        return list.stream()
                .filter(p -> excludePoiId == null || !excludePoiId.equals(p.getPoiId()))
                .limit(6)
                .toList();
    }

    public RouteLegVO planRouteLeg(MapPlaceVO from, MapPlaceVO to) {
        double straightMeters = haversineMeters(from.getLat(), from.getLng(), to.getLat(), to.getLng());
        String mode = straightMeters <= 1800.0 ? "walking" : "driving";
        String origin = String.format(Locale.ROOT, "%.6f,%.6f", from.getLng(), from.getLat());
        String dest = String.format(Locale.ROOT, "%.6f,%.6f", to.getLng(), to.getLat());

        String cacheKey = POI_CACHE_PREFIX + shortHash("route:" + mode + ":" + origin + "->" + dest);
        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null && !cached.isBlank()) {
            try {
                RouteLegVO vo = objectMapper.readValue(cached, RouteLegVO.class);
                vo.setFromPoiId(from.getPoiId());
                vo.setToPoiId(to.getPoiId());
                return vo;
            } catch (JsonProcessingException ignored) {
                // Refresh
            }
        }

        String webKey = requireWebKey();
        String path = "walking".equals(mode) ? "/v3/direction/walking" : "/v3/direction/driving";
        try {
            JsonNode root = callAmapJson(uriBuilder -> uriBuilder
                    .path(path)
                    .queryParam("key", webKey)
                    .queryParam("origin", origin)
                    .queryParam("destination", dest)
                    .build(), Duration.ofSeconds(10));
            JsonNode paths = root.path("route").path("paths");
            if ("1".equals(root.path("status").asText()) && paths.isArray() && !paths.isEmpty()) {
                JsonNode best = paths.get(0);
                int distance = best.path("distance").asInt((int) Math.round(straightMeters));
                int durationSec = best.path("duration").asInt(Math.max(300, (int) Math.round(straightMeters / 1.2)));
                List<double[]> polyline = extractPolyline(best.path("steps"));
                if (polyline.isEmpty()) {
                    polyline = List.of(
                            new double[]{from.getLng(), from.getLat()},
                            new double[]{to.getLng(), to.getLat()}
                    );
                }
                RouteLegVO leg = RouteLegVO.builder()
                        .fromPoiId(from.getPoiId())
                        .toPoiId(to.getPoiId())
                        .mode(mode)
                        .distanceMeters(distance)
                        .durationMinutes(Math.max(1, (int) Math.round(durationSec / 60.0)))
                        .polyline(polyline)
                        .build();
                writeCache(cacheKey, leg, POI_TTL);
                return leg;
            }
        } catch (Exception ex) {
            log.warn("Amap route leg failed ({} -> {}): {}", from.getName(), to.getName(), ex.getMessage());
        }

        int estMinutes = "walking".equals(mode)
                ? Math.max(3, (int) Math.round(straightMeters / 75.0))
                : Math.max(5, (int) Math.round(straightMeters / 450.0));
        return RouteLegVO.builder()
                .fromPoiId(from.getPoiId())
                .toPoiId(to.getPoiId())
                .mode(mode)
                .distanceMeters((int) Math.round(straightMeters))
                .durationMinutes(estMinutes)
                .polyline(List.of(
                        new double[]{from.getLng(), from.getLat()},
                        new double[]{to.getLng(), to.getLat()}
                ))
                .build();
    }

    private List<MapPlaceVO> fetchPlacesFromAmap(MapCityVO city, String type, String query) {
        if (query.isBlank() && "all".equals(type)) {
            List<MapPlaceVO> spots = callAmapTextSearch(city, "热门景点 地标", "110000", 10, "SPOT");
            List<MapPlaceVO> foods = callAmapTextSearch(city, "特色美食 必吃餐厅", "050000", 10, "FOOD");
            return interleaveUnique(spots, foods);
        }

        String typesParam = "";
        String forcedType = null;
        String keywords = query;
        if ("spot".equals(type)) {
            typesParam = "110000";
            forcedType = "SPOT";
            if (keywords.isBlank()) {
                keywords = "热门景点 地标";
            }
        } else if ("food".equals(type)) {
            typesParam = "050000";
            forcedType = "FOOD";
            if (keywords.isBlank()) {
                keywords = "特色美食 必吃餐厅";
            }
        }
        return callAmapTextSearch(city, keywords, typesParam, 18, forcedType);
    }

    private List<MapPlaceVO> callAmapTextSearch(
            MapCityVO city,
            String keywords,
            String typesParam,
            int offset,
            String forcedType
    ) {
        String webKey = requireWebKey();
        try {
            JsonNode root = callAmapJson(uriBuilder -> {
                var b = uriBuilder
                        .path("/v3/place/text")
                        .queryParam("key", webKey)
                        .queryParam("keywords", keywords)
                        .queryParam("city", city.getAdcode())
                        .queryParam("citylimit", "true")
                        .queryParam("offset", String.valueOf(offset))
                        .queryParam("page", "1")
                        .queryParam("extensions", "all");
                if (typesParam != null && !typesParam.isBlank()) {
                    b.queryParam("types", typesParam);
                }
                return b.build();
            }, Duration.ofSeconds(10));
            if (!"1".equals(root.path("status").asText())) {
                log.warn("Amap text search failed: {} (infocode={})", root.path("info").asText(), root.path("infocode").asText());
                throw new BizException(ErrorCode.UPSTREAM_ERROR, "高德地图 POI 查询失败：" + root.path("info").asText());
            }

            JsonNode pois = root.path("pois");
            List<MapPlaceVO> results = new ArrayList<>();
            List<MapPlaceVO> allParsed = new ArrayList<>();
            if (pois.isArray()) {
                for (JsonNode node : pois) {
                    MapPlaceVO parsed = parsePoiNode(node, city.getCode(), forcedType);
                    if (parsed != null) {
                        allParsed.add(parsed);
                        if (isWithinCityVicinity(city, parsed)) {
                            results.add(parsed);
                        }
                    }
                }
            }
            return results.isEmpty() ? allParsed : results;
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Amap text search error: {}", ex.getMessage());
            throw new BizException(ErrorCode.UPSTREAM_ERROR, "调用高德地图服务失败，请检查网络与 AMAP_WEB_API_KEY");
        }
    }

    MapPlaceVO parsePoiNode(JsonNode node, String cityCode, String forcedType) {
        String poiId = textOr(node, "id", "");
        String name = textOr(node, "name", "");
        String loc = textOr(node, "location", "");
        if (poiId.isBlank() || name.isBlank() || !loc.contains(",")) {
            return null;
        }

        String[] parts = loc.split(",");
        double lng;
        double lat;
        try {
            lng = Double.parseDouble(parts[0].trim());
            lat = Double.parseDouble(parts[1].trim());
        } catch (NumberFormatException ex) {
            return null;
        }

        String typeCode = textOr(node, "typecode", "");
        String placeType = forcedType != null ? forcedType : (typeCode.startsWith("05") ? "FOOD" : "SPOT");
        String rawType = textOr(node, "type", "");
        String category = simplifyCategory(rawType, placeType);

        JsonNode bizExt = node.path("biz_ext");
        Double rating = parseDoubleOrNull(textOr(bizExt, "rating", ""));
        String rawCost = textOr(bizExt, "cost", "");
        String avgCost = formatCost(rawCost, placeType);
        String openHours = textOr(bizExt, "open_time", "");
        if (openHours.isBlank()) {
            openHours = textOr(bizExt, "opentime2", "");
        }

        List<String> photos = new ArrayList<>();
        JsonNode photosNode = node.path("photos");
        if (photosNode.isArray()) {
            for (int i = 0; i < Math.min(3, photosNode.size()); i++) {
                String url = textOr(photosNode.get(i), "url", "");
                if (!url.isBlank()) {
                    photos.add(url);
                }
            }
        }

        Integer distanceMeters = null;
        String distText = textOr(node, "distance", "");
        if (!distText.isBlank()) {
            try {
                distanceMeters = (int) Math.round(Double.parseDouble(distText));
            } catch (NumberFormatException ignored) {
                // ignore
            }
        }

        return MapPlaceVO.builder()
                .poiId(poiId)
                .cityCode(cityCode)
                .placeType(placeType)
                .name(name)
                .category(category)
                .lng(lng)
                .lat(lat)
                .address(textOr(node, "address", ""))
                .district(textOr(node, "adname", ""))
                .rating(rating)
                .avgCost(avgCost)
                .openHours(openHours)
                .tel(textOr(node, "tel", ""))
                .photos(photos)
                .distanceMeters(distanceMeters)
                .saved(false)
                .build();
    }

    private List<MapPlaceVO> interleaveUnique(List<MapPlaceVO> a, List<MapPlaceVO> b) {
        Map<String, MapPlaceVO> dedup = new LinkedHashMap<>();
        int max = Math.max(a.size(), b.size());
        for (int i = 0; i < max; i++) {
            if (i < a.size()) {
                dedup.putIfAbsent(a.get(i).getPoiId(), a.get(i));
            }
            if (i < b.size()) {
                dedup.putIfAbsent(b.get(i).getPoiId(), b.get(i));
            }
        }
        return new ArrayList<>(dedup.values());
    }

    private List<double[]> extractPolyline(JsonNode stepsNode) {
        List<double[]> points = new ArrayList<>();
        if (!stepsNode.isArray()) {
            return points;
        }
        for (JsonNode step : stepsNode) {
            String poly = textOr(step, "polyline", "");
            if (poly.isBlank()) {
                continue;
            }
            for (String pair : poly.split(";")) {
                String[] coords = pair.split(",");
                if (coords.length != 2) {
                    continue;
                }
                try {
                    double lng = Double.parseDouble(coords[0].trim());
                    double lat = Double.parseDouble(coords[1].trim());
                    if (points.isEmpty()
                            || points.get(points.size() - 1)[0] != lng
                            || points.get(points.size() - 1)[1] != lat) {
                        points.add(new double[]{lng, lat});
                    }
                } catch (NumberFormatException ignored) {
                    // skip invalid point
                }
            }
        }
        return points;
    }

    private JsonNode callAmapJson(Function<UriBuilder, URI> uriBuilderFn, Duration timeout) throws JsonProcessingException {
        JsonNode root = objectMapper.createObjectNode();
        for (int attempt = 0; attempt < 3; attempt++) {
            String raw = amapWebClient.get()
                    .uri(uriBuilderFn)
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(timeout)
                    .block();
            root = objectMapper.readTree(raw != null ? raw : "{}");
            if ("1".equals(root.path("status").asText())) {
                return root;
            }
            String infocode = root.path("infocode").asText("");
            String info = root.path("info").asText("");
            boolean qpsLimited = "10021".equals(infocode) || info.toUpperCase(Locale.ROOT).contains("QPS");
            if (!qpsLimited || attempt == 2) {
                return root;
            }
            try {
                Thread.sleep(450L * (attempt + 1));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return root;
            }
        }
        return root;
    }

    private String requireWebKey() {
        String key = properties.getAmap().getWebApiKey();
        if (key == null || key.isBlank() || key.startsWith("your_")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "尚未配置高德 Web 服务 Key（AMAP_WEB_API_KEY）");
        }
        return key.trim();
    }

    private String normalizeType(String typeParam) {
        if (typeParam == null || typeParam.isBlank()) {
            return "all";
        }
        String lower = typeParam.trim().toLowerCase(Locale.ROOT);
        if ("spot".equals(lower) || "food".equals(lower)) {
            return lower;
        }
        return "all";
    }

    private String simplifyCategory(String rawType, String placeType) {
        if (rawType == null || rawType.isBlank()) {
            return "FOOD".equals(placeType) ? "餐厅美食" : "风景名胜";
        }
        String[] segments = rawType.split(";");
        String tail = segments[segments.length - 1].trim();
        return tail.isBlank() ? ("FOOD".equals(placeType) ? "餐厅美食" : "风景名胜") : tail;
    }

    private String formatCost(String rawCost, String placeType) {
        Double val = parseDoubleOrNull(rawCost);
        if (val == null || val <= 0) {
            return "";
        }
        long rounded = Math.round(val);
        return "FOOD".equals(placeType) ? "人均 ¥" + rounded : "参考 ¥" + rounded;
    }

    private Double parseDoubleOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String textOr(JsonNode parent, String field, String fallback) {
        if (parent == null || parent.isMissingNode()) {
            return fallback;
        }
        JsonNode child = parent.path(field);
        if (child.isMissingNode() || child.isNull() || child.isArray()) {
            return fallback;
        }
        String val = child.asText("").trim();
        return val.isEmpty() ? fallback : val;
    }

    private MapWeatherVO fallbackWeather(MapCityVO city) {
        return MapWeatherVO.builder()
                .city(city.getName())
                .adcode(city.getAdcode())
                .weather("暂无实时数据")
                .temperature("--")
                .cacheHit(false)
                .build();
    }

    private void writeCache(String key, Object value, Duration ttl) {
        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value), ttl);
        } catch (Exception ex) {
            log.debug("Failed to write Amap Redis cache {}: {}", key, ex.getMessage());
        }
    }

    private String shortHash(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 10);
        } catch (Exception ex) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    static String normalizeAdcode(String raw) {
        if (raw == null) {
            return "";
        }
        return MUNICIPALITY_ADCODE_ALIAS.getOrDefault(raw, raw);
    }

    private boolean isWithinCityVicinity(MapCityVO city, MapPlaceVO place) {
        if (city == null || (city.getCenterLng() == 0.0 && city.getCenterLat() == 0.0)) {
            return true;
        }
        return haversineMeters(city.getCenterLat(), city.getCenterLng(), place.getLat(), place.getLng()) <= 180_000.0;
    }

    private double haversineMeters(double lat1, double lng1, double lat2, double lng2) {
        double r = 6371000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
