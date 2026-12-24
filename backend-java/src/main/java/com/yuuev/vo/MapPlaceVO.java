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
public class MapPlaceVO {
    private String poiId;
    private String cityCode;
    private String placeType; // SPOT | FOOD
    private String name;
    private String category;
    private double lng;
    private double lat;
    private String address;
    private String district;
    private Double rating;
    private String avgCost;
    private String openHours;
    private String tel;
    private List<String> photos;
    private Integer distanceMeters;
    private boolean saved;
}
