package com.yuuev.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.dto.SavePlaceRequest;
import com.yuuev.entity.MapSavedPlace;
import com.yuuev.mapper.MapSavedPlaceMapper;
import com.yuuev.vo.MapSavedPlaceVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MapSavedPlaceServiceTest {

    private MapSavedPlaceMapper mapper;
    private MapSavedPlaceService service;

    @BeforeEach
    void setUp() {
        mapper = mock(MapSavedPlaceMapper.class);
        service = new MapSavedPlaceService(mapper, new ObjectMapper());
    }

    @Test
    void savePlaceInsertsNewRowWithSerializedAiSummary() {
        when(mapper.selectOne(any())).thenReturn(null);
        ArgumentCaptor<MapSavedPlace> captor = ArgumentCaptor.forClass(MapSavedPlace.class);
        when(mapper.insert(captor.capture())).thenAnswer(inv -> {
            captor.getValue().setId(11L);
            return 1;
        });

        SavePlaceRequest req = new SavePlaceRequest();
        req.setCityCode("350200");
        req.setPoiId("B001XIAMEN");
        req.setPlaceType("SPOT");
        req.setName("鼓浪屿");
        req.setLng(118.065432);
        req.setLat(24.445678);
        req.setRating(4.9);
        req.setAiSummary(Map.of("recommendReasons", List.of("海岛风情建筑")));

        MapSavedPlaceVO vo = service.savePlace(7L, req);

        assertThat(vo.getId()).isEqualTo(11L);
        assertThat(vo.getName()).isEqualTo("鼓浪屿");
        assertThat(vo.getAiSummary()).containsKey("recommendReasons");
        assertThat(captor.getValue().getUserId()).isEqualTo(7L);
        assertThat(captor.getValue().getAiSummaryJson()).contains("海岛风情建筑");
    }

    @Test
    void savePlaceUpdatesExistingRowOnDuplicatePoi() {
        MapSavedPlace existing = new MapSavedPlace();
        existing.setId(5L);
        existing.setUserId(7L);
        existing.setPoiId("B001XIAMEN");
        when(mapper.selectOne(any())).thenReturn(existing);

        SavePlaceRequest req = new SavePlaceRequest();
        req.setCityCode("350200");
        req.setPoiId("B001XIAMEN");
        req.setPlaceType("FOOD");
        req.setName("沙茶面老店");
        req.setLng(118.08);
        req.setLat(24.45);
        req.setAvgCost("人均 ¥28");

        MapSavedPlaceVO vo = service.savePlace(7L, req);

        verify(mapper).updateById(existing);
        assertThat(vo.getPlaceType()).isEqualTo("FOOD");
        assertThat(vo.getAvgCost()).isEqualTo("人均 ¥28");
    }
}
