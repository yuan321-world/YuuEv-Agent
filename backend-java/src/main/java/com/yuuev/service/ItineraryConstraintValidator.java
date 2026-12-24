package com.yuuev.service;

import com.yuuev.vo.ConstraintReportVO;
import com.yuuev.vo.ItineraryStopVO;
import com.yuuev.vo.MapPlaceVO;
import com.yuuev.vo.RouteLegVO;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic Java hard-constraint validation engine for multi-stop itineraries.
 * Checks closed weekdays (including cross-week ranges), open-hour windows,
 * budget limits, total transit thresholds, and TSP-based detour ratios.
 */
@Component
public class ItineraryConstraintValidator {

    private static final Pattern CLOSED_DAYS_PATTERN = Pattern.compile(
            "(?:每)?((?:周|星期)[一二三四五六日天](?:[、,，/\\s至到\\-~]+(?:周|星期)?[一二三四五六日天])*)\\s*(?:闭馆|休馆|休息|不开放|公休)"
    );
    private static final Pattern OPEN_DAY_RANGE_PATTERN = Pattern.compile(
            "(?:周|星期)([一二三四五六日天])\\s*(?:至|到|-|~|—)\\s*(?:周|星期)?([一二三四五六日天])"
    );
    private static final Pattern TIME_RANGE_PATTERN = Pattern.compile(
            "(\\d{1,2})[:：](\\d{2})\\s*(?:-|~|—|至|到)\\s*(\\d{1,2})[:：](\\d{2})"
    );
    private static final Pattern COST_NUMBER_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    public ConstraintReportVO validate(
            List<ItineraryStopVO> schedule,
            Map<String, MapPlaceVO> placeMap,
            Map<String, RouteLegVO> legMatrix,
            DayOfWeek travelDay,
            Integer maxBudgetRmb,
            int maxTotalTransitMinutes,
            int replanRetries,
            List<String> excludedPoiNames
    ) {
        List<String> violations = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        int closedDayConflicts = 0;
        int openHoursConflicts = 0;
        int totalCost = 0;
        int totalTransitMinutes = 0;
        int totalDistanceMeters = 0;

        for (int i = 0; i < schedule.size(); i++) {
            ItineraryStopVO stop = schedule.get(i);
            MapPlaceVO place = placeMap.get(stop.getPoiId());
            String openHours = (place != null && place.getOpenHours() != null) ? place.getOpenHours() : stop.getOpenHours();
            String name = stop.getName();

            ClosedCheck closedCheck = checkClosedOnDay(openHours, name, travelDay);
            if (closedCheck.closed()) {
                closedDayConflicts++;
                violations.add(String.format("「%s」在%s处于闭馆/休息状态（%s）", name, formatWeekday(travelDay), closedCheck.reason()));
            } else if (openHours == null || openHours.isBlank()) {
                if (isLikelyMuseum(name) && travelDay == DayOfWeek.MONDAY) {
                    warnings.add(String.format("「%s」高德未标注营业时间，多数文博场馆周一闭馆，出行前请务必确认", name));
                }
            }

            if (!closedCheck.closed() && openHours != null && !openHours.isBlank()) {
                OpenWindowCheck windowCheck = checkOpenHoursWindow(openHours, stop.getArrivalTime(), stop.getDepartureTime());
                if (!windowCheck.fits()) {
                    openHoursConflicts++;
                    violations.add(String.format("「%s」安排时段 %s 超出营业时间（%s）", name, stop.getTimeRange(), openHours));
                }
            }

            totalCost += Math.max(0, stop.getEstimatedCostRmb());
            if (i > 0) {
                totalTransitMinutes += Math.max(0, stop.getTransitMinutes());
                totalDistanceMeters += Math.max(0, stop.getTransitDistanceMeters());
            }
        }

        boolean budgetExceeded = false;
        if (maxBudgetRmb != null && totalCost > maxBudgetRmb) {
            budgetExceeded = true;
            violations.add(String.format("预估总消费 ¥%d 超出预算上限 ¥%d", totalCost, maxBudgetRmb));
        }

        boolean transitExceeded = false;
        if (maxTotalTransitMinutes > 0 && totalTransitMinutes > maxTotalTransitMinutes) {
            transitExceeded = true;
            violations.add(String.format("总通勤耗时 %d 分钟超出单日上限 %d 分钟", totalTransitMinutes, maxTotalTransitMinutes));
        }

        List<String> orderedIds = schedule.stream().map(ItineraryStopVO::getPoiId).toList();
        OptimalPathResult optimal = computeOptimalOrder(orderedIds, legMatrix);
        boolean detourDetected = false;
        if (orderedIds.size() >= 3
                && optimal.totalMinutes() > 0
                && totalTransitMinutes - optimal.totalMinutes() >= 15
                && totalTransitMinutes > optimal.totalMinutes() * 1.25) {
            detourDetected = true;
            violations.add(String.format(
                    "当前游览顺序存在明显绕路（当前总通勤 %d 分钟，顺路最优仅需 %d 分钟），请调整串联顺序",
                    totalTransitMinutes,
                    optimal.totalMinutes()
            ));
        }

        return ConstraintReportVO.builder()
                .passed(violations.isEmpty())
                .closedDayConflicts(closedDayConflicts)
                .openHoursConflicts(openHoursConflicts)
                .budgetExceeded(budgetExceeded)
                .transitExceeded(transitExceeded)
                .detourDetected(detourDetected)
                .estimatedTotalCostRmb(totalCost)
                .maxBudgetRmb(maxBudgetRmb)
                .totalTransitMinutes(totalTransitMinutes)
                .totalDistanceMeters(totalDistanceMeters)
                .optimalTransitMinutes(optimal.totalMinutes())
                .replanRetries(replanRetries)
                .excludedPoiNames(excludedPoiNames != null ? excludedPoiNames : List.of())
                .violations(violations)
                .warnings(warnings)
                .build();
    }

    public ClosedCheck checkClosedOnDay(String openHours, String placeName, DayOfWeek day) {
        if (day == null) {
            return ClosedCheck.open();
        }
        String text = (openHours == null) ? "" : openHours.trim();
        if (text.isEmpty()) {
            return ClosedCheck.open();
        }
        if (text.contains("全天") || text.contains("24小时") || text.contains("周一至周日") || text.contains("每日")) {
            // Still check explicit closed-day clauses like "周一闭馆" just in case
            Matcher explicit = CLOSED_DAYS_PATTERN.matcher(text);
            if (explicit.find()) {
                Set<DayOfWeek> closedDays = parseDayTokens(explicit.group(1));
                if (closedDays.contains(day)) {
                    return new ClosedCheck(true, explicit.group(0).trim());
                }
            }
            return ClosedCheck.open();
        }

        // 1. Explicit closed-day declarations ("周一闭馆", "周一、周二休馆", "每周日休息")
        Matcher closedMatcher = CLOSED_DAYS_PATTERN.matcher(text);
        while (closedMatcher.find()) {
            Set<DayOfWeek> closedDays = parseDayTokens(closedMatcher.group(1));
            if (closedDays.contains(day)) {
                return new ClosedCheck(true, closedMatcher.group(0).trim());
            }
        }

        // 2. Open-day ranges including cross-week boundaries (e.g., "周二至周日", "周五至周二")
        Matcher openRangeMatcher = OPEN_DAY_RANGE_PATTERN.matcher(text);
        Set<DayOfWeek> declaredOpenDays = EnumSet.noneOf(DayOfWeek.class);
        boolean foundOpenRange = false;
        while (openRangeMatcher.find()) {
            // Skip if this range was part of a closed clause immediately followed by 闭馆/休息
            int endIdx = openRangeMatcher.end();
            String tail = text.substring(endIdx, Math.min(text.length(), endIdx + 6));
            if (tail.contains("闭馆") || tail.contains("休馆") || tail.contains("休息") || tail.contains("公休")) {
                continue;
            }
            DayOfWeek start = parseSingleChineseDay(openRangeMatcher.group(1));
            DayOfWeek end = parseSingleChineseDay(openRangeMatcher.group(2));
            if (start != null && end != null) {
                foundOpenRange = true;
                declaredOpenDays.addAll(expandWeekdayRange(start, end));
            }
        }
        if (foundOpenRange && !declaredOpenDays.contains(day)) {
            return new ClosedCheck(true, "开放时段仅标注为：" + text);
        }

        return ClosedCheck.open();
    }

    public OpenWindowCheck checkOpenHoursWindow(String openHours, String arrivalTime, String departureTime) {
        if (openHours == null || openHours.isBlank() || openHours.contains("24小时") || openHours.contains("00:00-24:00")) {
            return new OpenWindowCheck(true);
        }
        Integer arrMin = parseClockMinutes(arrivalTime);
        Integer depMin = parseClockMinutes(departureTime);
        if (arrMin == null || depMin == null) {
            return new OpenWindowCheck(true);
        }

        Matcher matcher = TIME_RANGE_PATTERN.matcher(openHours);
        List<int[]> windows = new ArrayList<>();
        while (matcher.find()) {
            int sh = Integer.parseInt(matcher.group(1));
            int sm = Integer.parseInt(matcher.group(2));
            int eh = Integer.parseInt(matcher.group(3));
            int em = Integer.parseInt(matcher.group(4));
            if (sh > 24 || sm > 59 || eh > 24 || em > 59) {
                continue;
            }
            int start = sh * 60 + sm;
            int end = eh * 60 + em;
            if (end <= start) {
                // Overnight business hours (e.g. 18:00-02:00)
                end += 24 * 60;
            }
            windows.add(new int[]{start, end});
        }
        if (windows.isEmpty()) {
            return new OpenWindowCheck(true);
        }

        for (int[] w : windows) {
            // Allow 10 min tolerance around opening/closing edges
            if (arrMin >= w[0] - 10 && depMin <= w[1] + 10) {
                return new OpenWindowCheck(true);
            }
        }
        return new OpenWindowCheck(false);
    }

    public int extractEstimatedCostRmb(String avgCost, String placeType) {
        if (avgCost != null && !avgCost.isBlank()) {
            Matcher m = COST_NUMBER_PATTERN.matcher(avgCost);
            if (m.find()) {
                try {
                    return (int) Math.round(Double.parseDouble(m.group(1)));
                } catch (NumberFormatException ignored) {
                    // fallback
                }
            }
        }
        return "FOOD".equalsIgnoreCase(placeType) ? 60 : 0;
    }

    public OptimalPathResult computeOptimalOrder(List<String> poiIds, Map<String, RouteLegVO> legMatrix) {
        if (poiIds == null || poiIds.size() <= 1) {
            return new OptimalPathResult(poiIds != null ? poiIds : List.of(), 0);
        }
        if (poiIds.size() == 2) {
            return new OptimalPathResult(poiIds, lookupLegMinutes(legMatrix, poiIds.get(0), poiIds.get(1)));
        }

        if (poiIds.size() <= 7) {
            List<String> best = new ArrayList<>(poiIds);
            int[] bestMinutes = {Integer.MAX_VALUE};
            permute(new ArrayList<>(poiIds), 0, legMatrix, best, bestMinutes);
            return new OptimalPathResult(best, bestMinutes[0] == Integer.MAX_VALUE ? 0 : bestMinutes[0]);
        }

        // Nearest-neighbor fallback for 8+ stops
        List<String> remaining = new ArrayList<>(poiIds);
        List<String> ordered = new ArrayList<>();
        ordered.add(remaining.remove(0));
        int total = 0;
        while (!remaining.isEmpty()) {
            String cur = ordered.get(ordered.size() - 1);
            int bestIdx = 0;
            int bestMin = Integer.MAX_VALUE;
            for (int i = 0; i < remaining.size(); i++) {
                int mins = lookupLegMinutes(legMatrix, cur, remaining.get(i));
                if (mins < bestMin) {
                    bestMin = mins;
                    bestIdx = i;
                }
            }
            total += bestMin;
            ordered.add(remaining.remove(bestIdx));
        }
        return new OptimalPathResult(ordered, total);
    }

    private void permute(
            List<String> arr,
            int idx,
            Map<String, RouteLegVO> legMatrix,
            List<String> bestOrder,
            int[] bestMinutes
    ) {
        if (idx == arr.size()) {
            int sum = 0;
            for (int i = 0; i < arr.size() - 1; i++) {
                sum += lookupLegMinutes(legMatrix, arr.get(i), arr.get(i + 1));
                if (sum >= bestMinutes[0]) {
                    return;
                }
            }
            bestMinutes[0] = sum;
            bestOrder.clear();
            bestOrder.addAll(arr);
            return;
        }
        for (int i = idx; i < arr.size(); i++) {
            swap(arr, idx, i);
            permute(arr, idx + 1, legMatrix, bestOrder, bestMinutes);
            swap(arr, idx, i);
        }
    }

    private void swap(List<String> list, int i, int j) {
        String tmp = list.get(i);
        list.set(i, list.get(j));
        list.set(j, tmp);
    }

    public int lookupLegMinutes(Map<String, RouteLegVO> legMatrix, String fromId, String toId) {
        if (legMatrix == null || fromId == null || toId == null || fromId.equals(toId)) {
            return 0;
        }
        RouteLegVO direct = legMatrix.get(matrixKey(fromId, toId));
        if (direct != null) {
            return Math.max(1, direct.getDurationMinutes());
        }
        RouteLegVO reverse = legMatrix.get(matrixKey(toId, fromId));
        if (reverse != null) {
            return Math.max(1, reverse.getDurationMinutes());
        }
        return 20;
    }

    public static String matrixKey(String fromId, String toId) {
        return fromId + "->" + toId;
    }

    public static String formatWeekday(DayOfWeek day) {
        return switch (day) {
            case MONDAY -> "周一";
            case TUESDAY -> "周二";
            case WEDNESDAY -> "周三";
            case THURSDAY -> "周四";
            case FRIDAY -> "周五";
            case SATURDAY -> "周六";
            case SUNDAY -> "周日";
        };
    }

    public static Integer parseClockMinutes(String hhmm) {
        if (hhmm == null || hhmm.isBlank()) {
            return null;
        }
        String[] parts = hhmm.trim().split("[:：]");
        if (parts.length != 2) {
            return null;
        }
        try {
            int h = Integer.parseInt(parts[0].trim());
            int m = Integer.parseInt(parts[1].trim());
            if (h < 0 || h > 23 || m < 0 || m > 59) {
                return null;
            }
            return h * 60 + m;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public static String formatClockMinutes(int totalMinutes) {
        int clamped = Math.floorMod(totalMinutes, 24 * 60);
        return String.format("%02d:%02d", clamped / 60, clamped % 60);
    }

    private Set<DayOfWeek> parseDayTokens(String expr) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        if (expr == null || expr.isBlank()) {
            return days;
        }
        Matcher rangeMatcher = OPEN_DAY_RANGE_PATTERN.matcher(expr);
        boolean matchedRange = false;
        while (rangeMatcher.find()) {
            DayOfWeek start = parseSingleChineseDay(rangeMatcher.group(1));
            DayOfWeek end = parseSingleChineseDay(rangeMatcher.group(2));
            if (start != null && end != null) {
                days.addAll(expandWeekdayRange(start, end));
                matchedRange = true;
            }
        }
        if (matchedRange) {
            return days;
        }
        Matcher single = Pattern.compile("(?:周|星期)?([一二三四五六日天])").matcher(expr);
        while (single.find()) {
            DayOfWeek d = parseSingleChineseDay(single.group(1));
            if (d != null) {
                days.add(d);
            }
        }
        return days;
    }

    /**
     * Expands inclusive weekday range with full cross-week wrap-around support
     * (e.g., FRIDAY..TUESDAY -> FRI, SAT, SUN, MON, TUE).
     */
    static Set<DayOfWeek> expandWeekdayRange(DayOfWeek start, DayOfWeek end) {
        Set<DayOfWeek> set = EnumSet.noneOf(DayOfWeek.class);
        DayOfWeek cur = start;
        for (int i = 0; i < 7; i++) {
            set.add(cur);
            if (cur == end) {
                break;
            }
            cur = cur.plus(1);
        }
        return set;
    }

    private DayOfWeek parseSingleChineseDay(String ch) {
        if (ch == null) return null;
        return switch (ch) {
            case "一" -> DayOfWeek.MONDAY;
            case "二" -> DayOfWeek.TUESDAY;
            case "三" -> DayOfWeek.WEDNESDAY;
            case "四" -> DayOfWeek.THURSDAY;
            case "五" -> DayOfWeek.FRIDAY;
            case "六" -> DayOfWeek.SATURDAY;
            case "日", "天" -> DayOfWeek.SUNDAY;
            default -> null;
        };
    }

    private boolean isLikelyMuseum(String name) {
        if (name == null) return false;
        return name.contains("博物") || name.contains("美术馆") || name.contains("纪念馆") || name.contains("科技馆");
    }

    public record ClosedCheck(boolean closed, String reason) {
        public static ClosedCheck open() {
            return new ClosedCheck(false, "");
        }
    }

    public record OpenWindowCheck(boolean fits) {
    }

    public record OptimalPathResult(List<String> orderedPoiIds, int totalMinutes) {
    }
}
