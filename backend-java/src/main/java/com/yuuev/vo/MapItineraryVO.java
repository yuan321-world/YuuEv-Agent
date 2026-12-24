package com.yuuev.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MapItineraryVO {
    private Long itineraryId;
    private String cityCode;
    private String cityName;
    private String title;
    private String travelDate;
    private String weekdayLabel;
    private String startTime;
    private List<String> orderedPoiIds;
    private List<ItineraryStopVO> schedule;
    private List<ItineraryLegGeometryVO> routeLegs;
    private ConstraintReportVO constraintReport;
    private String rationale;
    private LocalDateTime createdAt;
}
