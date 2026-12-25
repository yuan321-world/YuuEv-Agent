package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.PlanItineraryRequest;
import com.yuuev.entity.MapItinerary;
import com.yuuev.entity.MapSavedPlace;
import com.yuuev.entity.SysUser;
import com.yuuev.mapper.MapItineraryMapper;
import com.yuuev.mapper.MapSavedPlaceMapper;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.ConstraintReportVO;
import com.yuuev.vo.ItineraryLegGeometryVO;
import com.yuuev.vo.ItineraryStopVO;
import com.yuuev.vo.MapCityVO;
import com.yuuev.vo.MapItineraryVO;
import com.yuuev.vo.MapPlaceVO;
import com.yuuev.vo.RouteLegVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
@Service
public class MapItineraryService {

    private static final int MAX_REFLECTION_RETRIES = 2;
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<ItineraryLegGeometryVO>> LEG_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final AmapService amapService;
    private final MapAgentService mapAgentService;
    private final ItineraryConstraintValidator validator;
    private final ExtensionService extensionService;
    private final PythonEngineClient pythonEngineClient;
    private final MapSavedPlaceMapper savedPlaceMapper;
    private final MapItineraryMapper itineraryMapper;
    private final SysUserMapper sysUserMapper;
    private final ObjectMapper objectMapper;

    public MapItineraryService(
            AmapService amapService,
            MapAgentService mapAgentService,
            ItineraryConstraintValidator validator,
            ExtensionService extensionService,
            PythonEngineClient pythonEngineClient,
            MapSavedPlaceMapper savedPlaceMapper,
            MapItineraryMapper itineraryMapper,
            SysUserMapper sysUserMapper,
            ObjectMapper objectMapper
    ) {
        this.amapService = amapService;
        this.mapAgentService = mapAgentService;
        this.validator = validator;
        this.extensionService = extensionService;
        this.pythonEngineClient = pythonEngineClient;
        this.savedPlaceMapper = savedPlaceMapper;
        this.itineraryMapper = itineraryMapper;
        this.sysUserMapper = sysUserMapper;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public MapItineraryVO planAndSaveItinerary(Long userId, PlanItineraryRequest req) {
        if (!extensionService.isPluginEnabled(userId, "amap_route")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "你已在「插件与 Skill」中心停用「高德路径规划与通勤矩阵」插件，请先重新启用");
        }
        List<String> uniquePoiIds = new ArrayList<>(new LinkedHashSet<>(
                req.getPoiIds().stream().map(String::trim).filter(s -> !s.isEmpty()).toList()
        ));
        if (uniquePoiIds.size() < 2) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请至少勾选 2 个不同的地点进行路线串联");
        }
        if (uniquePoiIds.size() > 8) {
            throw new BizException(ErrorCode.BAD_REQUEST, "单次串联最多支持 8 个地点");
        }

        LocalDate travelDate = parseTravelDate(req.getTravelDate());
        DayOfWeek travelDay = travelDate.getDayOfWeek();
        String weekdayLabel = ItineraryConstraintValidator.formatWeekday(travelDay);
        String startTime = normalizeStartTime(req.getStartTime());
        int startMinutes = ItineraryConstraintValidator.parseClockMinutes(startTime);
        int maxTransit = req.getMaxTotalTransitMinutes() != null ? req.getMaxTotalTransitMinutes() : 180;

        MapCityVO city = amapService.resolveCity(req.getCityCode());
        Map<String, MapPlaceVO> placeMap = resolveCandidatePlaces(userId, city.getCode(), uniquePoiIds);
        if (placeMap.size() < 2) {
            throw new BizException(ErrorCode.BAD_REQUEST, "有效地点不足 2 个，无法规划串联路线");
        }
        List<MapPlaceVO> candidates = new ArrayList<>(placeMap.values());

        // Compute pairwise Amap transit matrix (undirected pairs n*(n-1)/2 to keep QPS low & cached 24h)
        Map<String, RouteLegVO> legMatrix = buildPairwiseMatrix(candidates);

        MapAgentService.ResolvedLlm llm = mapAgentService.resolveLlmForMap(
                userId, req.getFreeProviderCode(), req.getModelId()
        );
        String preferenceText = loadPreference(userId);

        List<String> feedbackViolations = List.of();
        List<String> previousOrder = List.of();
        DraftEvaluation bestEval = null;
        int retriesUsed = 0;

        for (int round = 0; round <= MAX_REFLECTION_RETRIES; round++) {
            Map<String, Object> pyPayload = buildPythonPayload(
                    llm, city, travelDate, travelDay, weekdayLabel, startTime,
                    req.getMaxBudgetRmb(), maxTransit, candidates, legMatrix,
                    preferenceText, feedbackViolations, previousOrder
            );
            PythonEngineClient.PythonRoutePlanResponse draft = pythonEngineClient.planMapRoute(pyPayload);
            DraftEvaluation eval = evaluateDraft(
                    draft, city, placeMap, legMatrix, travelDay, startMinutes,
                    req.getMaxBudgetRmb(), maxTransit, round
            );

            bestEval = pickBetter(bestEval, eval);
            if (eval.report().isPassed()) {
                retriesUsed = round;
                break;
            }
            retriesUsed = round;
            feedbackViolations = eval.report().getViolations();
            previousOrder = eval.orderedPoiIds();
        }

        // Deterministic safety repair if LLM reflection still left detour or fixable closed-day conflict
        if (bestEval != null && !bestEval.report().isPassed()) {
            DraftEvaluation repaired = tryDeterministicRepair(
                    bestEval, city, placeMap, legMatrix, travelDay, startMinutes,
                    req.getMaxBudgetRmb(), maxTransit, retriesUsed
            );
            bestEval = pickBetter(bestEval, repaired);
        }

        if (bestEval == null) {
            throw new BizException(ErrorCode.UPSTREAM_ERROR, "行程路线规划失败，请稍后重试");
        }

        // Fetch exact directed road polylines along the finalized sequence
        List<ItineraryLegGeometryVO> routeLegs = buildDirectedRouteLegs(bestEval.orderedPoiIds(), placeMap, legMatrix);

        // Rebuild schedule with exact directed leg minutes/distances
        List<ItineraryStopVO> finalSchedule = rebuildScheduleWithDirectedLegs(
                bestEval.schedule(), routeLegs, startMinutes
        );
        ConstraintReportVO finalReport = validator.validate(
                finalSchedule, placeMap, legMatrix, travelDay,
                req.getMaxBudgetRmb(), maxTransit,
                bestEval.report().getReplanRetries(),
                bestEval.report().getExcludedPoiNames()
        );

        MapItinerary entity = new MapItinerary();
        entity.setUserId(userId);
        entity.setCityCode(city.getCode());
        entity.setTitle(trimToMax(bestEval.title(), 128));
        entity.setPlaceIdsJson(writeJson(bestEval.orderedPoiIds()));
        entity.setRouteGeometryJson(writeJson(routeLegs));
        Map<String, Object> scheduleWrapper = new LinkedHashMap<>();
        scheduleWrapper.put("cityName", city.getName());
        scheduleWrapper.put("travelDate", travelDate.toString());
        scheduleWrapper.put("weekdayLabel", weekdayLabel);
        scheduleWrapper.put("startTime", startTime);
        scheduleWrapper.put("rationale", bestEval.rationale());
        scheduleWrapper.put("stops", finalSchedule);
        entity.setScheduleJson(writeJson(scheduleWrapper));
        entity.setConstraintReportJson(writeJson(finalReport));
        entity.setCreatedAt(LocalDateTime.now());
        itineraryMapper.insert(entity);

        return MapItineraryVO.builder()
                .itineraryId(entity.getId())
                .cityCode(city.getCode())
                .cityName(city.getName())
                .title(entity.getTitle())
                .travelDate(travelDate.toString())
                .weekdayLabel(weekdayLabel)
                .startTime(startTime)
                .orderedPoiIds(bestEval.orderedPoiIds())
                .schedule(finalSchedule)
                .routeLegs(routeLegs)
                .constraintReport(finalReport)
                .rationale(bestEval.rationale())
                .createdAt(entity.getCreatedAt())
                .build();
    }

    public List<MapItineraryVO> listItineraries(Long userId) {
        List<MapItinerary> rows = itineraryMapper.selectList(
                new LambdaQueryWrapper<MapItinerary>()
                        .eq(MapItinerary::getUserId, userId)
                        .orderByDesc(MapItinerary::getCreatedAt)
                        .orderByDesc(MapItinerary::getId)
                        .last("LIMIT 30")
        );
        return rows.stream().map(this::toVO).toList();
    }

    @Transactional
    public void deleteItinerary(Long userId, Long itineraryId) {
        itineraryMapper.delete(new LambdaQueryWrapper<MapItinerary>()
                .eq(MapItinerary::getId, itineraryId)
                .eq(MapItinerary::getUserId, userId));
    }

    public Map<String, String> exportItineraryMarkdown(Long userId, Long itineraryId) {
        MapItinerary row = itineraryMapper.selectOne(new LambdaQueryWrapper<MapItinerary>()
                .eq(MapItinerary::getId, itineraryId)
                .eq(MapItinerary::getUserId, userId)
                .last("LIMIT 1"));
        if (row == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "未找到该行程记录");
        }
        MapItineraryVO vo = toVO(row);
        StringBuilder md = new StringBuilder();
        md.append("# ").append(vo.getTitle()).append("\n\n");
        md.append("- **城市**：").append(vo.getCityName() != null ? vo.getCityName() : vo.getCityCode()).append("\n");
        if (vo.getTravelDate() != null && !vo.getTravelDate().isBlank()) {
            md.append("- **出行日期**：").append(vo.getTravelDate());
            if (vo.getWeekdayLabel() != null && !vo.getWeekdayLabel().isBlank()) {
                md.append("（").append(vo.getWeekdayLabel()).append("）");
            }
            md.append("\n");
        }
        if (vo.getStartTime() != null && !vo.getStartTime().isBlank()) {
            md.append("- **出发时间**：").append(vo.getStartTime()).append("\n");
        }
        ConstraintReportVO r = vo.getConstraintReport();
        if (r != null) {
            md.append("- **硬约束校验**：").append(r.isPassed() ? "全部通过" : "存在提示项")
                    .append("（闭馆冲突 ").append(r.getClosedDayConflicts())
                    .append(" · 总通勤 ").append(r.getTotalTransitMinutes()).append(" 分钟")
                    .append(" · 预估消费 ¥").append(r.getEstimatedTotalCostRmb())
                    .append(" · 反思重排 ").append(r.getReplanRetries()).append(" 轮）\n");
            if (r.getExcludedPoiNames() != null && !r.getExcludedPoiNames().isEmpty()) {
                md.append("- **已自动避开的闭馆地点**：").append(String.join("、", r.getExcludedPoiNames())).append("\n");
            }
        }
        if (vo.getRationale() != null && !vo.getRationale().isBlank()) {
            md.append("\n> ").append(vo.getRationale()).append("\n");
        }

        md.append("\n## 分时段顺路行程单\n\n");
        md.append("| 序号 | 时段 | 地点 | 类型 | 路程衔接 | 预估消费 | 实用贴士 |\n");
        md.append("| :---: | :---: | :--- | :---: | :--- | :---: | :--- |\n");
        if (vo.getSchedule() != null) {
            for (ItineraryStopVO stop : vo.getSchedule()) {
                String typeLabel = "FOOD".equalsIgnoreCase(stop.getPlaceType()) ? "餐厅" : "景点";
                String transit = stop.getOrder() == 1
                        ? "起点出发"
                        : (("walking".equals(stop.getTransitMode()) ? "步行 " : "驾车 ")
                        + stop.getTransitMinutes() + " 分钟（"
                        + formatDistance(stop.getTransitDistanceMeters()) + "）");
                String cost = stop.getEstimatedCostRmb() > 0 ? "¥" + stop.getEstimatedCostRmb() : "免费/待定";
                md.append("| ").append(stop.getOrder())
                        .append(" | ").append(safePipe(stop.getTimeRange()))
                        .append(" | ").append(safePipe(stop.getName()))
                        .append(" | ").append(typeLabel)
                        .append(" | ").append(safePipe(transit))
                        .append(" | ").append(cost)
                        .append(" | ").append(safePipe(stop.getNote()))
                        .append(" |\n");
            }
        }

        md.append("\n## 站点地址与营业参考\n\n");
        if (vo.getSchedule() != null) {
            for (ItineraryStopVO stop : vo.getSchedule()) {
                md.append(stop.getOrder()).append(". **").append(stop.getName()).append("**");
                if (stop.getAddress() != null && !stop.getAddress().isBlank()) {
                    md.append(" — 地址：").append(stop.getAddress());
                }
                if (stop.getOpenHours() != null && !stop.getOpenHours().isBlank()) {
                    md.append("；营业：").append(stop.getOpenHours());
                }
                md.append("\n");
            }
        }

        if (r != null && r.getWarnings() != null && !r.getWarnings().isEmpty()) {
            md.append("\n## 出行提醒\n\n");
            for (String w : r.getWarnings()) {
                md.append("- ").append(w).append("\n");
            }
        }
        md.append("\n---\n*由 YuuEv 交互式地图探索与行程规划 Agent 生成*\n");

        String safeFile = vo.getTitle().replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        if (safeFile.isBlank()) {
            safeFile = "yuuev_itinerary_" + vo.getItineraryId();
        }
        return Map.of(
                "filename", safeFile + ".md",
                "markdown", md.toString()
        );
    }

    private Map<String, MapPlaceVO> resolveCandidatePlaces(Long userId, String cityCode, List<String> poiIds) {
        List<MapSavedPlace> saved = savedPlaceMapper.selectList(
                new LambdaQueryWrapper<MapSavedPlace>()
                        .eq(MapSavedPlace::getUserId, userId)
                        .in(MapSavedPlace::getPoiId, poiIds)
        );
        Map<String, MapSavedPlace> savedByPoi = new HashMap<>();
        for (MapSavedPlace row : saved) {
            savedByPoi.put(row.getPoiId(), row);
        }

        Map<String, MapPlaceVO> result = new LinkedHashMap<>();
        for (String poiId : poiIds) {
            MapSavedPlace row = savedByPoi.get(poiId);
            if (row != null) {
                result.put(poiId, MapPlaceVO.builder()
                        .poiId(row.getPoiId())
                        .cityCode(row.getCityCode())
                        .placeType(row.getPlaceType())
                        .name(row.getName())
                        .lng(row.getLng() != null ? row.getLng().doubleValue() : 0.0)
                        .lat(row.getLat() != null ? row.getLat().doubleValue() : 0.0)
                        .address(row.getAddress() != null ? row.getAddress() : "")
                        .rating(row.getRating() != null ? row.getRating().doubleValue() : null)
                        .avgCost(row.getAvgCost() != null ? row.getAvgCost() : "")
                        .openHours(row.getOpenHours() != null ? row.getOpenHours() : "")
                        .saved(true)
                        .build());
            } else {
                try {
                    MapPlaceVO detail = amapService.getPlaceDetail(poiId, cityCode);
                    if (detail != null) {
                        result.put(poiId, detail);
                    }
                } catch (Exception ex) {
                    log.warn("Could not load detail for POI {}: {}", poiId, ex.getMessage());
                }
            }
        }
        return result;
    }

    private Map<String, RouteLegVO> buildPairwiseMatrix(List<MapPlaceVO> places) {
        Map<String, RouteLegVO> matrix = new LinkedHashMap<>();
        for (int i = 0; i < places.size(); i++) {
            for (int j = i + 1; j < places.size(); j++) {
                MapPlaceVO a = places.get(i);
                MapPlaceVO b = places.get(j);
                RouteLegVO leg = amapService.planRouteLeg(a, b);
                matrix.put(ItineraryConstraintValidator.matrixKey(a.getPoiId(), b.getPoiId()), leg);
            }
        }
        return matrix;
    }

    private Map<String, Object> buildPythonPayload(
            MapAgentService.ResolvedLlm llm,
            MapCityVO city,
            LocalDate travelDate,
            DayOfWeek travelDay,
            String weekdayLabel,
            String startTime,
            Integer maxBudgetRmb,
            int maxTransitMinutes,
            List<MapPlaceVO> candidates,
            Map<String, RouteLegVO> legMatrix,
            String preferenceText,
            List<String> feedbackViolations,
            List<String> previousOrder
    ) {
        List<Map<String, Object>> placeItems = new ArrayList<>();
        for (MapPlaceVO p : candidates) {
            ItineraryConstraintValidator.ClosedCheck closed =
                    validator.checkClosedOnDay(p.getOpenHours(), p.getName(), travelDay);
            int estCost = validator.extractEstimatedCostRmb(p.getAvgCost(), p.getPlaceType());
            int defaultStay = "FOOD".equalsIgnoreCase(p.getPlaceType()) ? 60 : 100;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("poi_id", p.getPoiId());
            item.put("name", p.getName());
            item.put("place_type", "FOOD".equalsIgnoreCase(p.getPlaceType()) ? "FOOD" : "SPOT");
            item.put("category", p.getCategory() != null ? p.getCategory() : "");
            item.put("lng", p.getLng());
            item.put("lat", p.getLat());
            item.put("address", p.getAddress() != null ? p.getAddress() : "");
            item.put("avg_cost", p.getAvgCost() != null ? p.getAvgCost() : "");
            item.put("open_hours", p.getOpenHours() != null ? p.getOpenHours() : "");
            item.put("rating", p.getRating());
            item.put("closed_on_travel_date", closed.closed());
            item.put("closed_reason", closed.reason());
            item.put("estimated_cost_rmb", estCost);
            item.put("stay_minutes", defaultStay);
            placeItems.add(item);
        }

        List<Map<String, Object>> matrixItems = new ArrayList<>();
        for (RouteLegVO leg : legMatrix.values()) {
            matrixItems.add(Map.of(
                    "from_poi_id", leg.getFromPoiId(),
                    "to_poi_id", leg.getToPoiId(),
                    "mode", leg.getMode(),
                    "distance_meters", leg.getDistanceMeters(),
                    "duration_minutes", leg.getDurationMinutes()
            ));
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("provider_cfg", Map.of("base_url", llm.baseUrl(), "api_key", llm.apiKey()));
        payload.put("model_id", llm.modelId());
        payload.put("city_code", city.getCode());
        payload.put("city_name", city.getName());
        payload.put("travel_date", travelDate.toString());
        payload.put("weekday_label", weekdayLabel);
        payload.put("start_time", startTime);
        if (maxBudgetRmb != null) {
            payload.put("max_budget_rmb", maxBudgetRmb);
        }
        payload.put("max_total_transit_minutes", maxTransitMinutes);
        payload.put("places", placeItems);
        payload.put("route_matrix", matrixItems);
        if (preferenceText != null && !preferenceText.isBlank()) {
            payload.put("preference_text", preferenceText);
        }
        if (feedbackViolations != null && !feedbackViolations.isEmpty()) {
            payload.put("feedback_violations", feedbackViolations);
            payload.put("previous_ordered_poi_ids", previousOrder);
        }
        return payload;
    }

    private DraftEvaluation evaluateDraft(
            PythonEngineClient.PythonRoutePlanResponse draft,
            MapCityVO city,
            Map<String, MapPlaceVO> placeMap,
            Map<String, RouteLegVO> legMatrix,
            DayOfWeek travelDay,
            int startMinutes,
            Integer maxBudgetRmb,
            int maxTransitMinutes,
            int round
    ) {
        List<String> orderedIds = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Map<String, PythonEngineClient.PythonRoutePlanStop> stopMeta = new HashMap<>();

        if (draft != null && draft.orderedPoiIds() != null) {
            for (String pid : draft.orderedPoiIds()) {
                if (pid != null && placeMap.containsKey(pid) && seen.add(pid)) {
                    orderedIds.add(pid);
                }
            }
            if (draft.schedule() != null) {
                for (PythonEngineClient.PythonRoutePlanStop s : draft.schedule()) {
                    if (s != null && s.poiId() != null) {
                        stopMeta.put(s.poiId(), s);
                    }
                }
            }
        }

        if (orderedIds.size() < 2) {
            // Deterministic TSP fallback if Python returned null or unusable sequence
            List<String> openIds = placeMap.values().stream()
                    .filter(p -> !validator.checkClosedOnDay(p.getOpenHours(), p.getName(), travelDay).closed())
                    .map(MapPlaceVO::getPoiId)
                    .toList();
            List<String> pool = openIds.size() >= 2 ? openIds : new ArrayList<>(placeMap.keySet());
            orderedIds = new ArrayList<>(validator.computeOptimalOrder(pool, legMatrix).orderedPoiIds());
            seen = new LinkedHashSet<>(orderedIds);
        }

        List<String> excludedNames = new ArrayList<>();
        for (MapPlaceVO p : placeMap.values()) {
            if (!seen.contains(p.getPoiId())) {
                excludedNames.add(p.getName());
            }
        }

        List<ItineraryStopVO> schedule = buildScheduleFromOrder(orderedIds, placeMap, legMatrix, stopMeta, startMinutes);
        ConstraintReportVO report = validator.validate(
                schedule, placeMap, legMatrix, travelDay, maxBudgetRmb, maxTransitMinutes, round, excludedNames
        );

        String title = (draft != null && draft.title() != null && !draft.title().isBlank())
                ? draft.title().trim()
                : city.getName() + " " + orderedIds.size() + " 点顺路串联行程";
        String rationale = (draft != null && draft.rationale() != null && !draft.rationale().isBlank())
                ? draft.rationale().trim()
                : "已依据高德真实通勤矩阵与硬约束规则完成顺路排布。";

        return new DraftEvaluation(title, rationale, orderedIds, schedule, report);
    }

    private DraftEvaluation tryDeterministicRepair(
            DraftEvaluation current,
            MapCityVO city,
            Map<String, MapPlaceVO> placeMap,
            Map<String, RouteLegVO> legMatrix,
            DayOfWeek travelDay,
            int startMinutes,
            Integer maxBudgetRmb,
            int maxTransitMinutes,
            int retriesUsed
    ) {
        List<String> working = new ArrayList<>(current.orderedPoiIds());

        // 1. Remove closed-day places if at least 2 open places remain
        List<String> openOnly = working.stream()
                .filter(pid -> {
                    MapPlaceVO p = placeMap.get(pid);
                    return p == null || !validator.checkClosedOnDay(p.getOpenHours(), p.getName(), travelDay).closed();
                })
                .toList();
        if (openOnly.size() >= 2 && openOnly.size() < working.size()) {
            working = new ArrayList<>(openOnly);
        }

        // 2. Snap to minimum-transit TSP order to eliminate any detour
        List<String> optimalOrder = validator.computeOptimalOrder(working, legMatrix).orderedPoiIds();

        Map<String, PythonEngineClient.PythonRoutePlanStop> preservedMeta = new HashMap<>();
        for (ItineraryStopVO s : current.schedule()) {
            preservedMeta.put(s.getPoiId(), new PythonEngineClient.PythonRoutePlanStop(
                    s.getPoiId(), s.getName(), s.getStayMinutes(), s.getNote()
            ));
        }

        Set<String> included = new LinkedHashSet<>(optimalOrder);
        List<String> excludedNames = placeMap.values().stream()
                .filter(p -> !included.contains(p.getPoiId()))
                .map(MapPlaceVO::getName)
                .toList();

        List<ItineraryStopVO> schedule = buildScheduleFromOrder(optimalOrder, placeMap, legMatrix, preservedMeta, startMinutes);
        ConstraintReportVO report = validator.validate(
                schedule, placeMap, legMatrix, travelDay, maxBudgetRmb, maxTransitMinutes, retriesUsed, excludedNames
        );

        String rationale = current.rationale();
        if (report.isPassed() && !current.report().isPassed()) {
            rationale = "经 Java 硬约束校验自动重排为最短不绕路顺序，已规避闭馆与绕路冲突。";
        }
        String title = current.title() != null ? current.title() : city.getName() + " 顺路串联行程";
        return new DraftEvaluation(title, rationale, optimalOrder, schedule, report);
    }

    private DraftEvaluation pickBetter(DraftEvaluation a, DraftEvaluation b) {
        if (a == null) return b;
        if (b == null) return a;
        if (b.report().isPassed() && !a.report().isPassed()) return b;
        if (a.report().isPassed() && !b.report().isPassed()) return a;
        int va = a.report().getViolations().size();
        int vb = b.report().getViolations().size();
        if (vb != va) {
            return vb < va ? b : a;
        }
        return b.report().getTotalTransitMinutes() < a.report().getTotalTransitMinutes() ? b : a;
    }

    private List<ItineraryStopVO> buildScheduleFromOrder(
            List<String> orderedIds,
            Map<String, MapPlaceVO> placeMap,
            Map<String, RouteLegVO> legMatrix,
            Map<String, PythonEngineClient.PythonRoutePlanStop> metaMap,
            int startMinutes
    ) {
        List<ItineraryStopVO> stops = new ArrayList<>();
        int cursor = startMinutes;
        for (int i = 0; i < orderedIds.size(); i++) {
            String pid = orderedIds.get(i);
            MapPlaceVO p = placeMap.get(pid);
            int transitMin = 0;
            String transitMode = "";
            int transitDist = 0;
            if (i > 0) {
                RouteLegVO leg = lookupMatrixLeg(legMatrix, orderedIds.get(i - 1), pid);
                transitMin = leg != null ? Math.max(1, leg.getDurationMinutes()) : 15;
                transitMode = leg != null ? leg.getMode() : "driving";
                transitDist = leg != null ? leg.getDistanceMeters() : 0;
                cursor += transitMin;
            }

            PythonEngineClient.PythonRoutePlanStop meta = metaMap.get(pid);
            int defaultStay = "FOOD".equalsIgnoreCase(p.getPlaceType()) ? 60 : 100;
            int stay = (meta != null && meta.stayMinutes() != null)
                    ? Math.max(40, Math.min(180, meta.stayMinutes()))
                    : defaultStay;
            String note = (meta != null && meta.note() != null && !meta.note().isBlank())
                    ? meta.note().trim()
                    : ("FOOD".equalsIgnoreCase(p.getPlaceType()) ? "顺路补充能量，建议错峰就餐" : "按顺路节奏轻松游览");

            String arr = ItineraryConstraintValidator.formatClockMinutes(cursor);
            String dep = ItineraryConstraintValidator.formatClockMinutes(cursor + stay);
            int cost = validator.extractEstimatedCostRmb(p.getAvgCost(), p.getPlaceType());

            stops.add(ItineraryStopVO.builder()
                    .order(i + 1)
                    .poiId(p.getPoiId())
                    .name(p.getName())
                    .placeType(p.getPlaceType())
                    .lng(p.getLng())
                    .lat(p.getLat())
                    .address(p.getAddress())
                    .openHours(p.getOpenHours())
                    .avgCost(p.getAvgCost())
                    .arrivalTime(arr)
                    .departureTime(dep)
                    .timeRange(arr + "-" + dep)
                    .stayMinutes(stay)
                    .transitMinutes(transitMin)
                    .transitMode(transitMode)
                    .transitDistanceMeters(transitDist)
                    .estimatedCostRmb(cost)
                    .note(note)
                    .build());
            cursor += stay;
        }
        return stops;
    }

    private List<ItineraryLegGeometryVO> buildDirectedRouteLegs(
            List<String> orderedIds,
            Map<String, MapPlaceVO> placeMap,
            Map<String, RouteLegVO> legMatrix
    ) {
        List<ItineraryLegGeometryVO> legs = new ArrayList<>();
        for (int i = 0; i < orderedIds.size() - 1; i++) {
            String fromId = orderedIds.get(i);
            String toId = orderedIds.get(i + 1);
            RouteLegVO leg = legMatrix.get(ItineraryConstraintValidator.matrixKey(fromId, toId));
            if (leg == null) {
                MapPlaceVO from = placeMap.get(fromId);
                MapPlaceVO to = placeMap.get(toId);
                leg = amapService.planRouteLeg(from, to);
            }
            legs.add(ItineraryLegGeometryVO.builder()
                    .fromPoiId(fromId)
                    .toPoiId(toId)
                    .mode(leg.getMode())
                    .distanceMeters(leg.getDistanceMeters())
                    .durationMinutes(leg.getDurationMinutes())
                    .polyline(leg.getPolyline())
                    .build());
        }
        return legs;
    }

    private List<ItineraryStopVO> rebuildScheduleWithDirectedLegs(
            List<ItineraryStopVO> original,
            List<ItineraryLegGeometryVO> directedLegs,
            int startMinutes
    ) {
        List<ItineraryStopVO> updated = new ArrayList<>();
        int cursor = startMinutes;
        for (int i = 0; i < original.size(); i++) {
            ItineraryStopVO s = original.get(i);
            int transitMin = 0;
            String transitMode = "";
            int transitDist = 0;
            if (i > 0 && i - 1 < directedLegs.size()) {
                ItineraryLegGeometryVO leg = directedLegs.get(i - 1);
                transitMin = Math.max(1, leg.getDurationMinutes());
                transitMode = leg.getMode();
                transitDist = leg.getDistanceMeters();
                cursor += transitMin;
            }
            String arr = ItineraryConstraintValidator.formatClockMinutes(cursor);
            String dep = ItineraryConstraintValidator.formatClockMinutes(cursor + s.getStayMinutes());
            updated.add(ItineraryStopVO.builder()
                    .order(i + 1)
                    .poiId(s.getPoiId())
                    .name(s.getName())
                    .placeType(s.getPlaceType())
                    .lng(s.getLng())
                    .lat(s.getLat())
                    .address(s.getAddress())
                    .openHours(s.getOpenHours())
                    .avgCost(s.getAvgCost())
                    .arrivalTime(arr)
                    .departureTime(dep)
                    .timeRange(arr + "-" + dep)
                    .stayMinutes(s.getStayMinutes())
                    .transitMinutes(transitMin)
                    .transitMode(transitMode)
                    .transitDistanceMeters(transitDist)
                    .estimatedCostRmb(s.getEstimatedCostRmb())
                    .note(s.getNote())
                    .build());
            cursor += s.getStayMinutes();
        }
        return updated;
    }

    private RouteLegVO lookupMatrixLeg(Map<String, RouteLegVO> matrix, String fromId, String toId) {
        RouteLegVO direct = matrix.get(ItineraryConstraintValidator.matrixKey(fromId, toId));
        if (direct != null) {
            return direct;
        }
        return matrix.get(ItineraryConstraintValidator.matrixKey(toId, fromId));
    }

    private MapItineraryVO toVO(MapItinerary row) {
        List<String> orderedIds = readJson(row.getPlaceIdsJson(), STRING_LIST_TYPE, List.of());
        List<ItineraryLegGeometryVO> legs = readJson(row.getRouteGeometryJson(), LEG_LIST_TYPE, List.of());
        ConstraintReportVO report = readObject(row.getConstraintReportJson(), ConstraintReportVO.class);

        String cityName = row.getCityCode();
        String travelDate = "";
        String weekdayLabel = "";
        String startTime = "09:30";
        String rationale = "";
        List<ItineraryStopVO> stops = List.of();

        Map<String, Object> scheduleObj = readJson(row.getScheduleJson(), MAP_TYPE, null);
        if (scheduleObj != null) {
            cityName = strOr(scheduleObj.get("cityName"), cityName);
            travelDate = strOr(scheduleObj.get("travelDate"), "");
            weekdayLabel = strOr(scheduleObj.get("weekdayLabel"), "");
            startTime = strOr(scheduleObj.get("startTime"), "09:30");
            rationale = strOr(scheduleObj.get("rationale"), "");
            Object rawStops = scheduleObj.get("stops");
            if (rawStops != null) {
                stops = objectMapper.convertValue(rawStops, new TypeReference<List<ItineraryStopVO>>() {});
            }
        }

        return MapItineraryVO.builder()
                .itineraryId(row.getId())
                .cityCode(row.getCityCode())
                .cityName(cityName)
                .title(row.getTitle())
                .travelDate(travelDate)
                .weekdayLabel(weekdayLabel)
                .startTime(startTime)
                .orderedPoiIds(orderedIds)
                .schedule(stops)
                .routeLegs(legs)
                .constraintReport(report)
                .rationale(rationale)
                .createdAt(row.getCreatedAt())
                .build();
    }

    private LocalDate parseTravelDate(String raw) {
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST, "出行日期格式应为 YYYY-MM-DD");
        }
    }

    private String normalizeStartTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return "09:30";
        }
        Integer mins = ItineraryConstraintValidator.parseClockMinutes(raw);
        if (mins == null) {
            return "09:30";
        }
        return ItineraryConstraintValidator.formatClockMinutes(mins);
    }

    private String loadPreference(Long userId) {
        if (userId == null) return null;
        SysUser user = sysUserMapper.selectById(userId);
        return user != null ? user.getPreferenceText() : null;
    }

    private String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize itinerary JSON", ex);
        }
    }

    private <T> T readJson(String json, TypeReference<T> typeRef, T fallback) {
        if (json == null || json.isBlank()) return fallback;
        try {
            return objectMapper.readValue(json, typeRef);
        } catch (JsonProcessingException ex) {
            return fallback;
        }
    }

    private <T> T readObject(String json, Class<T> clazz) {
        if (json == null || json.isBlank()) return null;
        try {
            return objectMapper.readValue(json, clazz);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private String strOr(Object value, String fallback) {
        return value != null && !String.valueOf(value).isBlank() ? String.valueOf(value) : fallback;
    }

    private String trimToMax(String val, int max) {
        if (val == null || val.isBlank()) return "顺路串联行程";
        String s = val.trim();
        return s.length() <= max ? s : s.substring(0, max);
    }

    private String formatDistance(int meters) {
        if (meters < 1000) return meters + "m";
        return String.format("%.1fkm", meters / 1000.0);
    }

    private String safePipe(String text) {
        return text == null ? "" : text.replace("|", "\\|").replace("\n", " ");
    }

    private record DraftEvaluation(
            String title,
            String rationale,
            List<String> orderedPoiIds,
            List<ItineraryStopVO> schedule,
            ConstraintReportVO report
    ) {
    }
}
