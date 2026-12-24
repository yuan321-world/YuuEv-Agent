package com.yuuev.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MapCityVO {
    private String code;
    private String name;
    private String adcode;
    private double centerLng;
    private double centerLat;
}
