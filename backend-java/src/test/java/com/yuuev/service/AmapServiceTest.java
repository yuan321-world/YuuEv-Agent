package com.yuuev.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.config.AppProperties;
import com.yuuev.vo.MapCityVO;
import com.yuuev.vo.MapPlaceVO;
import com.yuuev.vo.MapPlacesResponseVO;
import com.yuuev.vo.MapWeatherVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AmapServiceTest {

    private WebClient amapWebClient;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ObjectMapper objectMapper;
    private AmapService amapService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        amapWebClient = mock(WebClient.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        objectMapper = new ObjectMapper();

        AppProperties props = new AppProperties();
        props.getAmap().setWebApiKey("test-amap-web-key-32chars");
        amapService = new AmapService(amapWebClient, redisTemplate, props, objectMapper);
    }

    @Test
    void explorePlacesReturnsCachedWeatherAndPoisWithoutCallingAmap() throws Exception {
        MapWeatherVO cachedWeather = MapWeatherVO.builder()
                .city("南京市")
                .adcode("320100")
                .weather("晴")
                .temperature("12")
                .build();
        List<MapPlaceVO> cachedPois = List.of(
                MapPlaceVO.builder()
                        .poiId("B001907TGR")
                        .cityCode("nanjing")
                        .placeType("SPOT")
                        .name("南京博物院")
                        .lng(118.825064)
                        .lat(32.040802)
                        .rating(4.9)
                        .build()
        );
        when(valueOps.get("yuuev:amap:weather:320100"))
                .thenReturn(objectMapper.writeValueAsString(cachedWeather));
        when(valueOps.get(startsWith("yuuev:amap:poi:")))
                .thenReturn(objectMapper.writeValueAsString(cachedPois));

        MapPlacesResponseVO resp = amapService.explorePlaces("nanjing", "spot", "");

        assertThat(resp.isCacheHit()).isTrue();
        assertThat(resp.getWeather().isCacheHit()).isTrue();
        assertThat(resp.getWeather().getWeather()).isEqualTo("晴");
        assertThat(resp.getPlaces()).hasSize(1);
        assertThat(resp.getPlaces().get(0).getName()).isEqualTo("南京博物院");
        verifyNoInteractions(amapWebClient);
    }

    @Test
    void parsePoiNodeExtractsCoordinatesTypeCostAndPhotos() throws Exception {
        String sampleJson = """
                {
                  "id": "B0FFG82K1P",
                  "name": "李记清真馆",
                  "type": "餐饮服务;中餐厅;清真菜馆",
                  "typecode": "050111",
                  "address": "打钉巷1号",
                  "adname": "秦淮区",
                  "location": "118.781234,32.025678",
                  "biz_ext": {
                    "rating": "4.8",
                    "cost": "36.00",
                    "open_time": "06:30-19:30"
                  },
                  "photos": [
                    { "url": "https://img.example.com/1.jpg" }
                  ]
                }
                """;
        JsonNode node = objectMapper.readTree(sampleJson);
        MapPlaceVO vo = amapService.parsePoiNode(node, "nanjing", null);

        assertThat(vo).isNotNull();
        assertThat(vo.getPoiId()).isEqualTo("B0FFG82K1P");
        assertThat(vo.getPlaceType()).isEqualTo("FOOD");
        assertThat(vo.getCategory()).isEqualTo("清真菜馆");
        assertThat(vo.getRating()).isEqualTo(4.8);
        assertThat(vo.getAvgCost()).isEqualTo("人均 ¥36");
        assertThat(vo.getOpenHours()).isEqualTo("06:30-19:30");
        assertThat(vo.getPhotos()).containsExactly("https://img.example.com/1.jpg");
    }

    @Test
    void resolveCitySupportsCodeAdcodeAndChineseName() {
        MapCityVO byName = amapService.resolveCity("成都");
        assertThat(byName.getCode()).isEqualTo("chengdu");
        assertThat(byName.getAdcode()).isEqualTo("510100");

        MapCityVO byAdcode = amapService.resolveCity("310100");
        assertThat(byAdcode.getCode()).isEqualTo("shanghai");
        assertThat(byAdcode.getAdcode()).isEqualTo("310000");

        MapCityVO shanghai = amapService.resolveCity("shanghai");
        assertThat(shanghai.getAdcode()).isEqualTo("310000");
        assertThat(amapService.resolveCity("beijing").getAdcode()).isEqualTo("110000");
        assertThat(amapService.resolveCity("chongqing").getAdcode()).isEqualTo("500000");
        assertThat(AmapService.normalizeAdcode("120100")).isEqualTo("120000");
    }

    @Test
    void resolveCityUsesCachedDistrictEntryByAdcodeWithoutCallingAmap() throws Exception {
        MapCityVO xiamen = MapCityVO.builder()
                .code("350200")
                .name("厦门市")
                .adcode("350200")
                .centerLng(118.08891)
                .centerLat(24.479627)
                .build();
        when(valueOps.get("yuuev:amap:city:350200"))
                .thenReturn(objectMapper.writeValueAsString(xiamen));

        MapCityVO resolved = amapService.resolveCity("350200");

        assertThat(resolved.getName()).isEqualTo("厦门市");
        assertThat(resolved.getAdcode()).isEqualTo("350200");
        verifyNoInteractions(amapWebClient);
    }
}
