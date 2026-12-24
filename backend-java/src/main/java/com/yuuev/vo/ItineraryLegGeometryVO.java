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
public class ItineraryLegGeometryVO {
    private String fromPoiId;
    private String toPoiId;
    private String mode;
    private int distanceMeters;
    private int durationMinutes;
    private List<double[]> polyline;
}
