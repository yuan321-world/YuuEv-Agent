package com.yuuev.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.PlanItineraryRequest;
import com.yuuev.entity.MapItinerary;
import com.yuuev.entity.MapSavedPlace;
import com.yuuev.mapper.MapItineraryMapper;
import com.yuuev.mapper.MapSavedPlaceMapper;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.MapCityVO;
import com.yuuev.vo.MapItineraryVO;
import com.yuuev.vo.RouteLegVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MapItineraryServiceTest {

    private AmapService amapService;
    private MapAgentService mapAgentService;
    private ItineraryConstraintValidator validator;
    private ExtensionService extensionService;
    private PythonEngineClient pythonEngineClient;
    private MapSavedPlaceMapper savedPlaceMapper;
    private MapItineraryMapper itineraryMapper;
    private SysUserMapper sysUserMapper;
    private ObjectMapper objectMapper;
    private MapItineraryService itineraryService;

    @BeforeEach
    void setUp() {
        amapService = mock(AmapService.class);
        mapAgentService = mock(MapAgentService.class);
        validator = new ItineraryConstraintValidator();
        extensionService = mock(ExtensionService.class);
        when(extensionService.isPluginEnabled(any(), any())).thenReturn(true);
        pythonEngineClient = mock(PythonEngineClient.class);
        savedPlaceMapper = mock(MapSavedPlaceMapper.class);
        itineraryMapper = mock(MapItineraryMapper.class);
        sysUserMapper = mock(SysUserMapper.class);
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

        itineraryService = new MapItineraryService(
                amapService,
                mapAgentService,
                validator,
                extensionService,
                pythonEngineClient,
                savedPlaceMapper,
                itineraryMapper,
                sysUserMapper,
                objectMapper
        );
    }

    @Test
    void triggersReflectionRetryOnClosedMuseumThenPersistsAndExportsMarkdown() {
        MapCityVO nanjing = MapCityVO.builder()
                .code("nanjing").name("南京").adcode("320100").centerLng(118.79).centerLat(32.06).build();
        when(amapService.resolveCity("nanjing")).thenReturn(nanjing);
        when(mapAgentService.resolveLlmForMap(any(), any(), any()))
                .thenReturn(new MapAgentService.ResolvedLlm("https://open.bigmodel.cn/api/paas/v4", "k", "glm-4-flash-250414"));

        MapSavedPlace p1 = saved("P1", "南京博物院", "SPOT", 118.825, 32.040, "周二至周日 09:00-17:00（周一闭馆）", "免费");
        MapSavedPlace p2 = saved("P2", "夫子庙", "SPOT", 118.788, 32.020, "00:00-24:00", "参考 ¥30");
        MapSavedPlace p3 = saved("P3", "李记清真馆", "FOOD", 118.781, 32.025, "06:30-19:30", "人均 ¥36");
        when(savedPlaceMapper.selectList(any())).thenReturn(List.of(p1, p2, p3));

        when(amapService.planRouteLeg(any(), any())).thenAnswer(inv -> {
            var from = inv.getArgument(0, com.yuuev.vo.MapPlaceVO.class);
            var to = inv.getArgument(1, com.yuuev.vo.MapPlaceVO.class);
            return RouteLegVO.builder()
                    .fromPoiId(from.getPoiId())
                    .toPoiId(to.getPoiId())
                    .mode("walking")
                    .distanceMeters(900)
                    .durationMinutes(12)
                    .polyline(List.of(new double[]{from.getLng(), from.getLat()}, new double[]{to.getLng(), to.getLat()}))
                    .build();
        });

        // Round 0: LLM mistakenly includes closed museum on Monday
        PythonEngineClient.PythonRoutePlanResponse round0 = new PythonEngineClient.PythonRoutePlanResponse(
                "南京一日游", List.of("P1", "P2", "P3"), List.of(),
                List.of(
                        new PythonEngineClient.PythonRoutePlanStop("P1", "南京博物院", 100, "参观"),
                        new PythonEngineClient.PythonRoutePlanStop("P2", "夫子庙", 90, "打卡"),
                        new PythonEngineClient.PythonRoutePlanStop("P3", "李记清真馆", 60, "锅贴")
                ),
                "初版", false
        );
        // Round 1: After Java hard-constraint feedback, LLM excludes P1 and plans P2 -> P3
        PythonEngineClient.PythonRoutePlanResponse round1 = new PythonEngineClient.PythonRoutePlanResponse(
                "南京周一避闭馆顺路游", List.of("P2", "P3"), List.of("P1"),
                List.of(
                        new PythonEngineClient.PythonRoutePlanStop("P2", "夫子庙", 90, "上午逛街区"),
                        new PythonEngineClient.PythonRoutePlanStop("P3", "李记清真馆", 60, "必点牛肉锅贴")
                ),
                "已避开周一闭馆的南京博物院", false
        );
        when(pythonEngineClient.planMapRoute(any())).thenReturn(round0, round1);
        when(itineraryMapper.insert(any(MapItinerary.class))).thenAnswer(inv -> {
            inv.getArgument(0, MapItinerary.class).setId(99L);
            return 1;
        });

        PlanItineraryRequest req = new PlanItineraryRequest();
        req.setCityCode("nanjing");
        req.setTravelDate("2026-12-28"); // Monday!
        req.setPoiIds(List.of("P1", "P2", "P3"));
        req.setStartTime("09:30");
        req.setMaxBudgetRmb(300);

        MapItineraryVO vo = itineraryService.planAndSaveItinerary(42L, req);

        verify(pythonEngineClient, times(2)).planMapRoute(any());
        verify(itineraryMapper, times(1)).insert(any(MapItinerary.class));
        assertThat(vo.getItineraryId()).isEqualTo(99L);
        assertThat(vo.getOrderedPoiIds()).containsExactly("P2", "P3");
        assertThat(vo.getConstraintReport().isPassed()).isTrue();
        assertThat(vo.getConstraintReport().getReplanRetries()).isEqualTo(1);
        assertThat(vo.getConstraintReport().getClosedDayConflicts()).isZero();
        assertThat(vo.getConstraintReport().getExcludedPoiNames()).containsExactly("南京博物院");
        assertThat(vo.getRouteLegs()).hasSize(1);
        assertThat(vo.getRouteLegs().get(0).getPolyline()).hasSize(2);

        // Verify Markdown export
        MapItinerary stored = new MapItinerary();
        stored.setId(99L);
        stored.setUserId(42L);
        stored.setCityCode("nanjing");
        stored.setTitle(vo.getTitle());
        try {
            stored.setPlaceIdsJson(objectMapper.writeValueAsString(vo.getOrderedPoiIds()));
            stored.setRouteGeometryJson(objectMapper.writeValueAsString(vo.getRouteLegs()));
            stored.setScheduleJson(objectMapper.writeValueAsString(Map.of(
                    "cityName", "南京", "travelDate", "2026-12-28", "weekdayLabel", "周一",
                    "startTime", "09:30", "rationale", vo.getRationale(), "stops", vo.getSchedule()
            )));
            stored.setConstraintReportJson(objectMapper.writeValueAsString(vo.getConstraintReport()));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        when(itineraryMapper.selectOne(any())).thenReturn(stored);

        Map<String, String> exported = itineraryService.exportItineraryMarkdown(42L, 99L);
        assertThat(exported.get("filename")).endsWith(".md");
        assertThat(exported.get("markdown")).contains("夫子庙").contains("李记清真馆").contains("南京博物院");
    }

    @Test
    void rejectsItineraryPlanningWhenAmapRoutePluginIsDisabled() {
        when(extensionService.isPluginEnabled(42L, "amap_route")).thenReturn(false);

        PlanItineraryRequest req = new PlanItineraryRequest();
        req.setCityCode("nanjing");
        req.setTravelDate("2026-12-28");
        req.setPoiIds(List.of("P1", "P2"));

        assertThatThrownBy(() -> itineraryService.planAndSaveItinerary(42L, req))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
    }

    private MapSavedPlace saved(String poiId, String name, String type, double lng, double lat, String openHours, String avgCost) {
        MapSavedPlace row = new MapSavedPlace();
        row.setUserId(42L);
        row.setCityCode("nanjing");
        row.setPoiId(poiId);
        row.setName(name);
        row.setPlaceType(type);
        row.setLng(BigDecimal.valueOf(lng));
        row.setLat(BigDecimal.valueOf(lat));
        row.setOpenHours(openHours);
        row.setAvgCost(avgCost);
        row.setAddress("南京市测试地址");
        return row;
    }
}
