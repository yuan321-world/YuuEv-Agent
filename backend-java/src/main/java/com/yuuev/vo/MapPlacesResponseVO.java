package com.yuuev.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MapPlacesResponseVO {
    private MapCityVO city;
    private MapWeatherVO weather;
    private List<MapPlaceVO> places;
    private int total;
    private boolean cacheHit;
}
