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
public class ConstraintReportVO {
    private boolean passed;
    private int closedDayConflicts;
    private int openHoursConflicts;
    private boolean budgetExceeded;
    private boolean transitExceeded;
    private boolean detourDetected;
    private int estimatedTotalCostRmb;
    private Integer maxBudgetRmb;
    private int totalTransitMinutes;
    private int totalDistanceMeters;
    private int optimalTransitMinutes;
    private int replanRetries;
    private List<String> excludedPoiNames;
    private List<String> violations;
    private List<String> warnings;
}
