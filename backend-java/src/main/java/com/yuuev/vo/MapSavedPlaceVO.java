package com.yuuev.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MapSavedPlaceVO {
    private Long id;
    private String cityCode;
    private String poiId;
    private String placeType;
    private String name;
    private double lng;
    private double lat;
    private String address;
    private Double rating;
    private String avgCost;
    private String openHours;
    private Map<String, Object> aiSummary;
    private LocalDateTime createdAt;
}
