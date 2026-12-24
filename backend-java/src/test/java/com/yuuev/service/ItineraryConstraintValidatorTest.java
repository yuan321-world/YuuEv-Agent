package com.yuuev.service;

import com.yuuev.vo.ConstraintReportVO;
import com.yuuev.vo.ItineraryStopVO;
import com.yuuev.vo.MapPlaceVO;
import com.yuuev.vo.RouteLegVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ItineraryConstraintValidatorTest {

    private ItineraryConstraintValidator validator;

    @BeforeEach
    void setUp() {
        validator = new ItineraryConstraintValidator();
    }

    @Test
    void detectsMondayMuseumClosedDayAndCrossWeekOpenRangeBoundary() {
        // Explicit closed day
        assertThat(validator.checkClosedOnDay("周二至周日 09:00-17:00（周一闭馆）", "南京博物院", DayOfWeek.MONDAY).closed()).isTrue();
        assertThat(validator.checkClosedOnDay("周二至周日 09:00-17:00（周一闭馆）", "南京博物院", DayOfWeek.SATURDAY).closed()).isFalse();

        // Cross-week open range: Friday through Tuesday => Wednesday and Thursday are closed!
        assertThat(validator.checkClosedOnDay("周五至周二 10:00-18:00", "特展馆", DayOfWeek.FRIDAY).closed()).isFalse();
        assertThat(validator.checkClosedOnDay("周五至周二 10:00-18:00", "特展馆", DayOfWeek.SUNDAY).closed()).isFalse();
        assertThat(validator.checkClosedOnDay("周五至周二 10:00-18:00", "特展馆", DayOfWeek.MONDAY).closed()).isFalse();
        assertThat(validator.checkClosedOnDay("周五至周二 10:00-18:00", "特展馆", DayOfWeek.TUESDAY).closed()).isFalse();
        assertThat(validator.checkClosedOnDay("周五至周二 10:00-18:00", "特展馆", DayOfWeek.WEDNESDAY).closed()).isTrue();
        assertThat(validator.checkClosedOnDay("周五至周二 10:00-18:00", "特展馆", DayOfWeek.THURSDAY).closed()).isTrue();
    }

    @Test
    void detectsOpenHoursBudgetTransitTimeoutAndDetourViolations() {
        MapPlaceVO a = MapPlaceVO.builder().poiId("A").name("南京博物院").placeType("SPOT").openHours("周二至周日 09:00-17:00").avgCost("免费").build();
        MapPlaceVO b = MapPlaceVO.builder().poiId("B").name("夫子庙").placeType("SPOT").openHours("09:00-22:00").avgCost("参考 ¥180").build();
        MapPlaceVO c = MapPlaceVO.builder().poiId("C").name("高档餐厅").placeType("FOOD").openHours("11:00-14:00").avgCost("人均 ¥220").build();

        Map<String, MapPlaceVO> placeMap = Map.of("A", a, "B", b, "C", c);
        // Optimal route is A->B->C (10 + 10 = 20m), bad detour A->C->B (40 + 40 = 80m)
        Map<String, RouteLegVO> matrix = Map.of(
                "A->B", RouteLegVO.builder().fromPoiId("A").toPoiId("B").durationMinutes(10).distanceMeters(3000).mode("driving").build(),
                "B->C", RouteLegVO.builder().fromPoiId("B").toPoiId("C").durationMinutes(10).distanceMeters(2500).mode("driving").build(),
                "A->C", RouteLegVO.builder().fromPoiId("A").toPoiId("C").durationMinutes(40).distanceMeters(15000).mode("driving").build()
        );

        List<ItineraryStopVO> badSchedule = List.of(
                ItineraryStopVO.builder().order(1).poiId("A").name("南京博物院").arrivalTime("09:30").departureTime("11:30").timeRange("09:30-11:30").estimatedCostRmb(0).build(),
                ItineraryStopVO.builder().order(2).poiId("C").name("高档餐厅").arrivalTime("15:30").departureTime("16:30").timeRange("15:30-16:30").transitMinutes(40).transitDistanceMeters(15000).estimatedCostRmb(220).build(),
                ItineraryStopVO.builder().order(3).poiId("B").name("夫子庙").arrivalTime("17:10").departureTime("19:00").timeRange("17:10-19:00").transitMinutes(40).transitDistanceMeters(15000).estimatedCostRmb(180).build()
        );

        ConstraintReportVO report = validator.validate(
                badSchedule, placeMap, matrix, DayOfWeek.MONDAY, 300, 60, 0, List.of()
        );

        assertThat(report.isPassed()).isFalse();
        assertThat(report.getClosedDayConflicts()).isEqualTo(1);
        assertThat(report.getOpenHoursConflicts()).isEqualTo(1);
        assertThat(report.isBudgetExceeded()).isTrue();
        assertThat(report.isTransitExceeded()).isTrue();
        assertThat(report.isDetourDetected()).isTrue();
        assertThat(report.getOptimalTransitMinutes()).isEqualTo(20);
        assertThat(report.getViolations()).hasSize(5);
    }

    @Test
    void passesWhenAllConstraintsAreSatisfied() {
        MapPlaceVO a = MapPlaceVO.builder().poiId("A").name("南京博物院").placeType("SPOT").openHours("周二至周日 09:00-17:00").avgCost("免费").build();
        MapPlaceVO b = MapPlaceVO.builder().poiId("B").name("李记清真馆").placeType("FOOD").openHours("06:30-19:30").avgCost("人均 ¥36").build();

        Map<String, MapPlaceVO> placeMap = Map.of("A", a, "B", b);
        Map<String, RouteLegVO> matrix = Map.of(
                "A->B", RouteLegVO.builder().fromPoiId("A").toPoiId("B").durationMinutes(18).distanceMeters(4500).mode("driving").build()
        );
        List<ItineraryStopVO> schedule = List.of(
                ItineraryStopVO.builder().order(1).poiId("A").name("南京博物院").arrivalTime("09:30").departureTime("11:30").timeRange("09:30-11:30").estimatedCostRmb(0).build(),
                ItineraryStopVO.builder().order(2).poiId("B").name("李记清真馆").arrivalTime("11:48").departureTime("12:48").timeRange("11:48-12:48").transitMinutes(18).transitDistanceMeters(4500).estimatedCostRmb(36).build()
        );

        ConstraintReportVO report = validator.validate(
                schedule, placeMap, matrix, DayOfWeek.SATURDAY, 200, 120, 0, List.of()
        );
        assertThat(report.isPassed()).isTrue();
        assertThat(report.getClosedDayConflicts()).isZero();
        assertThat(report.getEstimatedTotalCostRmb()).isEqualTo(36);
        assertThat(report.getTotalTransitMinutes()).isEqualTo(18);
    }
}
