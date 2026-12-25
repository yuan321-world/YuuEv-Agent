package com.yuuev.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.config.AppProperties;
import com.yuuev.dto.MapExploreRequest;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.MapCityVO;
import com.yuuev.vo.MapPlaceVO;
import com.yuuev.vo.MapWeatherVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MapAgentServiceTest {

    private AmapService amapService;
    private UserApiProviderService apiProviderService;
    private FreeDefaultProviderService freeDefaultProviderService;
    private ExtensionService extensionService;
    private SysUserMapper sysUserMapper;
    private PythonEngineClient pythonEngineClient;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ObjectMapper objectMapper;
    private MapAgentService mapAgentService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        amapService = mock(AmapService.class);
        apiProviderService = mock(UserApiProviderService.class);
        extensionService = mock(ExtensionService.class);
        when(extensionService.isPluginEnabled(any(), anyString())).thenReturn(true);
        sysUserMapper = mock(SysUserMapper.class);
        pythonEngineClient = mock(PythonEngineClient.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        objectMapper = new ObjectMapper();

        AppProperties props = new AppProperties();
        props.getFreeProviders().getZhipu().setApiKey("zhipu-real-key-test");
        props.getFreeProviders().getZhipu().setModels("glm-4.5-flash,glm-4-flash");
        freeDefaultProviderService = new FreeDefaultProviderService(props);

        mapAgentService = new MapAgentService(
                amapService,
                apiProviderService,
                freeDefaultProviderService,
                extensionService,
                sysUserMapper,
                pythonEngineClient,
                redisTemplate,
                objectMapper
        );
    }

    @Test
    void routesGuestAndSlowZhipuDefaultToFastMapModel() {
        MapAgentService.ResolvedLlm guestLlm = mapAgentService.resolveLlmForMap(null, null, null);
        assertThat(guestLlm.modelId()).isEqualTo(FreeDefaultProviderService.FAST_ZHIPU_MAP_MODEL);

        MapAgentService.ResolvedLlm loggedInSlowZhipu = mapAgentService.resolveLlmForMap(10L, "zhipu", "glm-4.5-flash");
        assertThat(loggedInSlowZhipu.modelId()).isEqualTo(FreeDefaultProviderService.FAST_ZHIPU_MAP_MODEL);

        when(apiProviderService.resolveActiveProviderForUser(10L))
                .thenReturn(new UserApiProviderService.DecryptedProviderConfig(
                        1L, "DeepSeek", "https://api.deepseek.com/v1", "sk-custom-key", "deepseek-chat", null
                ));
        MapAgentService.ResolvedLlm customLlm = mapAgentService.resolveLlmForMap(10L, null, "deepseek-chat");
        assertThat(customLlm.modelId()).isEqualTo("deepseek-chat");
        assertThat(customLlm.baseUrl()).isEqualTo("https://api.deepseek.com/v1");
    }

    @Test
    void returnsCachedCardImmediatelyWithoutCallingPythonWhenNotForceRefresh() throws Exception {
        String cachedCard = objectMapper.writeValueAsString(Map.of(
                "recommendReasons", List.of("千年古刹"),
                "mustItems", List.of("大悲殿"),
                "pitfalls", List.of("提前预约"),
                "tips", List.of("上午去"),
                "sources", List.of(Map.of("label", "高德地图 POI 实况", "url", "")),
                "modelId", "glm-4-flash-250414"
        ));
        when(valueOps.get("yuuev:map:card:v2:B025003QZU")).thenReturn(cachedCard);

        MapExploreRequest req = new MapExploreRequest();
        req.setCityCode("350200");
        req.setForceRefresh(false);

        SseEmitter emitter = mapAgentService.explorePlaceStream(null, "B025003QZU", req);
        assertThat(emitter).isNotNull();
        verifyNoInteractions(pythonEngineClient);
        verifyNoInteractions(amapService);
    }

    @Test
    void bypassesRedisCacheWhenForceRefreshIsTrue() {
        MapCityVO city = MapCityVO.builder()
                .code("350200").name("厦门市").adcode("350200").centerLng(118.08).centerLat(24.47).build();
        MapPlaceVO place = MapPlaceVO.builder()
                .poiId("B025003QZU").cityCode("350200").placeType("SPOT").name("南普陀寺").lng(118.09).lat(24.44).build();
        when(amapService.resolveCity("350200")).thenReturn(city);
        when(amapService.getCityWeather(city)).thenReturn(MapWeatherVO.builder().city("厦门市").weather("晴").temperature("18").build());
        when(amapService.getNearbyPlaces(anyDouble(), anyDouble(), anyString(), anyString())).thenReturn(List.of());
        when(pythonEngineClient.streamMapExplore(any())).thenReturn(Flux.just(
                ServerSentEvent.<String>builder().event("done").data("{\"stopped\":false}").build()
        ));

        MapExploreRequest req = new MapExploreRequest();
        req.setCityCode("350200");
        req.setPlace(place);
        req.setForceRefresh(true);

        mapAgentService.explorePlaceStream(null, "B025003QZU", req);
        verify(pythonEngineClient).streamMapExplore(any());
    }
}
