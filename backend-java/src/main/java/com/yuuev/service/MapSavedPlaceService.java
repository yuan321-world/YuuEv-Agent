package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.dto.SavePlaceRequest;
import com.yuuev.entity.MapSavedPlace;
import com.yuuev.mapper.MapSavedPlaceMapper;
import com.yuuev.vo.MapSavedPlaceVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class MapSavedPlaceService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final MapSavedPlaceMapper savedPlaceMapper;
    private final ObjectMapper objectMapper;

    public MapSavedPlaceService(MapSavedPlaceMapper savedPlaceMapper, ObjectMapper objectMapper) {
        this.savedPlaceMapper = savedPlaceMapper;
        this.objectMapper = objectMapper;
    }

    public List<MapSavedPlaceVO> listSavedPlaces(Long userId, String cityCode) {
        LambdaQueryWrapper<MapSavedPlace> wrapper = new LambdaQueryWrapper<MapSavedPlace>()
                .eq(MapSavedPlace::getUserId, userId);
        if (cityCode != null && !cityCode.isBlank()) {
            wrapper.eq(MapSavedPlace::getCityCode, cityCode.trim());
        }
        wrapper.orderByDesc(MapSavedPlace::getCreatedAt).orderByDesc(MapSavedPlace::getId);
        return savedPlaceMapper.selectList(wrapper).stream()
                .map(this::toVO)
                .toList();
    }

    public Set<String> getSavedPoiIds(Long userId) {
        if (userId == null) {
            return Set.of();
        }
        return savedPlaceMapper.selectList(
                        new LambdaQueryWrapper<MapSavedPlace>()
                                .eq(MapSavedPlace::getUserId, userId)
                                .select(MapSavedPlace::getPoiId)
                ).stream()
                .map(MapSavedPlace::getPoiId)
                .collect(Collectors.toSet());
    }

    @Transactional
    public MapSavedPlaceVO savePlace(Long userId, SavePlaceRequest req) {
        MapSavedPlace existing = savedPlaceMapper.selectOne(
                new LambdaQueryWrapper<MapSavedPlace>()
                        .eq(MapSavedPlace::getUserId, userId)
                        .eq(MapSavedPlace::getPoiId, req.getPoiId().trim())
                        .last("LIMIT 1")
        );

        String normalizedType = "FOOD".equalsIgnoreCase(req.getPlaceType()) ? "FOOD" : "SPOT";
        String summaryJson = writeSummaryJson(req.getAiSummary());

        if (existing != null) {
            existing.setCityCode(req.getCityCode().trim());
            existing.setPlaceType(normalizedType);
            existing.setName(req.getName().trim());
            existing.setLng(scaleCoord(req.getLng()));
            existing.setLat(scaleCoord(req.getLat()));
            existing.setAddress(trimToMax(req.getAddress(), 255));
            existing.setRating(req.getRating() != null ? BigDecimal.valueOf(req.getRating()).setScale(1, RoundingMode.HALF_UP) : null);
            existing.setAvgCost(trimToMax(req.getAvgCost(), 64));
            existing.setOpenHours(trimToMax(req.getOpenHours(), 128));
            if (summaryJson != null) {
                existing.setAiSummaryJson(summaryJson);
            }
            savedPlaceMapper.updateById(existing);
            return toVO(existing);
        }

        MapSavedPlace entity = new MapSavedPlace();
        entity.setUserId(userId);
        entity.setCityCode(req.getCityCode().trim());
        entity.setPoiId(req.getPoiId().trim());
        entity.setPlaceType(normalizedType);
        entity.setName(req.getName().trim());
        entity.setLng(scaleCoord(req.getLng()));
        entity.setLat(scaleCoord(req.getLat()));
        entity.setAddress(trimToMax(req.getAddress(), 255));
        entity.setRating(req.getRating() != null ? BigDecimal.valueOf(req.getRating()).setScale(1, RoundingMode.HALF_UP) : null);
        entity.setAvgCost(trimToMax(req.getAvgCost(), 64));
        entity.setOpenHours(trimToMax(req.getOpenHours(), 128));
        entity.setAiSummaryJson(summaryJson);
        entity.setCreatedAt(LocalDateTime.now());
        savedPlaceMapper.insert(entity);
        return toVO(entity);
    }

    @Transactional
    public void removeSavedPlace(Long userId, String poiId) {
        if (poiId == null || poiId.isBlank()) {
            return;
        }
        savedPlaceMapper.delete(new LambdaQueryWrapper<MapSavedPlace>()
                .eq(MapSavedPlace::getUserId, userId)
                .eq(MapSavedPlace::getPoiId, poiId.trim()));
    }

    private MapSavedPlaceVO toVO(MapSavedPlace row) {
        return MapSavedPlaceVO.builder()
                .id(row.getId())
                .cityCode(row.getCityCode())
                .poiId(row.getPoiId())
                .placeType(row.getPlaceType())
                .name(row.getName())
                .lng(row.getLng() != null ? row.getLng().doubleValue() : 0.0)
                .lat(row.getLat() != null ? row.getLat().doubleValue() : 0.0)
                .address(row.getAddress())
                .rating(row.getRating() != null ? row.getRating().doubleValue() : null)
                .avgCost(row.getAvgCost())
                .openHours(row.getOpenHours())
                .aiSummary(readSummaryJson(row.getAiSummaryJson()))
                .createdAt(row.getCreatedAt())
                .build();
    }

    private BigDecimal scaleCoord(Double val) {
        return BigDecimal.valueOf(val != null ? val : 0.0).setScale(6, RoundingMode.HALF_UP);
    }

    private String trimToMax(String val, int max) {
        if (val == null || val.isBlank()) {
            return null;
        }
        String trimmed = val.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    private String writeSummaryJson(Map<String, Object> summary) {
        if (summary == null || summary.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(summary);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private Map<String, Object> readSummaryJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }
}
