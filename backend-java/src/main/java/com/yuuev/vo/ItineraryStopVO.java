package com.yuuev.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ItineraryStopVO {
    private int order;
    private String poiId;
    private String name;
    private String placeType;
    private double lng;
    private double lat;
    private String address;
    private String openHours;
    private String avgCost;
    private String timeRange;
    private String arrivalTime;
    private String departureTime;
    private int stayMinutes;
    private int transitMinutes;
    private String transitMode;
    private int transitDistanceMeters;
    private int estimatedCostRmb;
    private String note;
}
